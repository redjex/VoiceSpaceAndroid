package com.voicespace.app;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Exercise the actual follower against a growing, placeholder-header file. Accelerate idle time only. */
public class LiveBench {
    public static void main(String[] args) throws Exception {
        File work = new File(args[0]), pcm = new File(work, "901.pcm");
        try (NemotronDiarizer model = new NemotronDiarizer(new File(args[1]))) {
            long begin = System.nanoTime();
            List<NemotronDiarizer.Turn> offline = model.diarize(pcm, null);
            long elapsed = (System.nanoTime() - begin) / 1000000;
            try (PrintWriter out = new PrintWriter(new File(work, "offline.txt"))) {
                out.println("compute " + elapsed);
                write(out, offline);
            }
            for (int[] config : new int[][]{{32,8},{24,16}}) {
                int chunk = config[0], right = config[1];
                File wav = new File(work, "growing.wav");
                try (RandomAccessFile sink = new RandomAccessFile(wav, "rw"); FileInputStream src = new FileInputStream(pcm);
                     PrintWriter out = new PrintWriter(new File(work, chunk + ".txt"))) {
                    sink.setLength(0); sink.write(new byte[44]);
                    byte[] buf = new byte[4096];
                    int[] calls = {0}; long[] ready = {0}, written = {0};
                    List<NemotronDiarizer.Turn> previous = new ArrayList<>();
                    model.follow(wav, () -> {
                        // Deliver 128ms recorder writes up to the next inference deadline.
                        long needed = ((long)(calls[0]+1)*chunk + right)*2560+80;
                        try {
                            while (written[0] < needed) {
                                int n = src.read(buf); if (n < 0) break;
                                sink.write(buf, 0, n); written[0] += n;
                            }
                        } catch (IOException e) { throw new UncheckedIOException(e); }
                        ready[0] = System.nanoTime();
                        return written[0] == pcm.length();
                    }, turns -> {
                        long compute = (System.nanoTime() - ready[0])/1000000;
                        out.printf("snapshot %d %d %d%n", ++calls[0], written[0]/32, compute);
                        // No turn may disappear, shorten, or switch IDs once reported.
                        for (var old : previous) if (turns.stream().noneMatch(t -> t.startMs == old.startMs &&
                                t.speaker == old.speaker && t.endMs >= old.endMs)) throw new AssertionError("retracted");
                        previous.clear();
                        for (var t : turns) previous.add(new NemotronDiarizer.Turn(t.startMs, t.endMs, t.speaker));
                        if (!turns.isEmpty()) turns.get(0).speaker = -1; // snapshots must be detached
                    }, chunk, right);
                    write(out, previous);
                }
            }
        }
    }
    static void write(PrintWriter out, List<NemotronDiarizer.Turn> turns) {
        for (var t : turns) out.printf("turn %d %d %d%n", t.startMs, t.endMs, t.speaker);
    }
}
