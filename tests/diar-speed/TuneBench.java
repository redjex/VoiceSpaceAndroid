package com.voicespace.app;

import java.io.File;
import java.io.PrintWriter;
import java.util.List;
import java.util.Locale;

/** Alternates ORT session settings inside one JVM. Uses the property-reading copy made by run.py tune.
 * Args: modelDir out.tsv rounds pcm configA configB ... (config: "t=4,arena=true", "-" for defaults). */
public class TuneBench {
    public static void main(String[] args) throws Exception {
        File models = new File(args[0]), pcm = new File(args[3]);
        int rounds = Integer.parseInt(args[2]), n = args.length - 4;
        String[] reference = null;
        try (PrintWriter log = new PrintWriter(args[1], "UTF-8")) {
            for (int round = -1; round < rounds; round++) for (int k = 0; k < n; k++) {
                // A,B,..,B,A ordering on alternate rounds cancels linear drift in machine load.
                String config = args[4 + ((round & 1) == 0 ? k : n - 1 - k)];
                for (String key : new String[]{"t", "arena", "pattern", "spin"}) System.clearProperty(key);
                if (!config.equals("-")) for (String pair : config.split(",")) System.setProperty(pair.split("=")[0], pair.split("=")[1]);
                long t0 = System.nanoTime(), t1, t2;
                List<NemotronDiarizer.Turn> turns;
                try (NemotronDiarizer d = new NemotronDiarizer(models)) {
                    t1 = System.nanoTime();
                    turns = d.diarize(pcm, null);
                    t2 = System.nanoTime();
                }
                String[] flat = new String[turns.size()];
                for (int i = 0; i < flat.length; i++) flat[i] = turns.get(i).speaker + ":" + turns.get(i).startMs + "-" + turns.get(i).endMs;
                if (reference == null) reference = flat;
                boolean same = java.util.Arrays.equals(reference, flat);
                if (round >= 0) log.printf(Locale.ROOT, "%s\t%s\t%.3f\t%.3f\t%s%n", pcm.getName(), config, (t1 - t0) / 1e9, (t2 - t1) / 1e9, same);
                log.flush();
            }
        }
    }
}
