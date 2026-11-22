package com.voicespace.app;

import java.io.File;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/** Experiment only, nothing here ships: recognition then diarization (as in production) against both at once.
 *  java OverlapBench MODELS AUDIO.wav CACHE seq|overlap REPEATS */
public final class OverlapBench {
    public static void main(String[] args) throws Exception {
        File models = new File(args[0]), cache = new File(args[2]); cache.mkdirs();
        boolean overlap = args[3].equals("overlap");
        try (PcmChunks scratch = new PcmChunks(cache)) {
            AudioDecoder.decode(args[1], scratch.file);
            for (int round = 0; round < Integer.parseInt(args[4]); round++) {
                List<RecordingStore.Segment> words = new ArrayList<>();
                List<NemotronDiarizer.Turn> turns = new ArrayList<>();
                Throwable[] failure = {null};
                double[] diar = {0};
                Thread speakers = new Thread(() -> {
                    long t = System.nanoTime();
                    try (NemotronDiarizer diarizer = new NemotronDiarizer(models)) { turns.addAll(diarizer.diarize(scratch.file, null)); }
                    catch (Throwable error) { failure[0] = error; }
                    diar[0] = (System.nanoTime() - t) * 1e-9;
                });
                long start = System.nanoTime();
                if (overlap) speakers.start();
                try (GigaAmRecognizer recognizer = new GigaAmRecognizer(models)) {
                    PcmChunks.forEach(scratch.file, (chunk, offset, total) -> {
                        for (RecordingStore.Segment word : recognizer.recognize(chunk, null)) {
                            word.startMs += offset / 16; word.endMs += offset / 16; words.add(word);
                        }
                    });
                }
                double asr = (System.nanoTime() - start) * 1e-9;
                if (!overlap) speakers.start();
                speakers.join();
                if (failure[0] != null) throw new IllegalStateException(failure[0]);
                double total = (System.nanoTime() - start) * 1e-9;
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                StringBuilder text = new StringBuilder();
                for (RecordingStore.Segment w : words) text.append(w.startMs).append(' ').append(w.endMs).append(' ').append(w.text).append('\n');
                for (NemotronDiarizer.Turn t : turns) text.append(t.startMs).append(' ').append(t.endMs).append(' ').append(t.speaker).append('\n');
                StringBuilder hex = new StringBuilder();
                for (byte b : digest.digest(text.toString().getBytes("UTF-8"))) hex.append(String.format("%02x", b & 255));
                System.out.printf(java.util.Locale.ROOT, "%s asr=%.2f diar=%.2f total=%.2f digest=%s%n", args[3], asr, diar[0], total, hex.substring(0, 16));
            }
        }
    }
}
