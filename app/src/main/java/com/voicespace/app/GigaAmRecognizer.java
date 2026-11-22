package com.voicespace.app;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Offline CPU RNNT for istupakov/gigaam-v3-onnx, greedy by default.
 * Public contract: onnx-asr/models/gigaam.py and asr.py at
 * a2fd7530c01a78727422e592bc67ab98d96a9697; HF v3_e2e_rnnt.yaml/vocab at
 * 322c3b29492673eb7d0b434bfa9dfb8653e34d02. See GigaAmFrontend for MIT notice.
 *
 * Word spans are EMISSION estimates: first subword's encoder frame * 40 ms,
 * through last subword's frame + 40 ms, clamped to the real chunk duration.
 * They are not forced alignments or acoustic word boundaries; several words
 * can share a frame. No uniform distribution of words or speaker assignment.
 * Long inputs use independent <=20 s chunks, preferring the lowest-energy
 * 100 ms region in the last 3 s. This is not VAD and never discards that audio.
 * Context/state reset at chunk boundaries can damage words crossing a cut.
 * Input must be finite normalized mono PCM at 16 kHz. A final <20 ms tail is
 * zero-padded only for analysis, with timestamps clipped to the genuine input.
 * Close/recognize are serialized. Interruption is checked between native calls;
 * ORT cannot interrupt an already running encoder call with this interface.
 */
