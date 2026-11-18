package com.voicespace.app;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Speaker-only pass. Never mutate the saved transcript while inference is in flight. */
final class RecordedSpeakers {
    static boolean apply(RecordingStore.Entry entry, List<RecordingStore.Segment> source, File models, File cache,
            Consumer<String> progress) throws Exception {
        List<NemotronDiarizer.Turn> turns;
        try (PcmChunks scratch = new PcmChunks(cache)) {
            AudioDecoder.decode(entry.audioPath, scratch.file);
            try (NemotronDiarizer diarizer = new NemotronDiarizer(models)) {
                turns = diarizer.diarize(scratch.file, progress);
            }
        }
        return applyTurns(entry, source, turns);
    }

    static boolean applyTurns(RecordingStore.Entry entry, List<RecordingStore.Segment> source,
            List<NemotronDiarizer.Turn> turns) throws InterruptedException {
        List<RecordingStore.Segment> labeled = new ArrayList<>(source.size());
        for (RecordingStore.Segment s : source) {
            RecordingStore.Segment copy = new RecordingStore.Segment();
            copy.startMs = s.startMs; copy.endMs = s.endMs; copy.text = s.text;
            labeled.add(copy);
        }
        int count = TranscriptionPipeline.assignSpeakers(labeled, turns);
        if (count == 0) return false;
        entry.segments = TranscriptionPipeline.group(labeled);
        entry.speakerCount = count;
        return true;
    }
}
