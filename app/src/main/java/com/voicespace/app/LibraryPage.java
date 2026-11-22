package com.voicespace.app;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Pure list logic for the finished recordings tab. */
final class LibraryPage {
    static final int TEXT = 0, AUDIO = 1, PROCESSING = 2, NO_SPEECH = 3, UNFINISHED = 4;
    private LibraryPage() { }

    static List<RecordingStore.Entry> visible(List<RecordingStore.Entry> entries) {
        List<RecordingStore.Entry> result = new ArrayList<>();
        if (entries != null) for (RecordingStore.Entry entry : entries)
            if (entry != null && !"recording".equals(entry.status)) result.add(entry);
        result.sort((a, b) -> Long.compare(b.createdAt, a.createdAt));
        return result;
    }
    static int state(RecordingStore.Entry entry) {
        if ("processing".equals(entry.status)) return PROCESSING;
        if (!entry.segments.isEmpty()) return TEXT;
        if ("no_speech".equals(entry.status)) return NO_SPEECH;
        return "failed".equals(entry.status) ? UNFINISHED : AUDIO;
    }
    static String duration(long ms) {
        long seconds = Math.max(0, ms) / 1000;
        return seconds >= 3600
                ? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                : String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }
    static long dayStart(long millis, TimeZone zone) {
        Calendar calendar = Calendar.getInstance(zone, Locale.ROOT);
        calendar.setTimeInMillis(millis);
        calendar.set(Calendar.HOUR_OF_DAY, 0); calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0); calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }
    static long daysAgo(long millis, long now, TimeZone zone) {
        return Math.round((dayStart(now, zone) - dayStart(millis, zone)) / 86400000d);
    }
    static boolean sameYear(long millis, long now, TimeZone zone) {
        Calendar a = Calendar.getInstance(zone, Locale.ROOT), b = Calendar.getInstance(zone, Locale.ROOT);
        a.setTimeInMillis(millis); b.setTimeInMillis(now);
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR);
    }
}
