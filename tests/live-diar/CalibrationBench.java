package com.voicespace.app;

import java.io.*;
import java.nio.file.Files;

/** Replay a finalized recorder file through the same 32/8 streaming inference path. */
public class CalibrationBench {
    public static void main(String[] args) throws Exception {
        File base = new File(args[0]), wav = new File(base + ".wav");
        try (OutputStream out = new FileOutputStream(wav)) {
            out.write(new byte[44]); Files.copy(new File(base + ".pcm").toPath(), out);
        }
        try (var d = new NemotronDiarizer(new File(args[1]));
             var out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(base + ".logits")));
             var turns = new PrintWriter(base + ".turns")) {
            long begin = System.nanoTime();
            d.follow(wav, () -> true, snapshot -> {
                turns.println("snapshot"); LiveBench.write(turns, snapshot);
            }, 32, 8, (v, offset, frames) -> {
                for (int i=0; i<frames*8; i++) out.writeFloat(v[offset+i]);
            });
            System.out.printf("%s: %.3fs elapsed (excludes load)%n", base, (System.nanoTime()-begin)/1e9);
        }
    }
}
