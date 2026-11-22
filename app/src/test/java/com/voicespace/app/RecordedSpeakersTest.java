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

    private static java.io.File wav(int dataBytes, int declared, int rate) throws Exception {
        java.io.File file = java.io.File.createTempFile("speakers-", ".wav");
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44 + dataBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes("US-ASCII")).putInt(declared + 36).put("WAVEfmt ".getBytes("US-ASCII")).putInt(16)
                .putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes("US-ASCII")).putInt(declared);
        java.nio.file.Files.write(file.toPath(), b.array());
        return file;
    }

    @Test public void onlyFinalizedRecorderFilesSkipTheDecoder() throws Exception {
        java.io.File[] files = {wav(32000, 32000, 16000), wav(32000, 0, 16000), wav(32000, 32000, 44100),
                wav(3198, 3198, 16000), wav(32001, 32001, 16000), java.io.File.createTempFile("speakers-", ".m4a")};
        try {
            assertTrue(RecordedSpeakers.recorderWav(files[0]));
            for (int i = 1; i < files.length; i++) assertFalse("case " + i, RecordedSpeakers.recorderWav(files[i]));
            assertFalse(RecordedSpeakers.recorderWav(new java.io.File(files[0].getPath() + ".missing")));
        } finally { for (java.io.File file : files) file.delete(); }
    }
}
