package com.voicespace.app;

import java.io.File;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.StringJoiner;

/**
 * Recognizer-only timer for ART (app_process) and the desktop JVM.
 * Args: modelDir outTsv selector maxSeconds wav...
 * One row per WAV: name, loadSec, recognizeSec, audioSec, stages, text. A fresh recognizer is
 * created per WAV so that session setup is timed every time. Stage counters (static PROF/PROF_NAMES)
 * exist only in the instrumented copy that bench.py makes with --profile; production has none.
 */
public final class SpeedBench {
    public static void main(String[] args) throws Exception {
        File models = new File(args[0]);
        int selector = Integer.parseInt(args[2]);
        double max = Double.parseDouble(args[3]);
        StringBuilder out = new StringBuilder();
        for (int i = 4; i < args.length; i++) {
            float[] pcm = wav(new File(args[i]), max);
            long[] prof = null; String[] names = null;
            try {
                Field f = GigaAmRecognizer.class.getDeclaredField("PROF"), n = GigaAmRecognizer.class.getDeclaredField("PROF_NAMES");
                f.setAccessible(true); n.setAccessible(true);
                prof = (long[]) f.get(null); names = (String[]) n.get(null);
                java.util.Arrays.fill(prof, 0);
            } catch (NoSuchFieldException plain) { }
            long t0 = System.nanoTime();
            StringJoiner words = new StringJoiner(" ");
            long t1;
            try (GigaAmRecognizer asr = new GigaAmRecognizer(models, selector)) {
                t1 = System.nanoTime();
                for (RecordingStore.Segment w : asr.recognize(pcm, null)) words.add(w.startMs + ":" + w.endMs + ":" + w.text);
            }
            long t2 = System.nanoTime();
            StringJoiner stages = new StringJoiner(",");
            if (prof != null) for (int k = 0; k < names.length; k++) stages.add(names[k] + "=" + prof[k]);
            String row = new File(args[i]).getName() + "\t" + (t1 - t0) * 1e-9 + "\t" + (t2 - t1) * 1e-9 + "\t" + pcm.length / 16000.0 + "\t" + stages + "\t" + words + "\n";
            System.out.print(row.substring(0, Math.min(row.length(), 160)).trim() + "\n");
            out.append(row);
        }
        Files.write(new File(args[1]).toPath(), out.toString().getBytes(StandardCharsets.UTF_8));
        System.exit(0);
    }

    private static float[] wav(File file, double maxSeconds) throws Exception {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            byte[] head = new byte[12]; in.readFully(head);
            int rate = 0, channels = 0, bits = 0;
            while (true) {
                byte[] tag = new byte[8]; in.readFully(tag);
                int size = ByteBuffer.wrap(tag, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                String id = new String(tag, 0, 4, StandardCharsets.US_ASCII);
                if (id.equals("fmt ")) {
                    byte[] fmt = new byte[size]; in.readFully(fmt);
                    ByteBuffer b = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN);
                    channels = b.getShort(2); rate = b.getInt(4); bits = b.getShort(14);
                } else if (id.equals("data")) {
                    if (rate != 16000 || channels != 1 || bits != 16) throw new IllegalArgumentException("Expected mono 16 kHz PCM16: " + file);
                    long bytes = Math.min(size & 0xffffffffL, in.length() - in.getFilePointer());
                    if (maxSeconds > 0) bytes = Math.min(bytes, (long) (maxSeconds * 16000) * 2);
                    byte[] data = new byte[(int) bytes]; in.readFully(data);
                    float[] pcm = new float[data.length / 2];
                    for (int i = 0; i < pcm.length; i++) pcm[i] = (short) ((data[2 * i] & 255) | (data[2 * i + 1] << 8)) / 32768f;
                    return pcm;
                } else in.skipBytes(size + (size & 1));
            }
        }
    }
}
