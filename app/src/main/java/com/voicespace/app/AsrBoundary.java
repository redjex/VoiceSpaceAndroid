package com.voicespace.app;

/** 16 kHz PCM endpoint selection. A low-energy interval is a cut hint, never a deletion. */
final class AsrBoundary {
    static final int RATE = 16000, LIVE_MIN = 4 * RATE, LIVE_MAX = 6 * RATE, OFFLINE_MAX = 20 * RATE;

    static int offlineEnd(float[] audio, int start) throws InterruptedException {
        if (audio.length - start <= OFFLINE_MAX) return audio.length;
        // A reset just before EOF gives the decoder almost no context to recognize the tail.
        int limit = Math.min(start + OFFLINE_MAX, audio.length - RATE);
        return select(audio, limit - 3 * RATE, limit, true);
    }

    /** Frozen import experiment: first sustained relative power dip after 6 s. */
    static int pauseEnd(float[] pcm, int start) throws InterruptedException {
        if (pcm.length - start <= OFFLINE_MAX) return pcm.length;
        final int block = 160, frames = OFFLINE_MAX / block;
        double[] power = new double[frames];
        for (int f = 0; f < frames; f++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            int p = start + f * block;
            for (int i = p; i < p + block; i++) power[f] += pcm[i] * (double) pcm[i];
        }
        double[] sorted = power.clone();
        java.util.Arrays.sort(sorted);
        double threshold = sorted[frames * 8 / 10] * .025; // ~16 dB below active level
        int limit = Math.min(frames, (pcm.length - start - RATE) / block);
        for (int f = 6 * RATE / block; f < limit;) {
            if (power[f] >= threshold) { f++; continue; }
            int begin = f++;
            while (f < limit && power[f] < threshold) f++;
            if (f - begin >= 18) return start + (begin + (f - begin) / 2) * block;
        }
        return offlineEnd(pcm, start);
    }

    /** Returns zero to request more context while recording, up to the bounded latency cap. */
    static int liveEnd(float[] pcm, long available, boolean finished) throws InterruptedException {
        if (finished && available <= LIVE_MAX) return pcm.length;
        int limit = pcm.length;
        if (finished) limit = (int) Math.min(limit, available - RATE);
        return select(pcm, limit - RATE, limit, limit == LIVE_MAX || finished);
    }

    private static int select(float[] pcm, int from, int limit, boolean forced) throws InterruptedException {
        final int block = 160, blocks = 10;
        from -= from % block;
        double[] history = new double[blocks];
        double sum = 0, total = 0, lowest = Double.POSITIVE_INFINITY;
        int best = limit, count = 0;
        for (int p = from; p + block <= limit; p += block) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            double energy = 0;
            for (int i = p; i < p + block; i++) energy += (double) pcm[i] * pcm[i];
            int slot = count++ % blocks;
            sum += energy - history[slot]; history[slot] = energy; total += energy;
            if (count >= blocks && sum <= lowest) { lowest = sum; best = p + block - block * blocks / 2; }
        }
        // At least a 10 dB power dip relative to the search region (or digital silence).
        // Uniform low-level speech alone is not evidence of a pause.
        return forced || lowest <= 1e-10 * block * blocks || lowest <= total / count * blocks * .1 ? best : 0;
    }
}
