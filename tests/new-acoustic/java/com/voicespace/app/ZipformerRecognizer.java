package com.voicespace.app;

import com.k2fsa.sherpa.onnx.*;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.*;
import java.util.function.Consumer;

/** Offline Russian Zipformer, independent fbank frontend and transducer decoder. */
final class ZipformerRecognizer implements ChunkRecognizer {
    private final OfflineRecognizer engine;

    ZipformerRecognizer(File models) throws Exception {
        LibraryLoader.setAutoLoadEnabled(false);
        System.loadLibrary("sherpa-onnx-jni");
        File dir = new File(models, "zipformer-ru");
        OfflineTransducerModelConfig transducer = OfflineTransducerModelConfig.builder()
                .setEncoder(required(dir, "encoder.int8.onnx")).setDecoder(required(dir, "decoder.onnx"))
                .setJoiner(required(dir, "joiner.int8.onnx")).build();
        OfflineModelConfig model = OfflineModelConfig.builder().setTokens(required(dir, "tokens.txt"))
                .setProvider("cpu").setNumThreads(2).setTransducer(transducer).build();
        engine = new OfflineRecognizer(OfflineRecognizerConfig.builder().setOfflineModelConfig(model)
                .setDecodingMethod("modified_beam_search").setMaxActivePaths(4).build());
    }

    private static String required(File dir, String name) throws FileNotFoundException {
        File file = new File(dir, name);
        if (!file.isFile()) throw new FileNotFoundException(file.toString());
        return file.getAbsolutePath();
    }

    @Override public List<RecordingStore.Segment> recognize(float[] samples, Consumer<String> progress) {
        return recognizeObserved(samples, null);
    }

    // Test probe sees the native result from this decode, before word assembly.
    List<RecordingStore.Segment> recognizeObserved(float[] samples, Consumer<OfflineRecognizerResult> observer) {
        OfflineStream stream = engine.createStream();
        try {
            stream.acceptWaveform(samples, 16000);
            engine.decode(stream);
            OfflineRecognizerResult result = engine.getResult(stream);
            if (observer != null) observer.accept(result);
            String[] pieces = result.getTokens();
            float[] times = result.getTimestamps();
            if (pieces.length != times.length) throw new IllegalStateException("Token/timestamp mismatch");
            List<RecordingStore.Segment> words = new ArrayList<>();
            RecordingStore.Segment word = null;
            long duration = (samples.length + 15L) / 16;
            for (int i = 0; i < pieces.length; i++) {
                String piece = pieces[i].replace('\u2581', ' ');
                if (piece.startsWith(" ")) word = null;
                piece = piece.trim();
                if (piece.isEmpty()) continue;
                long t = Math.min(duration - 1, Math.max(0, Math.round(times[i] * 1000)));
                if (word == null) {
                    word = new RecordingStore.Segment();
                    word.text = ""; word.startMs = t;
                    words.add(word);
                }
                word.text += piece;
                word.endMs = Math.min(duration, t + 40);
            }
            return words;
        } finally { stream.release(); }
    }

    @Override public void close() { engine.release(); }
}
