package com.voicespace.app;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class StrongQuantizedRecognizer implements ChunkRecognizer {
    private long ctx, duration;
    private List<RecordingStore.Segment> words;
    private static native long open(String path);
    private native void decode(long ctx, float[] samples);
    private static native void free(long ctx);

    StrongQuantizedRecognizer(File models) throws IOException {
        File model = new File(models, "whisper-turbo/ggml-large-v3-turbo-q5_0.bin");
        if (model.length() != 574041195L) throw new IOException("Missing or incomplete: " + model);
        System.loadLibrary("voicewhisper");
        ctx = open(model.getAbsolutePath());
        if (ctx == 0) throw new IOException("whisper.cpp could not load " + model);
    }

    @Override public List<RecordingStore.Segment> recognize(float[] samples, Consumer<String> progress) {
        duration = (samples.length + 15L) / 16;
        words = new ArrayList<>();
        decode(ctx, samples);
        return words;
    }

    private void word(long start, long end, byte[] utf8) {
        String text = new String(utf8, StandardCharsets.UTF_8).trim();
        if (text.isEmpty() || duration == 0) return;
        RecordingStore.Segment s = new RecordingStore.Segment();
        s.startMs = Math.max(0, Math.min(duration - 1, start));
        s.endMs = Math.max(s.startMs + 1, Math.min(duration, end));
        s.text = text;
        words.add(s);
    }
    @Override public void close() { if (ctx != 0) { free(ctx); ctx = 0; } }
}
