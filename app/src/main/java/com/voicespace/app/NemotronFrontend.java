package com.voicespace.app;

import java.util.Arrays;
import java.util.concurrent.CancellationException;

/** Independent Java implementation of the public NemotronAsrStreamingFeatureExtractor.
 * Reference (Apache-2.0, Copyright 2026 HuggingFace Inc.):
 * https://github.com/huggingface/transformers/blob/main/src/transformers/models/
 * nemotron_asr_streaming/feature_extraction_nemotron_asr_streaming.py
 * No normalization, dither, AGC, or per-chunk preemphasis resets.
 */
final class NemotronFrontend {
    static final int MELS = 128, HOP = 160, FFT = 512, WINDOW = 400;
    private final double[] window = new double[FFT];
    private final double[][] filters = new double[MELS][FFT / 2 + 1];
    private final int[] firstBin = new int[MELS], endBin = new int[MELS];

    NemotronFrontend() {
        // torch.hann_window(400, periodic=False), centered in the FFT window.
        for (int i = 0; i < WINDOW; i++) {
            window[(FFT - WINDOW) / 2 + i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (WINDOW - 1)));
        }
        double[] edges = new double[MELS + 2];
        double maxMel = hzToMel(8000);
        for (int i = 0; i < edges.length; i++) edges[i] = melToHz(i * maxMel / (MELS + 1));
        for (int m = 0; m < MELS; m++) {
            firstBin[m] = FFT / 2 + 1;
            double scale = 2 / (edges[m + 2] - edges[m]);
            for (int k = 0; k <= FFT / 2; k++) {
                double hz = k * 16000.0 / FFT;
                filters[m][k] = (float) (Math.max(0, Math.min(
                        (hz - edges[m]) / (edges[m + 1] - edges[m]),
                        (edges[m + 2] - hz) / (edges[m + 2] - edges[m + 1]))) * scale);
                if (filters[m][k] != 0) { firstBin[m] = Math.min(firstBin[m], k); endBin[m] = k + 1; }
            }
        }
    }

    private static double hzToMel(double hz) {
        return hz < 1000 ? hz / (200.0 / 3) : 15 + Math.log(hz / 1000) / (Math.log(6.4) / 27);
    }

    private static double melToHz(double mel) {
        return mel < 15 ? mel * (200.0 / 3) : 1000 * Math.exp((mel - 15) * (Math.log(6.4) / 27));
    }

    /** Extracts an absolute range of frames without copying the recording. Last masked frame is zero. */
    float[] extract(float[] audio, int firstFrame, int frames) {
        float[] result = new float[frames * MELS];
        double[] re = new double[FFT], im = new double[FFT], power = new double[FFT / 2 + 1];
        int validFrames = audio.length / HOP;
        for (int f = 0; f < frames; f++) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException("Diarization interrupted");
            int absoluteFrame = firstFrame + f;
            if (absoluteFrame >= validFrames) continue;
            Arrays.fill(re, 0); Arrays.fill(im, 0);
            long start = (long) absoluteFrame * HOP - FFT / 2;
            for (int j = (FFT - WINDOW) / 2; j < (FFT + WINDOW) / 2; j++) {
                long index = start + j;
                // Preemphasis happens before constant padding, including at recording boundaries.
                if (index >= 0 && index < audio.length) {
                    int i = (int) index;
                    float sample = i == 0 ? audio[0] : audio[i] - 0.97f * audio[i - 1];
                    if (!Float.isFinite(sample)) throw new IllegalArgumentException("Non-finite audio sample");
                    re[j] = sample * window[j];
                }
            }
            fft(re, im);
            for (int k = 0; k < power.length; k++) power[k] = re[k] * re[k] + im[k] * im[k];
            for (int m = 0; m < MELS; m++) {
                double sum = 0;
                for (int k = firstBin[m]; k < endBin[m]; k++) sum += filters[m][k] * power[k];
                result[f * MELS + m] = (float) Math.log(sum + 0x1.0p-24);
            }
        }
        return result;
    }

    private static void fft(double[] re, double[] im) {
        for (int i = 1, j = 0; i < FFT; i++) {
            int bit = FFT >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; }
        }
        for (int n = 2; n <= FFT; n <<= 1) {
            double angle = -2 * Math.PI / n, cr = Math.cos(angle), ci = Math.sin(angle);
            for (int i = 0; i < FFT; i += n) {
                double wr = 1, wi = 0;
                for (int j = 0; j < n / 2; j++) {
                    int a = i + j, b = a + n / 2;
                    double tr = wr * re[b] - wi * im[b], ti = wr * im[b] + wi * re[b];
                    re[b] = re[a] - tr; im[b] = im[a] - ti;
                    re[a] += tr; im[a] += ti;
                    double next = wr * cr - wi * ci;
                    wi = wr * ci + wi * cr; wr = next;
                }
            }
        }
    }
}
