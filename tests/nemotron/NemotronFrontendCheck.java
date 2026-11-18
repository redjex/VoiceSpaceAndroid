package com.voicespace.app;

import java.util.Arrays;
import java.util.Random;

/** Run standalone with JDK 17. Audio covers both boundaries and an interior chunk. */
public final class NemotronFrontendCheck {
    public static void main(String[] args) {
        NemotronFrontend frontend = new NemotronFrontend();
        Random r = new Random(347);
        float[] audio = new float[3040 * 160 + 71];
        for (int i = 0; i < audio.length; i++) audio[i] = (r.nextFloat() - .5f) * .3f;
        float[] full = frontend.extract(audio, 0, 3041);
        float[] tail = frontend.extract(audio, 2720, 321);
        if (!Arrays.equals(full, 2720 * 128, full.length, tail, 0, tail.length))
            throw new AssertionError("Chunk boundary");
        for (int i = full.length - 128; i < full.length; i++)
            if (full[i] != 0) throw new AssertionError("Terminal frame");
        System.out.println("Features hash: " + Arrays.hashCode(full));
        if (Arrays.hashCode(full) != -1585295836) throw new AssertionError("Changed baseline features on JDK 17");
        long[] ns = new long[15];
        for (int i = -5; i < ns.length; i++) {
            long t = System.nanoTime();
            float[] out = frontend.extract(audio, 0, 3040);
            if (i >= 0) ns[i] = System.nanoTime() - t;
            if (out[1047] != full[1047]) throw new AssertionError();
        }
        Arrays.sort(ns);
        System.out.printf("3040-frame extraction median %.2f ms (15 runs)\n", ns[7] / 1e6);
    }
}
