package com.voicespace.app;

import java.io.*;
import java.util.concurrent.*;

/** Wall-clock startup/polling/stop/drain test of the public API, with an independent writer. */
public class PacedCheck {
    public static void main(String[] args) throws Exception {
        File work = new File(args[0]);
        File wav = File.createTempFile("paced-", ".wav", work);
        try (NemotronDiarizer model = new NemotronDiarizer(new File(args[1]))) {
            long begin = System.nanoTime();
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<?> writer = executor.submit(() -> {
                    try (RandomAccessFile out = new RandomAccessFile(wav,"rw");
                         FileInputStream in = new FileInputStream(new File(work,"901.pcm"))) {
                        out.write(new byte[44]);
                        for (int i=1; i<=100; i++) {
                            long delay = begin + i*128000000L - System.nanoTime();
                            if (delay > 0) TimeUnit.NANOSECONDS.sleep(delay);
                            out.write(in.readNBytes(4096));
                        }
                    }
                    return null;
                });
                long[] first = {-1}; int[] callbacks = {0};
                model.follow(wav, writer::isDone, turns -> {
                    callbacks[0]++;
                    System.out.printf("callback %d at %dms: %d turns%n", callbacks[0], (System.nanoTime()-begin)/1000000, turns.size());
                    if (first[0] < 0 && !turns.isEmpty()) first[0] = (System.nanoTime()-begin)/1000000;
                });
                writer.get();
                if (first[0] < 0 || first[0] >= 12800 || callbacks[0]<2) throw new AssertionError("Not live");
                System.out.printf("first nonempty %dms, %d snapshots, done %dms%n", first[0], callbacks[0],
                        (System.nanoTime()-begin)/1000000);
            } finally { executor.shutdownNow(); }
        } finally { wav.delete(); }
    }
}
