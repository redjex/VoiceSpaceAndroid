package com.voicespace.app;

import org.junit.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class TranscriptionPipelineTest {
    private static RecordingStore.Segment word(long start, long end) {
        RecordingStore.Segment w = new RecordingStore.Segment();
        w.startMs = start; w.endMs = end; w.text = "да"; return w;
    }
    private static NemotronDiarizer.Turn turn(long start, long end, int id) {
        return new NemotronDiarizer.Turn(start, end, id);
    }

    @Test public void separatesHandOffFromSustainedOverlapAndKeepsBriefReply() throws Exception {
        RecordingStore.Segment cross = word(0, 200), both = word(300, 410), reply = word(410, 450);
        int count = TranscriptionPipeline.assignSpeakers(Arrays.asList(reply, cross, both), Arrays.asList(
                turn(410, 450, 7), turn(100, 200, 2), turn(0, 110, 8), turn(300, 410, 8), turn(330, 410, 2)));
        assertEquals("8", cross.speaker); assertEquals("Спикеры 2 + 8", both.speaker);
        assertEquals("7", reply.speaker); assertEquals(3, count);
    }

    @Test public void bridgesOnlyShortUnambiguousInteriorDropout() throws Exception {
        List<RecordingStore.Segment> w = Arrays.asList(word(0, 20), word(100, 140), word(200, 240),
                word(320, 360), word(540, 600));
        TranscriptionPipeline.assignSpeakers(w, Arrays.asList(turn(40, 100, 1), turn(160, 200, 1),
                turn(240, 320, 2), turn(500, 540, 2)));
        assertArrayEquals(new String[]{"", "1", "", "", ""}, w.stream().map(s -> s.speaker).toArray());
    }

    @Test public void duplicateTurnsCannotOutvoteMajoritySpeaker() throws Exception {
        RecordingStore.Segment word = word(0, 100), invalid = word(80, 80);
        int count = TranscriptionPipeline.assignSpeakers(Arrays.asList(word, invalid), Arrays.asList(
                turn(0, 40, 1), turn(0, 40, 1), turn(40, 100, 2), turn(0, 100, 9), turn(100, 90, 3)));
        assertEquals("2", word.speaker); assertEquals("", invalid.speaker); assertEquals(1, count);
    }

    @Test public void groupingKeepsSentenceAndSpeakerBoundariesWithoutMutatingWords() {
        RecordingStore.Segment one = word(0, 40), stop = word(40, 80), two = word(80, 120), three = word(120, 160);
        one.speaker = null; stop.speaker = ""; stop.text = " … "; three.speaker = "2";
        List<RecordingStore.Segment> result = TranscriptionPipeline.group(Arrays.asList(one, stop, two, three));
        assertEquals(3, result.size()); assertEquals("да…", result.get(0).text); assertEquals(80, result.get(0).endMs);
        assertEquals("да", one.text); assertEquals(40, one.endMs);
    }

    @Test public void cancellationDoesNotPublishNewLabel() {
        RecordingStore.Segment w = word(0, 100); w.speaker = "original";
        Thread.currentThread().interrupt();
        try {
            TranscriptionPipeline.assignSpeakers(Arrays.asList(w), Arrays.asList(turn(0, 100, 1)));
            fail("Expected interruption");
        } catch (InterruptedException expected) { assertEquals("original", w.speaker); }
        finally { Thread.interrupted(); }
    }
}