public final class GigaAmRecognizer implements ChunkRecognizer {
    private static final int RATE = AsrBoundary.RATE, HIDDEN = 320;
    private final OrtEnvironment environment;
    private final int beamWidth;
    interface FinalBeamSink {
        // Half-open samples relative to recognize() input. Text -> best surviving prefix log mass.
        void chunk(int start, int end, Map<String, Double> ranked) throws Exception;
    }
    private final FinalBeamSink finalBeam;
    private final GigaAmFrontend frontend = new GigaAmFrontend();
    private final String[] vocab;
    private int blank = -1;
    private CharLM ctcLM;
    private PhoneAdapter phoneAdapter;
    static final class PhoneAdapter {
        // Residual diagonal affine on frozen acoustic log-probabilities, then log-softmax.
        private final float[] delta = new float[257], bias = new float[257];
        PhoneAdapter(File file) throws java.io.IOException {
            try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(new FileInputStream(file)))) {
                if (in.readInt() != 0x56504131 || in.readInt() != 257) throw new java.io.IOException("Invalid phone adapter header");
                for (float[] vector : new float[][]{delta,bias}) for (int i=0;i<vector.length;i++) {
                    vector[i]=in.readFloat();
                    if (!Float.isFinite(vector[i]) || Math.abs(vector[i])>4) throw new java.io.IOException("Invalid phone adapter parameter");
                }
                if (in.read()!=-1) throw new java.io.IOException("Trailing phone adapter bytes");
            }
        }
        void apply(float[] scores) {
            for (int t=0;t<scores.length;t+=257) {
                float max=Float.NEGATIVE_INFINITY;
                for(int i=0;i<257;i++) {
                    float v=scores[t+i]*(1+delta[i])+bias[i]; scores[t+i]=v; max=Math.max(max,v);
                }
                double sum=0; for(int i=0;i<257;i++) sum+=Math.exp(scores[t+i]-max);
                double norm=max+Math.log(sum); for(int i=0;i<257;i++) scores[t+i]-=norm;
            }
        }
    }
    static final int CTC_WIDTH = 8, CTC_TOP = 12;
    static final double CTC_ALPHA = .12, CTC_BONUS = 1.0;
    private OrtSession encoder, decoder, joint;
    /** FP32 tensor over a direct buffer, bound once and refilled or read in place on every decode step. */
    private final class Slot {
        final FloatBuffer data; final OnnxTensor tensor;
        Slot(long... shape) throws Exception {
            int size = 1; for (long d : shape) size *= (int) d;
            data = ByteBuffer.allocateDirect(4 * size).order(ByteOrder.nativeOrder()).asFloatBuffer();
            tensor = OnnxTensor.createTensor(environment, data, shape);
            slots.add(this);
        }
        void set(float[] values) { data.clear(); data.put(values); }
        float[] get(float[] values) { data.clear(); data.get(values); return values; }
    }
    private final List<Slot> slots = new ArrayList<>();
    private Slot encIn, decIn, jointOut, hIn, cIn, decOut, hOut, cOut;
    private final Map<String, OnnxTensor> jointInputs = new HashMap<>(), jointOutputs = new HashMap<>(),
            decoderInputs = new HashMap<>(), decoderOutputs = new HashMap<>();
    private float[] scores;
    private boolean closed;

    public GigaAmRecognizer(File modelDir) throws Exception {
        this(modelDir, 1);
    }

    public boolean pauseAware() { return beamWidth == -3; }

    /** CTC selectors: 0 greedy, -1 prefix beam, -2 with LM, -3 LM + pause cuts, -4/-5 LM + phone/clean-phone adapter. */
    public GigaAmRecognizer(File modelDir, int beamWidth) throws Exception {
        this(modelDir, beamWidth, null);
    }

    GigaAmRecognizer(File modelDir, int beamWidth, FinalBeamSink finalBeam) throws Exception {
        if (finalBeam != null && beamWidth != 4) throw new IllegalArgumentException("N-best requires width 4");
        this.finalBeam = finalBeam;
        if (beamWidth < -5 || (beamWidth > 1 && beamWidth != 4)) throw new IllegalArgumentException("Expected selector -5,-4,-3,-2,-1,0,1 or 4");
        this.beamWidth = beamWidth;
        vocab = new String[beamWidth <= 0 ? 257 : 1025];
        environment = OrtEnvironment.getEnvironment();
        try {
            readVocabulary(required(modelDir, beamWidth <= 0 ? "v3_e2e_ctc_vocab.txt" : "v3_e2e_rnnt_vocab.txt"));
            if (beamWidth <= -2) ctcLM = new CharLM(required(modelDir, "ru-ctc.lm"));
            if (beamWidth == -4) phoneAdapter = new PhoneAdapter(required(modelDir,"ru-phone-ctc.adapter"));
            if (beamWidth == -5) phoneAdapter = new PhoneAdapter(required(modelDir,"ru-clean-phone.adapter"));
            try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
                options.setIntraOpNumThreads(encoderThreads());
                options.setInterOpNumThreads(1);
                options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL);
                // No accelerator/provider registration: use ORT CPU.
                if (beamWidth <= 0) {
                    encoder = environment.createSession(required(modelDir, "v3_e2e_ctc.int8.onnx").getAbsolutePath(), options);
                    requireNames(encoder, new String[]{"features", "feature_lengths"}, new String[]{"log_probs"});
                    return;
                }
                String encoderFile = new File(modelDir, "v3_e2e_rnnt_encoder.int8.onnx").isFile()
                        ? "v3_e2e_rnnt_encoder.int8.onnx" : "v3_e2e_rnnt_encoder.onnx";
                encoder = environment.createSession(required(modelDir, encoderFile).getAbsolutePath(), options);
                // Predictor and joint are tiny and called per step: extra workers only add wake-ups and spinning.
                options.setIntraOpNumThreads(1);
                decoder = environment.createSession(required(modelDir, "v3_e2e_rnnt_decoder.onnx").getAbsolutePath(), options);
                joint = environment.createSession(required(modelDir, "v3_e2e_rnnt_joint.onnx").getAbsolutePath(), options);
            }
            requireNames(encoder, new String[]{"audio_signal", "length"}, new String[]{"encoded", "encoded_len"});
            requireNames(decoder, new String[]{"x", "h.1", "c.1"}, new String[]{"dec", "h", "c"});
            requireNames(joint, new String[]{"enc", "dec"}, new String[]{"joint"});
            encIn = new Slot(1, 768, 1); decIn = new Slot(1, HIDDEN, 1); jointOut = new Slot(1, 1, 1, vocab.length);
            jointInputs.put("enc", encIn.tensor); jointInputs.put("dec", decIn.tensor); jointOutputs.put("joint", jointOut.tensor);
            hIn = new Slot(1, 1, HIDDEN); cIn = new Slot(1, 1, HIDDEN);
            decOut = new Slot(1, 1, HIDDEN); hOut = new Slot(1, 1, HIDDEN); cOut = new Slot(1, 1, HIDDEN);
            decoderInputs.put("h.1", hIn.tensor); decoderInputs.put("c.1", cIn.tensor);
            decoderOutputs.put("dec", decOut.tensor); decoderOutputs.put("h", hOut.tensor); decoderOutputs.put("c", cOut.tensor);
            scores = new float[vocab.length];
        } catch (Exception error) {
            try { close(); } catch (Exception cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
    }

    public synchronized List<RecordingStore.Segment> recognize(float[] mono16k, Consumer<String> progress) throws Exception {
        return recognize(mono16k, progress, null);
    }

    public synchronized List<RecordingStore.Segment> recognize(float[] mono16k, Consumer<String> progress,
            Consumer<List<RecordingStore.Segment>> partial) throws Exception {
        if (closed) throw new IllegalStateException("GigaAM recognizer is closed");
        if (mono16k == null) throw new IllegalArgumentException("Audio is null");
        for (int i = 0; i < mono16k.length; i++) {
            if ((i & 16383) == 0) checkCancelled();
            if (!Float.isFinite(mono16k[i]) || Math.abs(mono16k[i]) > 1.001f)
                throw new IllegalArgumentException("Expected finite normalized [-1,1] mono PCM at 16 kHz");
        }
        List<RecordingStore.Segment> result = new ArrayList<>();
        for (int start = 0; start < mono16k.length;) {
            checkCancelled();
            int end = pauseAware() ? AsrBoundary.pauseEnd(mono16k, start) : AsrBoundary.offlineEnd(mono16k, start);
            if (progress != null) progress.accept("GigaAM: " + (start * 100L / mono16k.length) + "%");
            // Conservative measured-signal guard only: below ~-100 dBFS RMS
            // AND ~-90 dBFS peak. Not a speech detector, no synthetic transcript.
            double square = 0; float peak = 0;
            for (int i = start; i < end; i++) { square += mono16k[i] * (double) mono16k[i]; peak = Math.max(peak, Math.abs(mono16k[i])); }
            if (square / (end - start) > 1e-10 || peak > 3.1623e-5f) {
                int length = end - start;
                float[] source = mono16k;
                int offset = start;
                if (length < GigaAmFrontend.WINDOW) {
                    source = Arrays.copyOfRange(mono16k, start, start + GigaAmFrontend.WINDOW);
                    offset = 0;
                }
                int analysisLength = Math.max(length, GigaAmFrontend.WINDOW);
                float[] features = frontend.extract(source, offset, analysisLength);
                decodeChunk(features, 1 + (analysisLength - 320) / 160, start, length, result);
            } else if (finalBeam != null) finalBeam.chunk(start, end, java.util.Collections.singletonMap("", 0.0));
            start = end;
            if (partial != null) partial.accept(new ArrayList<>(result));
        }
        checkCancelled();
        if (progress != null) progress.accept("GigaAM: 100%");
        return result;
    }

    private void decodeChunk(float[] features, int frames, int sampleOffset, int samples,
                             List<RecordingStore.Segment> output) throws Exception {
        if (beamWidth <= 0) {
            try (OnnxTensor audio = floats(features, 1, 64, frames);
                 OnnxTensor length = integer(encoder, "feature_lengths", frames, 1)) {
                Map<String, OnnxTensor> feed = new HashMap<>();
                feed.put("features", audio); feed.put("feature_lengths", length);
                try (OrtSession.Result result = encoder.run(feed)) {
                    OnnxTensor logp = tensor(result, "log_probs");
                    long[] shape = logp.getInfo().getShape();
                    if (shape.length != 3 || shape[0] != 1 || shape[1] < 1 || shape[1] > 501 || shape[2] != vocab.length)
                        throw new IllegalStateException("Unexpected CTC output shape " + Arrays.toString(shape));
                    float[] scores = flat(logp);
                    if (phoneAdapter != null) phoneAdapter.apply(scores);
                    List<Emission> emissions = new ArrayList<>();
                    if (beamWidth < 0) {
                        CtcHyp h = ctc(scores, vocab, blank, CTC_WIDTH, CTC_TOP, ctcLM, CTC_ALPHA, CTC_BONUS);
                        for (Trace p=h.trace(); p!=null; p=p.previous) emissions.add(new Emission(vocab[p.token],p.frame));
                        java.util.Collections.reverse(emissions);
                        words(emissions, sampleOffset, samples, output);
                        return;
                    }
                    int previous = blank;
                    for (int t = 0; t < shape[1]; t++) {
                        int base = t * vocab.length, best = 0;
                        for (int i = 0; i < vocab.length; i++) {
                            if (!Float.isFinite(scores[base+i])) throw new IllegalStateException("Nonfinite CTC scores");
                            if (scores[base+i] > scores[base+best]) best = i;
                        }
                        if (best != blank && best != previous) emissions.add(new Emission(vocab[best], t));
                        previous = best; // A blank separates two emissions of the same token.
                    }
                    words(emissions, sampleOffset, samples, output);
                }
            }
            return;
        }
        Map<String, OnnxTensor> inputs = new HashMap<>();
        try (OnnxTensor audio = floats(features, 1, 64, frames);
             OnnxTensor length = integer(encoder, "length", frames, 1)) {
            inputs.put("audio_signal", audio); inputs.put("length", length);
            checkCancelled();
            try (OrtSession.Result encoded = encoder.run(inputs)) {
                checkCancelled();
                OnnxTensor encoding = tensor(encoded, "encoded");
                long[] shape = encoding.getInfo().getShape();
                if (shape.length != 3 || shape[0] != 1 || shape[1] != 768 || shape[2] < 1 || shape[2] > 501)
                    throw new IllegalStateException("Unexpected GigaAM encoded shape " + Arrays.toString(shape));
                int steps = (int) shape[2];
                int validSteps = scalarInt(tensor(encoded, "encoded_len"));
                if (validSteps < 0 || validSteps > steps) throw new IllegalStateException("Invalid encoded_len " + validSteps);
                float[] values = flat(encoding);
                Prediction prediction = predict(blank, new float[HIDDEN], new float[HIDDEN]);
                List<Emission> emissions = new ArrayList<>();
                float[] frame = new float[768];
                if (beamWidth == 4) {
                    Beam<Prediction> beam = new Beam<>(prediction, beamWidth, blank);
                    for (int t = 0; t < validSteps; t++) {
                        for (int c = 0; c < frame.length; c++) frame[c] = values[c * steps + t];
                        beam.step(t, p -> logits(frame, p.dec, samples > AsrBoundary.LIVE_MAX ? 0.75f : 0f),
                                (p, token) -> predict(token, p.h, p.c));
                    }
                    Map<String, Double> ranked = finalBeam == null ? null : new LinkedHashMap<>();
                    for (Hyp<Prediction> h : beam.active) {
                        emissions.clear();
                        for (Trace p = h.trace; p != null; p = p.previous) emissions.add(new Emission(vocab[p.token], p.frame));
                        java.util.Collections.reverse(emissions);
                        List<RecordingStore.Segment> dest = ranked == null ? output : new ArrayList<>();
                        words(emissions, sampleOffset, samples, dest);
                        if (ranked == null) break;
                        if (ranked.isEmpty()) output.addAll(dest);
                        java.util.StringJoiner text = new java.util.StringJoiner(" ");
                        for (RecordingStore.Segment word : dest) text.add(word.text);
                        ranked.putIfAbsent(text.toString(), h.mass);
                    }
                    if (finalBeam != null) finalBeam.chunk(sampleOffset, sampleOffset + samples, ranked);
                    return;
                }
                int last = -1;
                for (int t = 0; t < validSteps; t++) {
                    checkCancelled();
                    for (int c = 0; c < frame.length; c++) frame[c] = values[c * steps + t];
                    // Public adapter default: at most three nonblank tokens per frame.
                    for (int emitted = 0; emitted < 3; emitted++) {
                        int token = argmax(logits(frame, prediction.dec, blankBias(samples, t, last)));
                        if (token == blank) break; // Keep prediction + recurrent state cached on blank.
                        emissions.add(new Emission(vocab[token], t)); last = t;
                        // Commit h/c only on emission, and consume the emitted token.
                        prediction = predict(token, prediction.h, prediction.c);
                    }
                }
                words(emissions, sampleOffset, samples, output);
            }
        }
    }

    private Prediction predict(int token, float[] h, float[] c) throws Exception {
        checkCancelled();
        hIn.set(h); cIn.set(c);
        try (OnnxTensor x = integer(decoder, "x", token, 1, 1)) {
            decoderInputs.put("x", x);
            // Outputs are written into the bound [1,1,320] buffers; ORT rejects any other shape.
            decoder.run(decoderInputs, decoderOutputs).close();
            Prediction p = new Prediction();
            p.dec = decOut.get(new float[HIDDEN]); p.h = hOut.get(new float[HIDDEN]); p.c = cOut.get(new float[HIDDEN]);
            return p;
        } finally { decoderInputs.remove("x"); }
    }

    /**
     * Greedy only. Inside running speech (a token in the last 200 ms) on windows over the live cap,
     * prefer advancing over one more uncertain token. The first token after a pause is never biased:
     * that deleted whole short utterances between other speech.
     */
    static float blankBias(int samples, int frame, int lastEmission) {
        return samples > AsrBoundary.LIVE_MAX && lastEmission >= 0 && frame - lastEmission < 5 ? 0.75f : 0f;
    }

    private static int argmax(float[] logits) {
        int best = 0;
        for (int i = 1; i < logits.length; i++) if (logits[i] > logits[best]) best = i;
        return best;
    }

    private float[] logits(float[] enc, float[] dec, float blankBias) throws Exception {
        checkCancelled();
        // Decoder dec is [1,1,320]; transpose to [1,320,1] leaves flattened data unchanged.
        encIn.set(enc); decIn.set(dec);
        joint.run(jointInputs, jointOutputs).close();
        // The returned array is reused by the next call; every caller consumes it before scoring again.
        float[] logits = jointOut.get(scores);
        // Modest preference for advancing the frame without emitting; see blankBias.
        logits[blank] += blankBias;
        for (int i = 0; i < logits.length; i++) {
            if (!Float.isFinite(logits[i])) throw new IllegalStateException("Nonfinite RNNT logits");
        }
        return logits;
    }

    private static void words(List<Emission> emissions, int offset, int samples, List<RecordingStore.Segment> output) {
        StringBuilder word = new StringBuilder();
        int first = 0, last = 0;
        for (Emission emission : emissions) {
            String token = emission.token.replace('\u2581', ' ');
            // Treat unknowns as the explicit replacement character, never an invented word.
            if (token.equals("<unk>")) token = "\ufffd";
            for (int i = 0; i < token.length(); i++) {
                char ch = token.charAt(i);
                if (Character.isWhitespace(ch)) {
                    addWord(word, first, last, offset, samples, output);
                } else {
                    if (word.length() == 0) first = emission.frame;
                    last = emission.frame;
                    word.append(ch);
                }
            }
        }
        addWord(word, first, last, offset, samples, output);
    }

    private static void addWord(StringBuilder text, int first, int last, int offset, int samples,
                                List<RecordingStore.Segment> output) {
        if (text.length() == 0) return;
        RecordingStore.Segment segment = new RecordingStore.Segment();
        long start = Math.min(samples, first * 640L), end = Math.min(samples, (last + 1L) * 640);
        segment.startMs = (offset + start) * 1000 / RATE;
        segment.endMs = (offset + end) * 1000 / RATE;
        segment.speaker = ""; segment.text = text.toString();
        output.add(segment); text.setLength(0);
    }

    private void readVocabulary(File file) throws Exception {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                int split = line.lastIndexOf(' ');
                if (split < 1) throw new IllegalArgumentException("Malformed GigaAM vocabulary line");
                int id = Integer.parseInt(line.substring(split + 1));
                if (id < 0 || id >= vocab.length || vocab[id] != null) throw new IllegalArgumentException("Invalid vocabulary id " + id);
                vocab[id] = line.substring(0, split);
                if (vocab[id].equals("<blk>")) blank = id;
            }
        }
        for (String token : vocab) if (token == null) throw new IllegalArgumentException("Incomplete GigaAM vocabulary");
        if (blank != vocab.length - 1) throw new IllegalArgumentException("Expected final <blk> class in GigaAM vocabulary");
    }

    /**
     * Encoder workers: cores above the slowest frequency cluster (all cores when uniform or unreadable),
     * leaving two for the rest of the system, clamped to 2..4. ORT splits work evenly between workers,
     * so one on a little core would hold the others back. Measured on x86_64 emulators only:
     * 4 cores -> 2 (3 and 4 were slower), 6 cores -> 4 (encoder 1.4x faster than 2).
     */
    static int encoderThreads() {
        int cores = Runtime.getRuntime().availableProcessors();
        long[] max = new long[cores];
        try {
            for (int i = 0; i < cores; i++) {
                File file = new File("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.US_ASCII))) {
                    max[i] = Long.parseLong(reader.readLine().trim());
                }
            }
        } catch (Exception unreadable) { Arrays.fill(max, 0); }
        return encoderThreads(max);
    }

    static int encoderThreads(long[] maxFrequency) {
        long slowest = Long.MAX_VALUE;
        for (long f : maxFrequency) slowest = Math.min(slowest, f);
        int fast = 0;
        for (long f : maxFrequency) if (f > slowest) fast++;
        if (fast == 0) fast = maxFrequency.length;
        return Math.max(2, Math.min(4, Math.min(fast, maxFrequency.length - 2)));
    }

    private static File required(File directory, String name) throws Exception {
        File file = new File(directory, name);
        if (!file.isFile() || file.length() == 0) throw new java.io.FileNotFoundException("Missing model file: " + file);
        return file;
    }

    private static void requireNames(OrtSession session, String[] inputs, String[] outputs) {
        if (!session.getInputNames().containsAll(Arrays.asList(inputs)) || !session.getOutputNames().containsAll(Arrays.asList(outputs)))
            throw new IllegalArgumentException("Incompatible GigaAM graph inputs/outputs");
    }

    private OnnxTensor floats(float[] values, long... shape) throws Exception {
        return OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), shape);
    }

    private OnnxTensor integer(OrtSession session, String input, long value, long... shape) throws Exception {
        NodeInfo node = session.getInputInfo().get(input);
        if (node == null || !(node.getInfo() instanceof TensorInfo)) throw new IllegalArgumentException("Missing tensor input " + input);
        OnnxJavaType type = ((TensorInfo) node.getInfo()).type;
        if (type == OnnxJavaType.INT64) return OnnxTensor.createTensor(environment, LongBuffer.wrap(new long[]{value}), shape);
        if (type == OnnxJavaType.INT32) return OnnxTensor.createTensor(environment, IntBuffer.wrap(new int[]{Math.toIntExact(value)}), shape);
        throw new IllegalArgumentException("Expected integer input " + input + ", found " + type);
    }

    private static OnnxTensor tensor(OrtSession.Result result, String name) {
        OnnxValue value = result.get(name).orElseThrow(() -> new IllegalStateException("Missing output " + name));
        if (!(value instanceof OnnxTensor)) throw new IllegalStateException("Not a tensor: " + name);
        return (OnnxTensor) value;
    }

    private static float[] flat(OnnxTensor tensor) {
        if (tensor.getInfo().type != OnnxJavaType.FLOAT) throw new IllegalStateException("Expected FP32 tensor");
        FloatBuffer buffer = tensor.getFloatBuffer();
        float[] values = new float[buffer.remaining()]; buffer.get(values);
        return values;
    }

    private static int scalarInt(OnnxTensor tensor) throws Exception {
        Object value = tensor.getValue();
        if (value instanceof int[] && ((int[]) value).length == 1) return ((int[]) value)[0];
        if (value instanceof long[] && ((long[]) value).length == 1) return Math.toIntExact(((long[]) value)[0]);
        throw new IllegalStateException("Expected integer length vector [1]");
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("GigaAM recognition cancelled");
    }

    @Override public synchronized void close() throws Exception {
        if (closed) return;
        closed = true;
        Exception failure = null;
        for (Slot slot : slots) slot.tensor.close();
        slots.clear();
        for (OrtSession session : new OrtSession[]{joint, decoder, encoder}) {
            if (session != null) try { session.close(); } catch (Exception e) {
                if (failure == null) failure = e; else failure.addSuppressed(e);
            }
        }
        joint = null; decoder = null; encoder = null;
        // OrtEnvironment is process-shared and deliberately not closed here.
        if (failure != null) throw failure;
    }

    interface Joint<S> { float[] score(S state) throws Exception; }
    interface Decoder<S> { S emit(S state, int token) throws Exception; }

    static final class Trace {
        final Trace previous;
        final int token, frame;
        Trace(Trace previous, int token, int frame) {
            this.previous = previous; this.token = token; this.frame = frame;
        }
    }

    private static final class Hyp<S> {
        final String prefix; // One char per token ID, independent of vocabulary spelling.
        S state;
        double mass, viterbi;
        Trace trace;
        Hyp(String prefix, S state, double mass, double viterbi, Trace trace) {
            this.prefix = prefix; this.state = state; this.mass = mass; this.viterbi = viterbi; this.trace = trace;
        }
    }

    /** Time-synchronous prefix beam, pruned separately at each nonblank depth. */
    static final class Beam<S> {
        private final int width, blank;
        private List<Hyp<S>> active = new ArrayList<>();
        Beam(S initial, int width, int blank) {
            this.width = width; this.blank = blank;
            active.add(new Hyp<>("", initial, 0, 0, null));
        }
        Trace best() { return active.get(0).trace; }

        private List<Hyp<S>> prune(List<Hyp<S>> paths) {
            paths.sort((a, b) -> Double.compare(b.mass, a.mass));
            return paths.subList(0, Math.min(width, paths.size()));
        }

        void step(int frame, Joint<S> joint, Decoder<S> decoder) throws Exception {
            Map<String, Hyp<S>> finished = new LinkedHashMap<>();
            for (int depth = 0; depth <= 3; depth++) {
                List<Hyp<S>> children = new ArrayList<>();
                for (Hyp<S> h : active) {
                    float[] scores = joint.score(h.state);
                    double max = scores[argmax(scores)], sum = 0;
                    for (float score : scores) sum += Math.exp(score - max);
                    double logSum = Math.log(sum);
                    double advance = (scores[blank] - max) - logSum;
                    double mass = h.mass + advance, viterbi = h.viterbi + advance;
                    Hyp<S> old = finished.get(h.prefix);
                    if (old == null) finished.put(h.prefix, new Hyp<>(h.prefix, h.state, mass, viterbi, h.trace));
                    else {
                        old.mass = Math.max(old.mass, mass) + Math.log1p(Math.exp(-Math.abs(old.mass - mass)));
                        if (viterbi > old.viterbi) { old.viterbi = viterbi; old.trace = h.trace; }
                    }
                    if (depth == 3) continue; // Even at the cap, advancing requires a scored blank.
                    int[] top = new int[Math.min(width, scores.length - 1)];
                    Arrays.fill(top, -1);
                    for (int id = 0; id < scores.length; id++) {
                        if (id == blank) continue;
                        for (int i = 0; i < top.length; i++) if (top[i] < 0 || scores[id] > scores[top[i]]) {
                            System.arraycopy(top, i, top, i + 1, top.length - i - 1);
                            top[i] = id; break;
                        }
                    }
                    for (int id : top) {
                        double emit = (scores[id] - max) - logSum;
                        children.add(new Hyp<>(h.prefix + (char) id, h.state, h.mass + emit, h.viterbi + emit,
                                new Trace(h.trace, id, frame)));
                    }
                }
                active = prune(children);
                // Delay decoder calls until after pruning; blanks never change predictor state.
                for (Hyp<S> h : active) h.state = decoder.emit(h.state, h.trace.token);
            }
            active = prune(new ArrayList<>(finished.values()));
        }
    }

    /** Dense quantized conditional natural logs, indexed by two previous chars + next char. */
    static final class CharLM {
        static final int N = 33; // space and contiguous а..я (ё maps to е)
        final short[] table = new short[N*N*N];
        CharLM(File file) throws java.io.IOException {
            try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(new FileInputStream(file)))) {
                if (in.readInt()!=0x52435431 || file.length()!=4+2*table.length) throw new java.io.IOException("Invalid RCT1 model: " + file);
                for (int i=0;i<table.length;i++) {
                    table[i]=in.readShort();
                    if (table[i]>0) throw new java.io.IOException("Positive LM log probability");
                }
            }
        }
        void extend(CtcHyp child, String token, double alpha, double bonus) {
            for (int i=0;i<token.length();i++) {
                char c=Character.toLowerCase(token.charAt(i));
                if (c=='ё') c='е';
                int id=c>='а' && c<='я' ? c-'а'+1 : c=='▁' || c==' ' ? 0 : -1;
                if (id<0 || (id==0 && child.ctx%N==0)) continue;
                child.lm += alpha*(table[child.ctx*N+id]/1024.0 + bonus);
                child.ctx=(child.ctx%N)*N+id;
            }
        }
    }

    private static final double NEG = Double.NEGATIVE_INFINITY;
    static double logAdd(double a, double b) {
        if (a==NEG || b==NEG) return Math.max(a,b);
        return Math.max(a,b)+Math.log1p(Math.exp(-Math.abs(a-b)));
    }
    static final class CtcHyp {
        final String key;
        double b=NEG, n=NEG, vb=NEG, vn=NEG, lm; // blank/nonblank mass and best alignment
        int ctx;
        Trace tb,tn;
        CtcHyp(String key){this.key=key;}
        Trace trace(){return vb>=vn?tb:tn;}
        double score(){return logAdd(b,n)+lm;}
    }

    /** Acoustic prefix mass stays separate from the deterministic LM score of its label string. */
    static CtcHyp ctc(float[] scores, String[] vocab, int blank, int width, int shortlist,
                      CharLM lm, double alpha, double bonus) throws InterruptedException {
        CtcHyp root=new CtcHyp(""); root.b=root.vb=0;
        List<CtcHyp> live=java.util.Collections.singletonList(root);
        int[] top=new int[Math.min(shortlist,vocab.length-1)];
        for (int base=0; base<scores.length; base+=vocab.length) {
            checkCancelled();
            Arrays.fill(top,-1);
            for (int i=0;i<vocab.length;i++) {
                if (!Float.isFinite(scores[base+i])) throw new IllegalStateException("Nonfinite CTC scores");
                if (i==blank) continue;
                for (int k=0;k<top.length;k++) if (top[k]<0 || scores[base+i]>scores[base+top[k]]) {
                    System.arraycopy(top,k,top,k+1,top.length-1-k); top[k]=i; break;
                }
            }
            Map<String,CtcHyp> next=new LinkedHashMap<>();
            for (CtcHyp h:live) {
                CtcHyp same=next.computeIfAbsent(h.key,CtcHyp::new);
                same.ctx=h.ctx; same.lm=h.lm;
                double mass=logAdd(h.b,h.n), best=Math.max(h.vb,h.vn);
                same.b=mass+scores[base+blank]; same.vb=best+scores[base+blank]; same.tb=h.trace();
                int last=h.key.isEmpty()?-1:h.key.charAt(h.key.length()-1);
                if (last>=0) { // repeat without blank: stay, no new character or LM cost
                    same.n=logAdd(same.n,h.n+scores[base+last]);
                    if (h.vn+scores[base+last]>same.vn) { same.vn=h.vn+scores[base+last]; same.tn=h.tn; }
                }
                for (int id:top) {
                    double from=id==last?h.b:mass;
                    if (from==NEG) continue;
                    String key=h.key+(char)id;
                    CtcHyp child=next.get(key);
                    if (child==null) {
                        child=new CtcHyp(key); child.ctx=h.ctx; child.lm=h.lm;
                        if (lm!=null) lm.extend(child,vocab[id],alpha,bonus);
                        next.put(key,child);
                    }
                    child.n=logAdd(child.n,from+scores[base+id]);
                    double v=(id==last?h.vb:best)+scores[base+id];
                    if (v>child.vn) {
                        child.vn=v; child.tn=new Trace(id==last?h.tb:h.trace(),id,base/vocab.length);
                    }
                }
            }
            live=new ArrayList<>(next.values());
            live.sort((a,b)->Double.compare(b.score(),a.score()));
            live=live.subList(0,Math.min(width,live.size()));
        }
        return live.get(0);
    }

    private static final class Prediction { float[] dec, h, c; }
    private static final class Emission {
        final String token; final int frame;
        Emission(String token, int frame) { this.token = token; this.frame = frame; }
    }
}

interface ChunkRecognizer extends AutoCloseable {
    default boolean pauseAware() { return false; }
    List<RecordingStore.Segment> recognize(float[] samples, Consumer<String> progress) throws Exception;
}
