package com.voicespace.app;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class RecordedSpeakersTest {
    private RecordingStore.Segment word(String text, long start) {
        RecordingStore.Segment s = new RecordingStore.Segment();
        s.startMs = start; s.endMs = start + 100; s.text = text;
        return s;
    }

    @Test public void livePreviewSplitsAtSpeakerChangeWithoutChangingRecognizedWords() throws Exception {
        List<RecordingStore.Segment> words = Arrays.asList(word("Добрый", 10), word("день", 200));
        RecordingStore.Entry e = new RecordingStore.Entry();
        e.segments = TranscriptionPipeline.group(words);
        assertEquals(1, e.segments.size());
        assertTrue(RecordedSpeakers.applyTurns(e, words, Arrays.asList(
                new NemotronDiarizer.Turn(0, 150, 1), new NemotronDiarizer.Turn(180, 330, 2))));
        assertEquals(2, e.speakerCount);
        assertEquals("Добрый", e.segments.get(0).text);
        assertEquals("2", e.segments.get(1).speaker);
        assertEquals("", words.get(1).speaker);
    }

    @Test public void noTurnsRetainsPreviouslySavedLabelsAndText() throws Exception {
        RecordingStore.Entry e = new RecordingStore.Entry();
        RecordingStore.Segment s = word("Привет", 1000); s.speaker = "1";
        e.segments.add(s); e.speakerCount = 1;
        assertFalse(RecordedSpeakers.applyTurns(e, e.segments, Collections.emptyList()));
        assertSame(s, e.segments.get(0)); assertEquals("1", s.speaker); assertEquals(1, e.speakerCount);
    }
}
