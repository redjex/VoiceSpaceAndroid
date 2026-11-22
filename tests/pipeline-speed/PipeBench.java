package com.voicespace.app;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Runs one production stage (or the whole offline pipeline) once and returns seconds per stage plus an output digest. */
public final class PipeBench {
    private static String hex(MessageDigest digest) {
        StringBuilder out = new StringBuilder();
        for (byte b : digest.digest()) out.append(String.format("%02x", b & 255));
        return out.substring(0, 16);
    }
    private static double since(long start) { return (System.nanoTime() - start) * 1e-9; }

    public static Map<String, Object> run(String mode, String models, String audio, String cache, String dump) throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        File cacheDir = new File(cache); cacheDir.mkdirs();
        long start = System.nanoTime();
        if (mode.equals("decode")) {
            File out = File.createTempFile("decode-", ".pcm", cacheDir);
            try {
                AudioDecoder.decode(audio, out);
                result.put("decode", since(start));
                digest.update(Files.readAllBytes(out.toPath()));
            } finally { out.delete(); }
        } else if (mode.equals("chunks") || mode.equals("frontend")) {
            File out = File.createTempFile("decode-", ".pcm", cacheDir);
            try {
                AudioDecoder.decode(audio, out);
                GigaAmFrontend frontend = new GigaAmFrontend();
                start = System.nanoTime();
                double[] features = {0};
                PcmChunks.forEach(out, (chunk, offset, total) -> {
                    ByteBuffer bytes = ByteBuffer.allocate(8 + chunk.length * 4);
                    if (mode.equals("frontend")) {
                        long t = System.nanoTime();
                        float[] mel = frontend.extract(chunk, 0, Math.max(320, chunk.length));
                        features[0] += since(t);
                        bytes = ByteBuffer.allocate(8 + mel.length * 4); bytes.putLong(offset); bytes.asFloatBuffer().put(mel);
                    } else { bytes.putLong(offset); bytes.asFloatBuffer().put(chunk); }
                    digest.update(bytes.array());
                });
                result.put(mode, mode.equals("frontend") ? features[0] : since(start));
            } finally { out.delete(); }
        } else if (mode.equals("pipeline")) {
            RecordingStore.Entry entry = new RecordingStore.Entry();
            entry.audioPath = audio;
            double[] open = {0}, recognize = {0}, first = {-1}, lastChunk = {0}, firstChunk = {-1};
            int[] partials = {0}, chunks = {0};
            List<String> marks = new ArrayList<>();
            List<Double> times = new ArrayList<>();
            final long origin = start;
            Consumer<String> progress = status -> {
                if (status.startsWith("string#") || status.equals("Diarization 100%") || status.equals("Diarization 0%")) {
                    marks.add(status); times.add(since(origin));
                }
            };
            TranscriptionPipeline.process(new android.content.Context(cacheDir), entry, new File(models), progress, segments -> {
                if (first[0] < 0) first[0] = since(origin);
                partials[0]++;
            }, directory -> {
                long t = System.nanoTime();
                ChunkRecognizer inner = new GigaAmRecognizer(directory);
                open[0] = since(t);
                result.put("asr_open_at", since(origin));
                return new ChunkRecognizer() {
                    public boolean pauseAware() { return inner.pauseAware(); }
                    public List<RecordingStore.Segment> recognize(float[] samples, Consumer<String> p) throws Exception {
                        long begin = System.nanoTime();
                        if (firstChunk[0] < 0) firstChunk[0] = since(origin);
                        List<RecordingStore.Segment> words = inner.recognize(samples, p);
                        recognize[0] += since(begin); chunks[0]++; lastChunk[0] = since(origin);
                        return words;
                    }
                    public void close() throws Exception { inner.close(); }
                };
            });
            double total = since(start);
            double reading = -1, recognizing = -1, separating = -1, diarized = -1;
            for (int i = 0; i < marks.size(); i++) {
                if (marks.get(i).equals("string#1")) reading = times.get(i);
                if (marks.get(i).equals("string#2")) recognizing = times.get(i);
                if (marks.get(i).equals("string#3")) separating = times.get(i);
                if (marks.get(i).equals("Diarization 100%")) diarized = times.get(i);
            }
            result.put("total", total);
            result.put("first_text", first[0]);
            result.put("first_chunk_start", firstChunk[0]);
            result.put("before_open", (Double) result.get("asr_open_at") - open[0]);
            result.put("first_chunk_time", first[0] - firstChunk[0]);
            result.put("asr_open", open[0]);
            result.put("asr_recognize", recognize[0]);
            result.put("asr_done_at", lastChunk[0]);
            result.put("diar_ready_at", separating);
            result.put("diar_swap", separating - lastChunk[0]);
            result.put("diarize", diarized - separating);
            result.put("finish", total - diarized);
            result.put("chunks", chunks[0]);
            result.put("status", entry.status + "/" + entry.speakerCount);
            StringBuilder text = new StringBuilder();
            for (RecordingStore.Segment s : entry.segments)
                text.append(s.startMs).append('\t').append(s.endMs).append('\t').append(s.speaker).append('\t').append(s.text).append('\n');
            byte[] bytes = text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            digest.update(bytes);
            if (dump != null) Files.write(new File(dump).toPath(), bytes);
            result.put("segments", entry.segments.size());
        } else throw new IllegalArgumentException(mode);
        result.put("digest", hex(digest));
        return result;
    }
}
