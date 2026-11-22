package com.voicespace.app;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;

/** Private scratch audio, shared by the ASR and speaker passes and deleted on close. */
final class PcmChunks implements AutoCloseable {
    final File file;
    PcmChunks(File cache) throws IOException { file = File.createTempFile("transcription-", ".pcm", cache); }
    @Override public void close() throws IOException {
        if (!file.delete() && file.exists()) throw new IOException("Could not delete temporary audio");
    }

    interface Consumer { void accept(float[] samples, long offset, long total) throws Exception; }

    static void forEach(File file, Consumer consume) throws Exception {
        forEach(file, false, consume);
    }

    /** Progress of a decoder that is still appending to the scratch file. */
    static final class Feed {
        private long written, expected;
        private boolean done;
        private Throwable failure;
        synchronized void expect(long samples) { expected = samples; }
        synchronized void written(long samples) { written = samples; notifyAll(); }
        synchronized void finish(Throwable error) { failure = error; done = true; notifyAll(); }
        /** Blocks until that many samples are on disk or decoding ended; rethrows the decoder's failure. */
        synchronized long await(long samples) throws Exception {
            while (written < samples && !done) wait();
            if (failure instanceof Error) throw (Error) failure;
            if (failure != null) throw (Exception) failure;
            return written;
        }
        /** Exact once decoding ended, the container's estimate before that, zero if unknown. */
        synchronized long total() { return done ? written : expected > 0 ? Math.max(expected, written) : 0; }
    }

    static void forEach(File file, boolean pauseAware, Consumer consume) throws Exception {
        Feed feed = new Feed();
        long bytes = file.length();
        if ((bytes & 1) != 0 || bytes == 0) throw new IOException("Incomplete PCM audio");
        feed.written(bytes / 2); feed.finish(null);
        forEach(file, pauseAware, feed, consume);
    }

    /** Same chunks as on the finished file: a window is cut only once it is complete or decoding ended. */
    static void forEach(File file, boolean pauseAware, Feed feed, Consumer consume) throws Exception {
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            // One extra second lets offlineEnd protect the final tail just as on a whole array.
            int span = AsrBoundary.OFFLINE_MAX + AsrBoundary.RATE;
            byte[] buffer = new byte[span * 2];
            for (long start = 0;;) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                int n = (int) Math.min(span, feed.await(start + span) - start);
                if (n <= 0) {
                    if (start == 0) throw new IOException("Incomplete PCM audio");
                    return;
                }
                input.seek(start * 2);
                input.readFully(buffer, 0, n * 2);
                float[] window = new float[n];
                for (int i = 0; i < n; i++) window[i] = ((buffer[2*i] & 255) | buffer[2*i+1] << 8) / 32768f;
                int end = pauseAware ? AsrBoundary.pauseEnd(window, 0) : AsrBoundary.offlineEnd(window, 0);
                consume.accept(end == n ? window : Arrays.copyOf(window, end), start, feed.total());
                start += end;
            }
        }
    }
}
