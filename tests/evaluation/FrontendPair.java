package com.voicespace.app;

import java.nio.file.Path;
import java.util.Arrays;
import javax.sound.sampled.AudioSystem;

/** Alternate execution order after warmup on identical PCM. No ORT or file I/O timed. */
final class FrontendPair {
    public static void main(String[] args) throws Exception {
        var before = new PriorFrontend(); var after = new GigaAmFrontend();
        float[] pcm = new float[20 * 16000];
        try (var wav = AudioSystem.getAudioInputStream(Path.of(args[0]).toFile())) {
            byte[] b = wav.readNBytes(2 * pcm.length);
            for (int i=0;i<pcm.length;i++) pcm[i]=(short)((b[2*i]&255)|(b[2*i+1]<<8))/32768f;
        }
        long[][] times = new long[2][16];
        for (int round=-8;round<16;round++) {
            float[][] features = new float[2][];
            for (int j=0;j<2;j++) {
                int v=(round+j)&1; long t=System.nanoTime();
                features[v]=v==0 ? before.extract(pcm,0,pcm.length) : after.extract(pcm,0,pcm.length);
                if (round>=0) times[v][round]=System.nanoTime()-t;
            }
            if (!Arrays.equals(features[0],features[1])) throw new AssertionError("log-mel mismatch");
        }
        for (long[] runs:times) { Arrays.sort(runs); System.out.printf("median %.3f ms%n", (runs[7]+runs[8])/2e6); }
    }
}
