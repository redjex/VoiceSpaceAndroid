package com.voicespace.app;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Locale;

/** SHA-256 of every log-mel bit the offline windows read, plus frontend-only time. Args: reps pcm... */
public class FeatureHash {
    public static void main(String[] args) throws Exception {
        int reps = Integer.parseInt(args[0]);
        NemotronFrontend frontend = new NemotronFrontend();
        for (int a = 1; a < args.length; a++) {
            File pcm = new File(args[a]);
            long samples = pcm.length() / 2, valid = samples / 160, total = valid + 1, embeds = (total + 7) / 8;
            StringBuilder times = new StringBuilder();
            String hash = "";
            for (int rep = -2; rep < reps; rep++) {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                long spent = 0;
                try (RandomAccessFile in = new RandomAccessFile(pcm, "r")) {
                    for (long start = 0; start * 8 < valid; start += 340) {
                        int n = (int) Math.min(380, embeds - start);
                        long t = System.nanoTime();
                        float[] f = frontend.extract(in, samples, start * 8, (int) Math.min(n * 8L, total - start * 8));
                        spent += System.nanoTime() - t;
                        if (rep == -2) {
                            ByteBuffer raw = ByteBuffer.allocate(f.length * 4);
                            for (float v : f) raw.putInt(Float.floatToRawIntBits(v));
                            digest.update(raw.array());
                        }
                    }
                }
                if (rep == -2) { StringBuilder hex = new StringBuilder(); for (byte b : digest.digest()) hex.append(String.format("%02x", b)); hash = hex.toString(); }
                if (rep >= 0) times.append(String.format(Locale.ROOT, "\t%.4f", spent / 1e9));
            }
            System.out.println(pcm.getName() + "\t" + hash + times);
        }
    }
}
