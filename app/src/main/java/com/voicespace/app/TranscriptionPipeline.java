package com.voicespace.app;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Comparator;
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
        entry.speakerCount = assignSpeakers(words, turns);
        entry.segments = group(words);
        entry.status = "completed";
    }

    /** Sweep time-ordered turns, retaining brief replies and distinguishing hand-offs from overlap. */
    static int assignSpeakers(List<RecordingStore.Segment> words, List<NemotronDiarizer.Turn> turns) throws InterruptedException {
        List<NemotronDiarizer.Turn> ordered = new ArrayList<>(turns);
        ordered.sort(Comparator.comparingLong(t -> t.startMs));
        List<NemotronDiarizer.Turn> candidates = new ArrayList<>();
        Set<Integer> speakers = new LinkedHashSet<>();
        int next = 0;
        for (RecordingStore.Segment word : words) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            candidates.removeIf(turn -> turn.endMs <= word.startMs);
            while (next < ordered.size() && ordered.get(next).startMs < word.endMs) {
                NemotronDiarizer.Turn turn = ordered.get(next++);
                if (turn.endMs > word.startMs) candidates.add(turn);
            }
            long[] coverage = new long[9];
            for (NemotronDiarizer.Turn turn : candidates) {
                if (turn.speaker >= 1 && turn.speaker <= 8)
                    coverage[turn.speaker] += Math.max(0, Math.min(word.endMs, turn.endMs) - Math.max(word.startMs, turn.startMs));
            }
            int primary = 0;
            for (int s = 1; s <= 8; s++) if (coverage[s] > coverage[primary]) primary = s;
            Set<Integer> active = new LinkedHashSet<>();
            if (primary != 0) active.add(primary);
            for (NemotronDiarizer.Turn turn : candidates) {
                if (turn.speaker < 1 || turn.speaker > 8 || turn.speaker == primary
                        || coverage[turn.speaker] < coverage[primary] * .6) continue;
                for (NemotronDiarizer.Turn main : candidates) {
                    if (main.speaker == primary && Math.min(word.endMs, Math.min(main.endMs, turn.endMs))
                            > Math.max(word.startMs, Math.max(main.startMs, turn.startMs))) {
                        active.add(turn.speaker); break;
                    }
                }
            }
            speakers.addAll(active);
            if (active.size() == 1) word.speaker = String.valueOf(active.iterator().next());
            else if (active.size() > 1) {
                StringBuilder label = new StringBuilder("Спикеры ");
                for (int id = 1; id <= 8; id++) if (active.contains(id)) {
                    if (label.length() > 8) label.append(" + "); label.append(id);
                }
                word.speaker = label.toString();
            } else word.speaker = "";
        }
        return speakers.size();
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
