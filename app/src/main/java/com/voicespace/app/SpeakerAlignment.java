package com.voicespace.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Aligns RNNT word intervals with recording-local diarization channels (1..8). */
final class SpeakerAlignment {
    private static final int CHANNELS = 8;
    // Two ASR emission frames. Bridge only a bounded dropout with the same sole speaker on both sides.
    private static final int MAX_DROPOUT_MS = 80;

    private static final class Edge {
        final long time;
        final int channel, delta;
        Edge(long time, int channel, int delta) { this.time = time; this.channel = channel; this.delta = delta; }
    }

    static int assign(List<RecordingStore.Segment> words, List<NemotronDiarizer.Turn> turns) throws InterruptedException {
        checkCancelled();
        List<Edge> edges = new ArrayList<>();
        for (NemotronDiarizer.Turn turn : turns) {
            checkCancelled();
            if (turn.speaker < 1 || turn.speaker > CHANNELS || turn.startMs < 0 || turn.endMs <= turn.startMs) continue;
            edges.add(new Edge(turn.startMs, turn.speaker - 1, 1));
            edges.add(new Edge(turn.endMs, turn.speaker - 1, -1));
        }
        edges.sort(Comparator.comparingLong(e -> e.time));
        long[] times = new long[edges.size()];
        int[] masks = new int[times.length], depth = new int[CHANNELS];
        int n = 0, mask = 0;
        for (int i = 0; i < edges.size();) {
            checkCancelled();
            long time = edges.get(i).time;
            do {
                Edge edge = edges.get(i++);
                depth[edge.channel] += edge.delta;
                if (depth[edge.channel] == 0) mask &= ~(1 << edge.channel);
                else mask |= 1 << edge.channel;
            } while (i < edges.size() && edges.get(i).time == time);
            if (n == 0 || mask != masks[n - 1]) { times[n] = time; masks[n++] = mask; }
        }

        long[] coverage = new long[CHANNELS], shared = new long[CHANNELS];
        String[] labels = new String[1 << CHANNELS]; labels[0] = "";
        int seen = 0, cursor = -1;
        for (RecordingStore.Segment word : words) {
            checkCancelled();
            long start = word.startMs, end = word.endMs;
            if (start < 0 || end <= start) { word.speaker = ""; continue; }
            if (cursor >= 0 && times[cursor] > start) {
                cursor = Arrays.binarySearch(times, 0, n, start);
                if (cursor < 0) cursor = -cursor - 2;
            } else while (cursor + 1 < n && times[cursor + 1] <= start) cursor++;
            int first = Math.max(0, cursor);
            Arrays.fill(coverage, 0);
            accumulate(times, masks, n, first, start, end, 0, coverage);
            int best = 0;
            for (int c = 1; c < CHANNELS; c++) if (coverage[c] > coverage[best]) best = c;
            mask = 0;
            if (coverage[best] > 0) {
                mask = 1 << best;
                // Independent speakers straddling a hand-off may have similar total coverage,
                // but a secondary label requires sustained activity *together* with the primary.
                double threshold = .6 * coverage[best];
                for (int c = 0; c < CHANNELS; c++) if (c != best && coverage[c] >= threshold) {
                    Arrays.fill(shared, 0);
                    accumulate(times, masks, n, first, start, end, mask, shared);
                    for (int s = 0; s < CHANNELS; s++) if (shared[s] >= threshold) mask |= 1 << s;
                    break;
                }
            } else if (cursor > 0 && cursor + 1 < n && masks[cursor] == 0
                    && times[cursor + 1] - times[cursor] <= MAX_DROPOUT_MS
                    && masks[cursor - 1] == masks[cursor + 1] && Integer.bitCount(masks[cursor - 1]) == 1) {
                mask = masks[cursor - 1];
            }
            if (labels[mask] == null) labels[mask] = label(mask);
            word.speaker = labels[mask]; seen |= mask;
        }
        return Integer.bitCount(seen);
    }

    private static void accumulate(long[] times, int[] masks, int n, int first, long start, long end,
                                   int required, long[] totals) {
        for (int i = first; i + 1 < n && times[i] < end; i++) {
            if ((masks[i] & required) != required) continue;
            long duration = Math.min(times[i + 1], end) - Math.max(times[i], start);
            for (int bits = masks[i]; bits != 0; bits &= bits - 1) totals[Integer.numberOfTrailingZeros(bits)] += duration;
        }
    }

    private static String label(int mask) {
        if (Integer.bitCount(mask) == 1) return String.valueOf(1 + Integer.numberOfTrailingZeros(mask));
        StringBuilder result = new StringBuilder("Спикеры ");
        for (int bits = mask; bits != 0; bits &= bits - 1) {
            if (bits != mask) result.append(" + ");
            result.append(1 + Integer.numberOfTrailingZeros(bits));
        }
        return result.toString();
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }
}
