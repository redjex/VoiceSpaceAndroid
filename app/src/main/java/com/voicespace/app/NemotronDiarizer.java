package com.voicespace.app;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

import java.io.File;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

/** CPU inference for onnx-community/Nemotron-3-Diarization-ONNX (FP32).
 * Both model.onnx and model.onnx_data must retain their original names in modelDir.
 *
 * Inspected community model.onnx SHA-256 (2026-11-14):
 * 12a7c98fc1ee6ec98ea728c7ffd9fcf6b245f3c9c1ea9f7c2a7cc47c023e3f9d.
 * Public references: the community graph/config.json and Hugging Face Transformers
 * modeling_nemotron3_diarization.py, Nemotron3DiarizationSpeakerCache (Apache-2.0,
 * Copyright 2026 HuggingFace Inc.; https://www.apache.org/licenses/LICENSE-2.0).
 * This independent implementation follows its offline 340/40 chunk policy, 40-frame
 * FIFO, 300-frame update, and 264-frame arrival-order speaker cache. It does NOT use
 * independently classified windows or cluster/reassign channels between windows.
 * Model weights are separately licensed OpenMDW-1.1.
 *
 * Speaker IDs are recording-local arrival-order channels 1..8, not identities.
 * Counting distinct returned channels gives only a threshold-dependent ESTIMATE
 * (at most eight): noise/brief speech/overlap can over/under-count; >8 is unsupported.
 * Independent 0.5 thresholding retains simultaneous speakers; no forced argmax.
 * Output has 10ms granularity, not guaranteed boundary or speaker accuracy.
 * Cache top-k ties are resolved deterministically in Java; Torch's unspecified
 * tie ordering and float32 arithmetic can produce different tied cache selections.
 * No full-weight Android inference/quality/performance validation is implied.
 *
 * Memory: ~398MB weights plus ORT activations/arena and caller's full PCM array.
 * Frontend/cache working memory is bounded by chunk size, not recording length.
 * Call off UI thread. Interrupt the worker to cancel: checks surround native runs;
 * an in-flight ORT call uses setTerminate on close(), or completes before interrupt
 * is observed. close() is safe from another thread and releases native state once
 * the current run exits. An instance processes one recording at a time.
 */
public final class NemotronDiarizer implements AutoCloseable {
    private static final int HIDDEN = 512, SPEAKERS = 8, FACTOR = 8;
    private static final int CHUNK = 340, RIGHT = 40, FIFO = 40, CACHE = 264, UPDATE = 300;
    private final OrtEnvironment environment;
    private OrtSession session;
    private final NemotronFrontend frontend = new NemotronFrontend();
    private final Object runLock = new Object();
    private volatile boolean closed;
    private OrtSession.RunOptions activeRun;

    public static final class Turn {
        public long startMs, endMs;
        public int speaker;

        public Turn() { }

        public Turn(long startMs, long endMs, int speaker) {
            this.startMs = startMs; this.endMs = endMs; this.speaker = speaker;
        }
    }

