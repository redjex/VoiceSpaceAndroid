package com.voicespace.app;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

/** CPU inference for onnx-community/Nemotron-3-Diarization-ONNX (pinned quantized model or FP32).
 * The graph and its external data sidecar must retain their original names in modelDir.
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
 * Memory: ~120MB quantized weights (~398MB for FP32) plus ORT activations. When reading a file,
 * only the returned turns grow with recording length; PCM, features and cache are chunk-bounded.
 * Call off UI thread. Interrupt the worker to cancel: checks surround native runs;
 * an in-flight ORT call uses setTerminate on close(), or completes before interrupt
 * is observed. close() is safe from another thread and releases native state once
 * the current run exits. An instance processes one recording at a time.
 */
public final class NemotronDiarizer implements AutoCloseable {
    private static final int HIDDEN = 512, SPEAKERS = 8, FACTOR = 8;
    private static final int CHUNK = 340, RIGHT = 40, FIFO = 40, CACHE = 264, UPDATE = 300;
    // 2.56s commit stride and 640ms lookahead. See tests/live-diar for the 24/16 comparison.
    private static final int LIVE_CHUNK = 32, LIVE_RIGHT = 8;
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
                "Nemotron requires " + name + " and " + name + "_data in " + modelDir);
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
        return diarize(mono16k.length, (start, count) -> frontend.extract(mono16k, (int) start, count), progress);
    }

    /** Diarize a finalized, headerless, signed little-endian PCM16 mono 16 kHz file. */
    public List<Turn> diarize(File pcm16leMono16k, Consumer<String> progress) throws Exception {
        return diarize(pcm16leMono16k, 0, progress);
    }

    /** Same, for PCM that begins dataOffset bytes into the file (a finalized recorder WAV). */
    List<Turn> diarize(File pcm16leMono16k, int dataOffset, Consumer<String> progress) throws Exception {
        try (RandomAccessFile pcm = new RandomAccessFile(pcm16leMono16k, "r")) {
            long bytes = pcm.length() - dataOffset;
            if (bytes < 0 || (bytes & 1) != 0) throw new IOException("Incomplete PCM16 sample");
            long samples = bytes / 2;
            return diarize(samples, (start, count) -> frontend.extract(pcm, dataOffset, samples, start, count), progress);
        }
    }

    private interface FeatureSource { float[] extract(long start, int count) throws IOException; }

    /** Follow one fresh PcmRecorder file. finished must become true only after the final write.
     * Listener runs on the inference thread, and receives a detached, sorted cumulative snapshot.
     * An active turn ends at the processed frontier and may extend in later snapshots. */
    public void follow(File wav, BooleanSupplier finished, Consumer<List<Turn>> listener) throws Exception {
        follow(wav, finished, listener, LIVE_CHUNK, LIVE_RIGHT);
    }

    void follow(File wav, BooleanSupplier finished, Consumer<List<Turn>> listener, int chunk, int right) throws Exception {
        follow(wav, finished, listener, chunk, right, null);
    }

    // Synchronous, read-only view of committed frames for desktop calibration (no copies on-device).
    interface FrameObserver { void accept(float[] logits, int offset, int frames) throws IOException; }
    void follow(File wav, BooleanSupplier finished, Consumer<List<Turn>> listener, int chunk, int right,
                FrameObserver observer) throws Exception {
        synchronized (runLock) {
            while (!wav.isFile()) {
                checkCancelled();
                if (finished.getAsBoolean() && !wav.isFile()) throw new IOException("Recording file missing");
                Thread.sleep(50);
            }
            try (RandomAccessFile input = new RandomAccessFile(wav, "r")) {
                Stream stream = new Stream();
                stream.observer = observer;
                long start = 0, previousBytes = 0;
                while (true) {
                    checkCancelled();
                    boolean done = finished.getAsBoolean();
                    long bytes = input.length(); // live header is 44 zero bytes, rewritten only at stop
                    if (bytes < previousBytes || (done && (bytes < 44 || (bytes & 1) != 0)))
                        throw new IOException("Truncated recorder WAV");
                    previousBytes = bytes;
                    long samples = Math.max(0, bytes - 44) / 2;
                    // Don't pad a temporary EOF: even the last lookahead mel needs its full STFT window.
                    long needed = ((start + chunk + right) * FACTOR - 1) * NemotronFrontend.HOP
                            + NemotronFrontend.WINDOW / 2;
                    if (!done && samples < needed) { Thread.sleep(50); continue; }
                    long valid = samples / NemotronFrontend.HOP;
                    boolean last = done && (start + chunk) * FACTOR >= valid;
                    if (start * FACTOR < valid) {
                        stream.step(start, chunk, right, samples, (f, n) -> frontend.extract(input, 44, samples, f, n), !last);
                    }
                    start += chunk;
                    listener.accept(stream.snapshot(last ? samples / 16 : start * FACTOR * 10));
                    if (last) return;
                }
            }
        }
    }

    private List<Turn> diarize(long samples, FeatureSource source, Consumer<String> progress) throws Exception {
        synchronized (runLock) {
            checkCancelled();
            Stream stream = new Stream();
            long validFeatures = samples / NemotronFrontend.HOP;
            for (long start = 0; start * FACTOR < validFeatures; start += CHUNK) {
                checkCancelled();
                if (progress != null) progress.accept("Diarization " + (start * FACTOR * 100L / validFeatures) + "%");
                stream.step(start, CHUNK, RIGHT, samples, source, (start + CHUNK) * FACTOR < validFeatures);
            }
            checkCancelled();
            if (progress != null) progress.accept("Diarization 100%");
            return stream.snapshot(samples / 16);
        }
    }

    private final class Stream {
        FrameObserver observer;
        final State state = new State();
        final List<Turn> turns = new ArrayList<>();
        final long[] starts = new long[SPEAKERS];
        float[] lookahead;
        long lookaheadFrame;
        Stream() { Arrays.fill(starts, -1); }

        // A frame depends only on its absolute position, so the previous step's lookahead is reused as is.
        float[] features(FeatureSource source, long first, int count) throws IOException {
            int mels = NemotronFrontend.MELS;
            long kept = lookahead == null ? 0 : lookaheadFrame + lookahead.length / mels - first;
            int reused = kept <= 0 || first < lookaheadFrame ? 0 : (int) Math.min(count, kept);
            float[] features = reused == 0 ? source.extract(first, count) : new float[count * mels];
            if (reused > 0) {
                System.arraycopy(lookahead, (int) (first - lookaheadFrame) * mels, features, 0, reused * mels);
                if (reused < count) System.arraycopy(source.extract(first + reused, count - reused), 0,
                        features, reused * mels, (count - reused) * mels);
            }
            lookahead = features; lookaheadFrame = first;
            return features;
        }

        void step(long start, int chunk, int right, long samples, FeatureSource source, boolean needCache) throws Exception {
                long durationMs = samples / 16, validFeatures = samples / NemotronFrontend.HOP;
                long totalFeatures = validFeatures + 1, totalEmbeds = (totalFeatures + FACTOR - 1) / FACTOR;
                int count = (int) Math.min(chunk, totalEmbeds - start);
                int inputEmbeds = (int) Math.min(count + right, totalEmbeds - start);
                int featureCount = (int) Math.min(inputEmbeds * FACTOR, totalFeatures - start * FACTOR);
                float[] features = features(source, start * FACTOR, featureCount);
                float[] cached = concat(state.embeds, state.fifo);
                int cachedFrames = cached.length / HIDDEN;
                long[] mask = new long[cachedFrames + inputEmbeds];
                Arrays.fill(mask, 0, cachedFrames, 1);
                for (int i = 0; i < inputEmbeds; i++)
                    mask[cachedFrames + i] = (start + i) * FACTOR < validFeatures ? 1 : 0;
                try (OnnxTensor x = OnnxTensor.createTensor(environment, FloatBuffer.wrap(features),
                            new long[]{1, featureCount, 128});
                     OnnxTensor c = OnnxTensor.createTensor(environment, FloatBuffer.wrap(cached),
                            new long[]{1, cachedFrames, HIDDEN});
                     OnnxTensor m = OnnxTensor.createTensor(environment, LongBuffer.wrap(mask),
                            new long[]{1, mask.length});
                     OrtSession.RunOptions run = new OrtSession.RunOptions()) {
                    Map<String, OnnxTensor> inputs = new HashMap<>();
                    inputs.put("input_features", x); inputs.put("cached_embeds", c); inputs.put("attention_mask", m);
                    synchronized (NemotronDiarizer.this) { checkCancelled(); activeRun = run; }
                    try (OrtSession.Result result = needCache ? session.run(inputs, run)
                            : session.run(inputs, Collections.singleton("logits"), run)) {
                        checkCancelled();
                        float[] logits = tensor(result, "logits", (cachedFrames + inputEmbeds) * FACTOR * SPEAKERS);
                        if (observer != null) observer.accept(logits, cachedFrames * FACTOR * SPEAKERS,
                                (int)Math.min(count * FACTOR, validFeatures - start * FACTOR));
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
                        if (needCache) state.update(tensor(result, "chunk_embeds", inputEmbeds * HIDDEN),
                                logits, tensor(result, "silence_embeds", HIDDEN), mask, count, cachedFrames);
                    } finally {
                        synchronized (NemotronDiarizer.this) { activeRun = null; }
                    }
                }
        }

        List<Turn> snapshot(long durationMs) {
            List<Turn> out = new ArrayList<>(turns.size() + SPEAKERS);
            for (Turn t : turns) out.add(new Turn(t.startMs, t.endMs, t.speaker));
            for (int s = 0; s < SPEAKERS; s++) if (starts[s] >= 0)
                out.add(new Turn(starts[s], durationMs, s + 1));
            out.sort(Comparator.comparingLong((Turn t) -> t.startMs).thenComparingInt(t -> t.speaker));
            return out;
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
