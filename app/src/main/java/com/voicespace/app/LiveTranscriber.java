package com.voicespace.app;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Reads only published PCM samples. One reusable ASR session, bounded memory, no audio queue. */
final class LiveTranscriber {
    interface Decoder extends AutoCloseable {
        List<RecordingStore.Segment> decode(float[] samples) throws Exception;
        void close() throws Exception;
    }
    private final File audio;
    private final LongSupplier available;
    private volatile boolean finished;
    private volatile boolean cancelled;
    private volatile Thread speakerThread;
    LiveTranscriber(File audio, LongSupplier available) { this.audio = audio; this.available = available; }
    void finish() { finished = true; }
    void cancel() {
        cancelled = true;
        Thread thread = speakerThread;
        if (thread != null) thread.interrupt();
    }

    /** Published segments are independent of mutable word-level alignment state. */
    static final class Update {
        final List<RecordingStore.Segment> segments;
        final int speakers;
        final boolean speakerFailed;
        Update(List<RecordingStore.Segment> segments, int speakers, boolean speakerFailed) {
            this.segments = segments; this.speakers = speakers; this.speakerFailed = speakerFailed;
        }
    }

    // Only text and turn metadata grow (the recorder limits a session to one hour).
    // PCM/model work never queues in memory, irrespective of the relative worker speeds.
    private final List<RecordingStore.Segment> words = new ArrayList<>();
    private List<NemotronDiarizer.Turn> turns = Collections.emptyList();
    private boolean speakerFailed;
    private synchronized void publish(List<RecordingStore.Segment> chunk, List<NemotronDiarizer.Turn> timeline,
                                      boolean failed, Consumer<Update> output) {
        if (chunk != null) words.addAll(chunk);
        if (timeline != null) turns = timeline;
        speakerFailed |= failed;
        try {
            int speakers = SpeakerAlignment.assign(words, turns);
            output.accept(new Update(TranscriptionPipeline.group(words), speakers, speakerFailed));
        } catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); }
    }

    void runLive(File models, Consumer<Update> output) throws Exception {
        Thread speaker = new Thread(() -> {
            if (cancelled) return;
            try (NemotronDiarizer diarizer = new NemotronDiarizer(models)) {
                diarizer.follow(audio, () -> finished, timeline -> publish(null, timeline, false, output));
            } catch (Exception | OutOfMemoryError unavailable) {
                if (!Thread.currentThread().isInterrupted()) publish(null, null, true, output);
            }
        }, "voicespace-live-speakers");
        speakerThread = speaker;
        try {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
            speaker.start();
            run(models, chunk -> publish(chunk, null, false, output));
            speaker.join(); // On normal stop both independent readers must drain the tail.
        } finally {
            speaker.interrupt();
            boolean interrupted = Thread.interrupted();
            while (speaker.isAlive()) {
                try { speaker.join(); }
                catch (InterruptedException cancelled) { interrupted = true; speaker.interrupt(); }
            }
            if (interrupted) Thread.currentThread().interrupt();
            speakerThread = null;
        }
    }

    void run(File models, Consumer<List<RecordingStore.Segment>> output) throws Exception {
        try (GigaAmRecognizer recognizer = new GigaAmRecognizer(models)) {
            run(new Decoder() {
                public List<RecordingStore.Segment> decode(float[] pcm) throws Exception { return recognizer.recognize(pcm, null); }
                public void close() { }
            }, output);
        }
    }
    void run(Decoder decoder, Consumer<List<RecordingStore.Segment>> output) throws Exception {
        long cursor = 0;
        int nextCheck = AsrBoundary.LIVE_MIN;
        try (Decoder owned = decoder) {
            while (true) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                // Read finish before available, so stop's final sample publication is visible.
                boolean ending = finished;
                long remaining = available.getAsLong() - cursor;
                if (remaining < nextCheck && !ending) { Thread.sleep(100); continue; }
                if (remaining <= 0 && ending) return;
                int length = (int) Math.min(AsrBoundary.LIVE_MAX, remaining);
                float[] pcm = new float[length];
                try (RandomAccessFile input = new RandomAccessFile(audio, "r")) {
                    input.seek(44 + cursor * 2);
                    byte[] bytes = new byte[length * 2]; input.readFully(bytes);
                    for (int i = 0; i < length; i++)
                        pcm[i] = (short) ((bytes[2 * i] & 255) | (bytes[2 * i + 1] << 8)) / 32768f;
                }
                // Prefer a quiet boundary near the end; consume every sample exactly once.
                int cut = AsrBoundary.liveEnd(pcm, remaining, ending);
                if (cut == 0) { nextCheck = Math.min(AsrBoundary.LIVE_MAX, length + AsrBoundary.RATE / 2); continue; }
                nextCheck = AsrBoundary.LIVE_MIN;
                if (cut < length) { length = cut; pcm = java.util.Arrays.copyOf(pcm, cut); }
                List<RecordingStore.Segment> words = owned.decode(pcm);
                for (RecordingStore.Segment segment : words) {
                    segment.startMs += cursor * 1000 / 16000;
                    segment.endMs += cursor * 1000 / 16000;
                }
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                if (!words.isEmpty()) output.accept(words);
                cursor += length;
            }
        }
    }
}
