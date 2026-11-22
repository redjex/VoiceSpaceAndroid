package com.voicespace.app;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.List;
import java.util.TimeZone;

public class LibraryPageTest {
    private RecordingStore.Entry entry(String status, long createdAt, String... texts) {
        RecordingStore.Entry e = new RecordingStore.Entry();
        e.id = status + createdAt; e.status = status; e.createdAt = createdAt;
        for (String text : texts) {
            RecordingStore.Segment s = new RecordingStore.Segment(); s.text = text; e.segments.add(s);
        }
        return e;
    }
    @Test public void hidesActiveRecordingAndSortsNewestFirst() {
        List<RecordingStore.Entry> shown = LibraryPage.visible(Arrays.asList(
                entry("saved", 10), entry("recording", 40), entry("completed", 30, "a"), entry("failed", 20)));
        assertEquals(3, shown.size());
        assertEquals(30, shown.get(0).createdAt);
        assertEquals(20, shown.get(1).createdAt);
        assertEquals(10, shown.get(2).createdAt);
        assertTrue(LibraryPage.visible(null).isEmpty());
    }
    @Test public void resolvesStates() {
        assertEquals(LibraryPage.TEXT, LibraryPage.state(entry("completed", 1, "a")));
        assertEquals(LibraryPage.TEXT, LibraryPage.state(entry("failed", 1, "a")));
        assertEquals(LibraryPage.PROCESSING, LibraryPage.state(entry("processing", 1, "a")));
        assertEquals(LibraryPage.AUDIO, LibraryPage.state(entry("saved", 1)));
        assertEquals(LibraryPage.AUDIO, LibraryPage.state(entry("awaiting_models", 1)));
        assertEquals(LibraryPage.NO_SPEECH, LibraryPage.state(entry("no_speech", 1)));
        assertEquals(LibraryPage.UNFINISHED, LibraryPage.state(entry("failed", 1)));
    }
    @Test public void formatsDuration() {
        assertEquals("00:00", LibraryPage.duration(-5));
        assertEquals("05:07", LibraryPage.duration(307_900));
        assertEquals("1:02:03", LibraryPage.duration(3_723_000));
    }
    @Test public void countsCalendarDays() {
        TimeZone zone = TimeZone.getTimeZone("Europe/Moscow");
        long now = 1_700_000_000_000L;
        long midnight = LibraryPage.dayStart(now, zone);
        assertEquals(0, LibraryPage.daysAgo(midnight, now, zone));
        assertEquals(1, LibraryPage.daysAgo(midnight - 1, now, zone));
        assertEquals(2, LibraryPage.daysAgo(midnight - 86_400_001L, now, zone));
        assertTrue(LibraryPage.sameYear(midnight, now, zone));
        assertFalse(LibraryPage.sameYear(now - 400L * 86_400_000L, now, zone));
    }
}
