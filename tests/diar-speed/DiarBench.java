package com.voicespace.app;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.List;
import java.util.Locale;

/** Desktop timing of the offline speaker pass. Args: modelDir label out.tsv turnsDir warm.pcm pcm...
 * Appends: label, file, audio s, session load s, diarize s, features s, model s, cache s. */
public class DiarBench {
    public static void main(String[] args) throws Exception {
        File models = new File(args[0]);
        for (int a = 4; a < args.length; a++) {
            File pcm = new File(args[a]);
            java.util.Arrays.fill(Prof.t, 0);
            long t0 = System.nanoTime(), t1, t2;
            List<NemotronDiarizer.Turn> turns;
            try (NemotronDiarizer d = new NemotronDiarizer(models)) {
                t1 = System.nanoTime();
                turns = d.diarize(pcm, null);
                t2 = System.nanoTime();
            }
            if (a == 4) continue; // JVM, native library and page-cache warm-up
            try (PrintWriter out = new PrintWriter(new File(args[3], args[1] + "." + pcm.getName() + ".turns"), "UTF-8")) {
                for (NemotronDiarizer.Turn t : turns) out.println(t.speaker + "\t" + t.startMs + "\t" + t.endMs);
            }
            try (PrintWriter log = new PrintWriter(new FileWriter(args[2], true))) {
                log.printf(Locale.ROOT, "%s\t%s\t%.2f\t%.4f\t%.4f\t%.4f\t%.4f\t%.4f%n", args[1], pcm.getName(),
                        pcm.length() / 32000.0, (t1 - t0) / 1e9, (t2 - t1) / 1e9, Prof.t[0] / 1e9, Prof.t[1] / 1e9, Prof.t[2] / 1e9);
            }
        }
    }
}
