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
    interface RecognizerFactory { GigaAmRecognizer open(File models) throws Exception; }
    static void process(android.content.Context context, RecordingStore.Entry entry, File models, Consumer<String> progress,
            Consumer<List<RecordingStore.Segment>> partial, RecognizerFactory factory) throws Exception {
        progress.accept(context.getString(R.string.op_reading_audio));
        try (PcmChunks scratch = new PcmChunks(context.getCacheDir())) {
            AudioDecoder.decode(entry.audioPath, scratch.file);
            processDecoded(context, entry, models, scratch.file, progress, partial, factory);
        }
    }

    private static void processDecoded(android.content.Context context, RecordingStore.Entry entry, File models, File audio,
            Consumer<String> progress, Consumer<List<RecordingStore.Segment>> partial, RecognizerFactory factory) throws Exception {
        List<RecordingStore.Segment> words = new ArrayList<>();
        progress.accept(context.getString(R.string.op_recognizing_russian));
        try (GigaAmRecognizer recognizer = factory.open(models)) {
            PcmChunks.forEach(audio, recognizer.pauseAware(), (chunk, offset, total) -> {
                List<RecordingStore.Segment> recognized = recognizer.recognize(chunk, null);
                long shiftMs = offset * 1000 / AsrBoundary.RATE;
                for (RecordingStore.Segment word : recognized) {
                    word.startMs += shiftMs; word.endMs += shiftMs;
                }
                words.addAll(recognized);
                if (partial != null && !recognized.isEmpty()) partial.accept(group(words));
                progress.accept("GigaAM: " + (offset + chunk.length) * 100 / total + "%");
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
