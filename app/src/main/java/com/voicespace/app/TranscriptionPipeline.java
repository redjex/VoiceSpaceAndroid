package com.voicespace.app;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Local ASR then diarization; no fixed speaker count or invented timestamp alignment. */
final class TranscriptionPipeline {
    static void process(android.content.Context context, RecordingStore.Entry entry, File models, Consumer<String> progress) throws Exception {
        process(context, entry, models, progress, null);
    }
    static void process(android.content.Context context, RecordingStore.Entry entry, File models, Consumer<String> progress,
            Consumer<List<RecordingStore.Segment>> partial) throws Exception {
        process(context, entry, models, progress, partial, GigaAmRecognizer::new);
    }
    interface RecognizerFactory { ChunkRecognizer open(File models) throws Exception; }
    static void process(android.content.Context context, RecordingStore.Entry entry, File models, Consumer<String> progress,
            Consumer<List<RecordingStore.Segment>> partial, RecognizerFactory factory) throws Exception {
        progress.accept(context.getString(R.string.op_reading_audio));
        try (PcmChunks scratch = new PcmChunks(context.getCacheDir())) {
            PcmChunks.Feed feed = new PcmChunks.Feed();
            // Decoding only has to stay ahead of recognition, so the model loads and the first chunk starts meanwhile.
            Thread decoder = new Thread(() -> {
                try { AudioDecoder.decode(entry.audioPath, scratch.file, feed); feed.finish(null); }
                catch (Throwable error) { feed.finish(error); }
            }, "voicespace-audio-decoder");
            decoder.start();
            try {
                processDecoded(context, entry, models, scratch.file, feed, progress, partial, factory);
            } finally {
                decoder.interrupt();
                boolean interrupted = Thread.interrupted();
                while (decoder.isAlive()) {
                    try { decoder.join(); } catch (InterruptedException cancelled) { interrupted = true; }
                }
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private static void processDecoded(android.content.Context context, RecordingStore.Entry entry, File models, File audio, PcmChunks.Feed feed,
            Consumer<String> progress, Consumer<List<RecordingStore.Segment>> partial, RecognizerFactory factory) throws Exception {
        List<RecordingStore.Segment> words = new ArrayList<>();
        feed.await(1); // An unreadable file fails here, before any model is loaded.
        String recognizing = context.getString(R.string.op_recognizing_russian);
        progress.accept(recognizing);
        try (ChunkRecognizer recognizer = factory.open(models)) {
            PcmChunks.forEach(audio, recognizer.pauseAware(), feed, (chunk, offset, total) -> {
                List<RecordingStore.Segment> recognized = recognizer.recognize(chunk, null);
                long shiftMs = offset * 1000 / AsrBoundary.RATE;
                for (RecordingStore.Segment word : recognized) {
                    word.startMs += shiftMs; word.endMs += shiftMs;
                }
                words.addAll(recognized);
                if (partial != null && !recognized.isEmpty()) partial.accept(group(words));
                progress.accept(total > 0 ? "ASR: " + (offset + chunk.length) * 100 / total + "%" : recognizing);
            });
        }
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        entry.speakerCount = 0;
        if (words.isEmpty()) { entry.segments = words; entry.status = "no_speech"; return; }
        List<NemotronDiarizer.Turn> turns;
        try (NemotronDiarizer diarizer = new NemotronDiarizer(models)) {
            progress.accept(context.getString(R.string.op_separating_speakers));
            turns = diarizer.diarize(audio, progress);
        } catch (InterruptedException cancelled) { throw cancelled; }
        catch (java.util.concurrent.CancellationException cancelled) { throw cancelled; }
        catch (Exception unavailable) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            entry.segments = group(words); entry.status = "speaker_error"; return;
        }
        entry.speakerCount = assignSpeakers(words, turns);
        entry.segments = group(words);
        entry.status = "completed";
    }

    static int assignSpeakers(List<RecordingStore.Segment> words, List<NemotronDiarizer.Turn> turns) throws InterruptedException {
        return SpeakerAlignment.assign(words, turns);
    }
    static List<RecordingStore.Segment> group(List<RecordingStore.Segment> words) {
        List<RecordingStore.Segment> result = new ArrayList<>();
        RecordingStore.Segment current = null;
        for (RecordingStore.Segment word : words) {
            String text = word.text == null ? "" : word.text.trim();
            if (text.isEmpty()) continue;
            String speaker = word.speaker == null ? "" : word.speaker;
            if (current == null || !current.speaker.equals(speaker) || word.startMs - current.endMs > 900
                    || word.endMs - current.startMs > 6000 || ".!?…".indexOf(current.text.charAt(current.text.length() - 1)) >= 0) {
                current = new RecordingStore.Segment();
                current.startMs = word.startMs; current.endMs = word.endMs;
                current.speaker = speaker; current.text = text;
                result.add(current);
            } else {
                current.endMs = Math.max(current.endMs, word.endMs);
                current.text += (",.:;!?…".indexOf(text.charAt(0)) >= 0 ? "" : " ") + text;
            }
        }
        return result;
    }
}
