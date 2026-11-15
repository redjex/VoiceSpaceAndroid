package com.voicespace.app;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Local ASR then diarization; no fixed speaker count or invented timestamp alignment. */
final class TranscriptionPipeline {
    static void process(RecordingStore.Entry entry, File models, Consumer<String> progress) throws Exception {
        progress.accept("Читаем аудио…");
        float[] audio = AudioDecoder.decode(entry.audioPath);
        List<RecordingStore.Segment> words;
        progress.accept("Распознаём русскую речь…");
        try (GigaAmRecognizer recognizer = new GigaAmRecognizer(models)) {
            words = recognizer.recognize(audio, progress);
        }
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        entry.speakerCount = 0;
        if (words.isEmpty()) { entry.segments = words; entry.status = "no_speech"; return; }
        List<NemotronDiarizer.Turn> turns;
        try (NemotronDiarizer diarizer = new NemotronDiarizer(models)) {
            progress.accept("Разделяем спикеров…");
            turns = diarizer.diarize(audio, progress);
        } catch (InterruptedException cancelled) { throw cancelled; }
        catch (java.util.concurrent.CancellationException cancelled) { throw cancelled; }
        catch (Exception unavailable) {
            entry.segments = group(words); entry.status = "speaker_error"; return;
        }
        Set<Integer> speakers = new LinkedHashSet<>();
        turns.removeIf(turn -> turn.endMs - turn.startMs < 250);
        for (NemotronDiarizer.Turn turn : turns) speakers.add(turn.speaker);
        entry.speakerCount = speakers.size();
        for (RecordingStore.Segment word : words) {
            Set<Integer> active = new LinkedHashSet<>();
            long best = 0;
            for (NemotronDiarizer.Turn turn : turns) {
                long overlap = Math.min(word.endMs, turn.endMs) - Math.max(word.startMs, turn.startMs);
                if (overlap > 0) best = Math.max(best, overlap);
            }
            for (NemotronDiarizer.Turn turn : turns) {
                long overlap = Math.min(word.endMs, turn.endMs) - Math.max(word.startMs, turn.startMs);
                if (overlap > 0 && overlap >= best * .6) active.add(turn.speaker);
            }
            if (active.size() == 1) word.speaker = String.valueOf(active.iterator().next());
            else if (active.size() > 1) {
                StringBuilder label = new StringBuilder("Спикеры ");
                for (int id : active) { if (label.length() > 8) label.append(" + "); label.append(id); }
                word.speaker = label.toString();
            } else word.speaker = "";
        }
        entry.segments = group(words);
        entry.status = "completed";
    }
    private static List<RecordingStore.Segment> group(List<RecordingStore.Segment> words) {
        List<RecordingStore.Segment> result = new ArrayList<>();
        RecordingStore.Segment current = null;
        for (RecordingStore.Segment word : words) {
            if (word.text == null || word.text.trim().isEmpty()) continue;
            if (current == null || !current.speaker.equals(word.speaker) || word.startMs - current.endMs > 900
                    || word.endMs - current.startMs > 6000 || current.text.matches(".*[.!?…]$")) {
                current = new RecordingStore.Segment();
                current.startMs = word.startMs; current.endMs = word.endMs;
                current.speaker = word.speaker == null ? "" : word.speaker; current.text = word.text;
                result.add(current);
            } else {
                current.endMs = Math.max(current.endMs, word.endMs);
                current.text += (word.text.matches("^[,.:;!?].*") ? "" : " ") + word.text;
            }
        }
        return result;
    }
}