    public NemotronDiarizer(File modelDir) throws Exception {
        String name = new File(modelDir, "model_quantized.onnx").isFile() ? "model_quantized.onnx" : "model.onnx";
        File graph = new File(modelDir, name), data = new File(modelDir, name + "_data");
        if (!graph.isFile() || !data.isFile()) throw new IllegalArgumentException(
                "Nemotron requires model.onnx and model.onnx_data in " + modelDir);
        environment = OrtEnvironment.getEnvironment(); // process-wide shared environment: never close it here
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));
            options.setInterOpNumThreads(1);
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            // Avoid retaining the largest recording/chunk's allocation arena indefinitely.
            options.setCPUArenaAllocator(false);
            options.setMemoryPatternOptimization(false);
            session = environment.createSession(graph.getAbsolutePath(), options);
        }
        try {
            Map<String, NodeInfo> in = session.getInputInfo(), out = session.getOutputInfo();
            if (in.size() != 3) throw new IllegalArgumentException("Unsupported Nemotron graph inputs: " + in.keySet());
            requireTensor(in, "input_features", OnnxJavaType.FLOAT, 3, 128);
            requireTensor(in, "cached_embeds", OnnxJavaType.FLOAT, 3, HIDDEN);
            requireTensor(in, "attention_mask", OnnxJavaType.INT64, 2, -1);
            requireTensor(out, "logits", OnnxJavaType.FLOAT, 3, SPEAKERS);
            requireTensor(out, "chunk_embeds", OnnxJavaType.FLOAT, 3, HIDDEN);
            requireTensor(out, "silence_embeds", OnnxJavaType.FLOAT, 1, HIDDEN);
        } catch (Exception e) {
            session.close(); session = null; throw e;
        }
    }

    private static void requireTensor(Map<String, NodeInfo> nodes, String name,
                                      OnnxJavaType type, int rank, int last) {
        NodeInfo node = nodes.get(name);
        if (node == null || !(node.getInfo() instanceof TensorInfo))
            throw new IllegalArgumentException("Missing Nemotron tensor " + name);
        TensorInfo info = (TensorInfo) node.getInfo();
        long[] shape = info.getShape();
        if (info.type != type || shape.length != rank || (last > 0 && shape[rank - 1] != last))
            throw new IllegalArgumentException("Unsupported Nemotron tensor " + name + ": " + info);
    }

    public List<Turn> diarize(float[] mono16k, Consumer<String> progress) throws Exception {
        if (mono16k == null) throw new IllegalArgumentException("mono16k is null");
        synchronized (runLock) {
            checkCancelled();
            List<Turn> turns = new ArrayList<>();
            if (mono16k.length == 0) return turns;
            State state = new State(); // once per recording, NEVER once per chunk
            int validFeatures = mono16k.length / NemotronFrontend.HOP;
            int totalFeatures = validFeatures + 1; // public frontend retains one zero, masked terminal frame
            int totalEmbeds = (totalFeatures + FACTOR - 1) / FACTOR;
            long[] starts = new long[SPEAKERS]; Arrays.fill(starts, -1);
            long durationMs = mono16k.length * 1000L / 16000;
            for (int start = 0; start < totalEmbeds; start += CHUNK) {
                checkCancelled();
                int count = Math.min(CHUNK, totalEmbeds - start);
                int inputEmbeds = Math.min(count + RIGHT, totalEmbeds - start);
                int featureCount = Math.min(inputEmbeds * FACTOR, totalFeatures - start * FACTOR);
                float[] features = frontend.extract(mono16k, start * FACTOR, featureCount);
                float[] cached = concat(state.embeds, state.fifo);
                int cachedFrames = cached.length / HIDDEN;
                long[] mask = new long[cachedFrames + inputEmbeds];
                Arrays.fill(mask, 0, cachedFrames, 1);
                for (int i = 0; i < inputEmbeds; i++)
                    mask[cachedFrames + i] = (start + i) * FACTOR < validFeatures ? 1 : 0;
                if (progress != null) progress.accept("Diarization " + (start * 100L / totalEmbeds) + "%");
                try (OnnxTensor x = OnnxTensor.createTensor(environment, FloatBuffer.wrap(features),
                            new long[]{1, featureCount, 128});
                     OnnxTensor c = OnnxTensor.createTensor(environment, FloatBuffer.wrap(cached),
                            new long[]{1, cachedFrames, HIDDEN});
                     OnnxTensor m = OnnxTensor.createTensor(environment, LongBuffer.wrap(mask),
                            new long[]{1, mask.length});
                     OrtSession.RunOptions run = new OrtSession.RunOptions()) {
                    Map<String, OnnxTensor> inputs = new HashMap<>();
                    inputs.put("input_features", x); inputs.put("cached_embeds", c); inputs.put("attention_mask", m);
                    synchronized (this) { checkCancelled(); activeRun = run; }
                    try (OrtSession.Result result = session.run(inputs, run)) {
                        checkCancelled();
                        float[] logits = tensor(result, "logits", (cachedFrames + inputEmbeds) * FACTOR * SPEAKERS);
                        float[] chunk = tensor(result, "chunk_embeds", inputEmbeds * HIDDEN);
                        float[] silence = tensor(result, "silence_embeds", HIDDEN);
                        for (int f = 0; f < count * FACTOR && start * FACTOR + f < validFeatures; f++) {
                            long time = (start * FACTOR + f) * 10L;
                            for (int s = 0; s < SPEAKERS; s++) {
                                float logit = logits[((cachedFrames * FACTOR + f) * SPEAKERS) + s];
                                if (!Float.isFinite(logit)) throw new IllegalStateException("Non-finite Nemotron logits");
                                boolean on = logit > 0; // sigmoid(logit) > .5
                                if (on && starts[s] < 0) starts[s] = time;
                                if (!on && starts[s] >= 0) {
                                    turns.add(new Turn(starts[s], Math.min(time, durationMs), s + 1)); starts[s] = -1;
                                }
                            }
                        }
                        state.update(chunk, logits, silence, mask, count, cachedFrames);
                    } finally {
                        synchronized (this) { activeRun = null; }
                    }
                }
            }
            for (int s = 0; s < SPEAKERS; s++) if (starts[s] >= 0)
                turns.add(new Turn(starts[s], durationMs, s + 1));
            turns.sort(Comparator.comparingLong((Turn t) -> t.startMs).thenComparingInt(t -> t.speaker));
            checkCancelled();
            if (progress != null) progress.accept("Diarization 100%");
            return turns;
        }
    }

    private static float[] tensor(OrtSession.Result result, String name, int expected) throws OrtException {
        OnnxTensor value = (OnnxTensor) result.get(name).orElseThrow(
                () -> new IllegalStateException("Missing output " + name));
        FloatBuffer buffer = value.getFloatBuffer();
        if (buffer.remaining() != expected) throw new IllegalStateException("Unexpected output size for " + name);
        float[] out = new float[expected]; buffer.get(out); return out;
    }

    private void checkCancelled() {
        if (closed || Thread.currentThread().isInterrupted()) throw new CancellationException("Diarization cancelled");
    }

    @Override public void close() throws Exception {
        synchronized (this) {
            closed = true;
            if (activeRun != null) activeRun.setTerminate(true);
        }
        synchronized (runLock) {
            if (session != null) { session.close(); session = null; }
        }
    }

    private static float[] concat(float[] a, float[] b) {
        float[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length); return out;
    }

    /** AOSC uses pre-transformer embeddings, not transformer output or averaged speaker vectors. */
    private static final class State {
        float[] embeds = new float[0], probs = new float[0], fifo = new float[0];
        boolean compressed;

        void update(float[] chunk, float[] logits, float[] silence, long[] mask,
                    int count, int cachedFrames) {
            int oldCache = embeds.length / HIDDEN, oldFifo = fifo.length / HIDDEN;
            float[] pooled = new float[mask.length * SPEAKERS];
            for (int f = 0; f < mask.length; f++) for (int s = 0; s < SPEAKERS; s++) {
                double sum = 0;
                for (int k = 0; k < FACTOR; k++) sum += 1 / (1 + Math.exp(-logits[(f * FACTOR + k) * SPEAKERS + s]));
                pooled[f * SPEAKERS + s] = mask[f] == 0 ? 0 : (float) (sum / FACTOR);
            }
            float[] nextFifo = concat(fifo, Arrays.copyOf(chunk, count * HIDDEN));
            int fifoFrames = oldFifo + count;
            if (fifoFrames > FIFO) {
                int popped = Math.min(fifoFrames, Math.max(UPDATE, fifoFrames - FIFO));
                float[] fifoProbs = concat(Arrays.copyOfRange(pooled, oldCache * SPEAKERS,
                        (oldCache + oldFifo) * SPEAKERS), Arrays.copyOfRange(pooled,
                        cachedFrames * SPEAKERS, (cachedFrames + count) * SPEAKERS));
                float[] priorProbs = compressed ? probs : Arrays.copyOf(pooled, oldCache * SPEAKERS);
                embeds = concat(embeds, Arrays.copyOf(nextFifo, popped * HIDDEN));
                probs = concat(priorProbs, Arrays.copyOf(fifoProbs, popped * SPEAKERS));
                nextFifo = Arrays.copyOfRange(nextFifo, popped * HIDDEN, nextFifo.length);
                if (embeds.length / HIDDEN > CACHE) { compress(silence); compressed = true; }
            }
            fifo = nextFifo;
        }

        void compress(float[] silence) {
            int frames = embeds.length / HIDDEN;
            double[][] scores = new double[SPEAKERS][frames + 1];
            for (int s = 0; s < SPEAKERS; s++) {
                int positives = 0;
                for (int f = 0; f < frames; f++) {
                    double p = probs[f * SPEAKERS + s], complements = 0;
                    for (int k = 0; k < SPEAKERS; k++)
                        complements += Math.log(Math.max(.25, 1 - probs[f * SPEAKERS + k]));
                    double score = Math.log(Math.max(.25, p)) - Math.log(Math.max(.25, 1 - p))
                            + complements - Math.log(.5);
                    scores[s][f] = p > .5 ? score : Double.NEGATIVE_INFINITY;
                    if (scores[s][f] > 0) positives++;
                }
                // (264/8 - 1) * .5 = 16 positive frames per speaker.
                for (int f = 0; f < frames; f++) {
                    if (positives >= 16 && scores[s][f] <= 0) scores[s][f] = Double.NEGATIVE_INFINITY;
                    if (f >= CACHE) scores[s][f] += .05;
                }
                boost(scores[s], frames, 24, -2 * Math.log(.5));
                boost(scores[s], frames, 48, -Math.log(.5));
                scores[s][frames] = Double.POSITIVE_INFINITY; // one learned silence slot per speaker
            }
            Integer[] ranked = new Integer[SPEAKERS * (frames + 1)];
            for (int i = 0; i < ranked.length; i++) ranked[i] = i;
            Arrays.sort(ranked, (a, b) -> Double.compare(scores[b / (frames + 1)][b % (frames + 1)],
                    scores[a / (frames + 1)][a % (frames + 1)]));
            int[] selected = new int[CACHE];
            for (int i = 0; i < CACHE; i++) {
                int index = ranked[i];
                selected[i] = scores[index / (frames + 1)][index % (frames + 1)] == Double.NEGATIVE_INFINITY
                        ? ranked.length : index;
            }
            Arrays.sort(selected); // speaker-major, chronological within each speaker
            float[] nextEmbeds = new float[CACHE * HIDDEN], nextProbs = new float[CACHE * SPEAKERS];
            for (int i = 0; i < CACHE; i++) {
                int frame = selected[i] == ranked.length ? frames : selected[i] % (frames + 1);
                if (frame == frames) System.arraycopy(silence, 0, nextEmbeds, i * HIDDEN, HIDDEN);
                else {
                    System.arraycopy(embeds, frame * HIDDEN, nextEmbeds, i * HIDDEN, HIDDEN);
                    System.arraycopy(probs, frame * SPEAKERS, nextProbs, i * SPEAKERS, SPEAKERS);
                }
            }
            embeds = nextEmbeds; probs = nextProbs;
        }

        private static void boost(double[] scores, int frames, int top, double amount) {
            Integer[] indices = new Integer[frames];
            for (int i = 0; i < frames; i++) indices[i] = i;
            Arrays.sort(indices, (a, b) -> Double.compare(scores[b], scores[a]));
            for (int i = 0; i < Math.min(top, frames); i++) scores[indices[i]] += amount;
        }
    }
}
