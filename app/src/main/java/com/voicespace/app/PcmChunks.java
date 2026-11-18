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

    static void forEach(File file, boolean pauseAware, Consumer consume) throws Exception {
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            long bytes = input.length();
            if ((bytes & 1) != 0 || bytes == 0) throw new IOException("Incomplete PCM audio");
            long total = bytes / 2;
            // One extra second lets offlineEnd protect the final tail just as on a whole array.
            byte[] buffer = new byte[(AsrBoundary.OFFLINE_MAX + AsrBoundary.RATE) * 2];
            for (long start = 0; start < total;) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                int n = (int) Math.min(buffer.length / 2, total - start);
                input.seek(start * 2);
                input.readFully(buffer, 0, n * 2);
                float[] window = new float[n];
                for (int i = 0; i < n; i++) window[i] = ((buffer[2*i] & 255) | buffer[2*i+1] << 8) / 32768f;
                int end = pauseAware ? AsrBoundary.pauseEnd(window, 0) : AsrBoundary.offlineEnd(window, 0);
                consume.accept(end == n ? window : Arrays.copyOf(window, end), start, total);
                start += end;
            }
        }
    }
}
