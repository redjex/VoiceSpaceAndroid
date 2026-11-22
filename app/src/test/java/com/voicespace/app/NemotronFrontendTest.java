package com.voicespace.app;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.util.Random;

public class NemotronFrontendTest {
    private static final int FFT = 512, WINDOW = 400, HOP = 160, MELS = 128;

    // The straightforward transform the production frontend must reproduce bit for bit.
    private static float[] reference(float[] audio, int firstFrame, int frames) {
        double[] window = new double[FFT];
        for (int i = 0; i < WINDOW; i++) window[56 + i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (WINDOW - 1)));
        double[] edges = new double[MELS + 2];
        double maxMel = 15 + Math.log(8) / (Math.log(6.4) / 27);
        for (int i = 0; i < edges.length; i++) {
            double mel = i * maxMel / (MELS + 1);
            edges[i] = mel < 15 ? mel * (200.0 / 3) : 1000 * Math.exp((mel - 15) * (Math.log(6.4) / 27));
        }
        float[] result = new float[frames * MELS];
        for (int f = 0; f < frames; f++) {
            int frame = firstFrame + f;
            if (frame >= audio.length / HOP) continue;
            double[] re = new double[FFT], im = new double[FFT];
            for (int j = 56; j < 456; j++) {
                int index = frame * HOP - FFT / 2 + j;
                if (index < 0 || index >= audio.length) continue;
                float sample = index == 0 ? audio[0] : audio[index] - 0.97f * audio[index - 1];
                re[Integer.reverse(j) >>> 23] = sample * window[j];
            }
            for (int half = 1; half < FFT; half <<= 1) {
                double angle = -Math.PI / half, cr = Math.cos(angle), ci = Math.sin(angle);
                for (int i = 0; i < FFT; i += 2 * half) {
                    double wr = 1, wi = 0;
                    for (int j = 0; j < half; j++) {
                        int a = i + j, b = a + half;
                        double tr = wr * re[b] - wi * im[b], ti = wr * im[b] + wi * re[b];
                        re[b] = re[a] - tr; im[b] = im[a] - ti;
                        re[a] += tr; im[a] += ti;
                        double next = wr * cr - wi * ci;
                        wi = wr * ci + wi * cr; wr = next;
                    }
                }
            }
            for (int m = 0; m < MELS; m++) {
                double sum = 0, scale = 2 / (edges[m + 2] - edges[m]);
                for (int k = 0; k <= FFT / 2; k++) {
                    double hz = k * 16000.0 / FFT;
                    double weight = (float) (Math.max(0, Math.min((hz - edges[m]) / (edges[m + 1] - edges[m]),
                            (edges[m + 2] - hz) / (edges[m + 2] - edges[m + 1]))) * scale);
                    if (weight != 0) sum += weight * (re[k] * re[k] + im[k] * im[k]);
                }
                result[f * MELS + m] = (float) Math.log(sum + 0x1.0p-24);
            }
        }
        return result;
    }

    private static void assertSameBits(float[] expected, float[] actual) {
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++)
            if (Float.floatToRawIntBits(expected[i]) != Float.floatToRawIntBits(actual[i]))
                fail("feature " + i + ": " + expected[i] + " != " + actual[i]);
    }

    @Test public void arrayAndFileWindowsMatchTheReferenceTransformExactly() throws Exception {
        Random random = new Random(7);
        short[] pcm = new short[HOP * 150 + 77];
        for (int i = 0; i < pcm.length; i++)
            pcm[i] = i > 4000 && i < 9000 ? 0 : (short) (9000 * Math.sin(i * .05) + random.nextGaussian() * 3000);
        pcm[0] = Short.MIN_VALUE; pcm[pcm.length - 1] = Short.MAX_VALUE;
        float[] audio = new float[pcm.length];
        byte[] bytes = new byte[44 + pcm.length * 2];
        for (int i = 0; i < pcm.length; i++) {
            audio[i] = pcm[i] / 32768f;
            bytes[44 + 2 * i] = (byte) pcm[i]; bytes[45 + 2 * i] = (byte) (pcm[i] >> 8);
        }
        File file = File.createTempFile("frontend-", ".wav");
        try {
            try (FileOutputStream out = new FileOutputStream(file)) { out.write(bytes); }
            NemotronFrontend frontend = new NemotronFrontend();
            try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
                // Recording start, a silent stretch, the padded tail and the one masked frame after it.
                for (int[] range : new int[][]{{0, 151}, {0, 1}, {1, 40}, {24, 37}, {140, 11}, {150, 1}}) {
                    float[] expected = reference(audio, range[0], range[1]);
                    assertSameBits(expected, frontend.extract(audio, range[0], range[1]));
                    assertSameBits(expected, frontend.extract(input, 44, pcm.length, range[0], range[1]));
                }
            }
        } finally { file.delete(); }
    }

    @Test public void silenceAndSubFrameAudioStayFiniteAndRejectNaN() {
        NemotronFrontend frontend = new NemotronFrontend();
        assertSameBits(reference(new float[HOP * 5], 0, 6), frontend.extract(new float[HOP * 5], 0, 6));
        assertSameBits(new float[MELS], frontend.extract(new float[HOP - 1], 0, 1));
        float[] broken = new float[HOP * 4]; broken[300] = Float.NaN;
        try { frontend.extract(broken, 0, 4); fail(); } catch (IllegalArgumentException expected) { }
    }
}
