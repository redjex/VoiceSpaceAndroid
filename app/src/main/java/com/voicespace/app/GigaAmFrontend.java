package com.voicespace.app;

/**
 * GigaAM v3 FP32 log-mel frontend, independently implemented from public contracts.
 * Reference: github.com/istupakov/onnx-asr (preprocessors/gigaam.py, fbanks.py,
 * numpy_preprocessor.py), revision a2fd7530c01a78727422e592bc67ab98d96a9697.
 * 16 kHz; periodic Hann 320; hop 160; center=false; power spectrum; 64 HTK
 * triangles over 0..8000 Hz; no normalization/preemphasis; ln(clamp(1e-9,1e9)).
 * The reference's v3 window and filter coefficients are rounded to bfloat16,
 * then used in FP32. This is intentional, even for the FP32 encoder export.
 *
 * Public-reference attribution (also applies to GigaAmRecognizer):
 * MIT License, Copyright (c) 2025 Ilya Stupakov
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
public final class GigaAmFrontend {
    public static final int SAMPLE_RATE = 16000, WINDOW = 320, HOP = 160, MELS = 64;
    private final float[] window = new float[WINDOW];
    private final float[][] filters = new float[MELS][WINDOW / 2 + 1];
    private final int[] firstBin = new int[MELS], endBin = new int[MELS];
    private final double[][] cos = new double[161][5], sin = new double[161][5];
    private final double[] fftReal = new double[64], fftImag = new double[64];

    public GigaAmFrontend() {
        for (int i = 0; i < WINDOW; i++)
            window[i] = bfloat((float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / WINDOW)));
        double[] hz = new double[MELS + 2];
        double maxMel = 2595 * Math.log10(1 + 8000.0 / 700);
        for (int i = 0; i < hz.length; i++) hz[i] = 700 * (Math.pow(10, maxMel * i / (MELS + 1) / 2595) - 1);
        for (int m = 0; m < MELS; m++) {
            firstBin[m] = WINDOW / 2 + 1;
            for (int k = 0; k <= WINDOW / 2; k++) {
                double f = k * (double) SAMPLE_RATE / WINDOW;
                filters[m][k] = bfloat((float) Math.max(0, Math.min(
                        (f - hz[m]) / (hz[m + 1] - hz[m]),
                        (hz[m + 2] - f) / (hz[m + 2] - hz[m + 1]))));
                if (filters[m][k] != 0) { firstBin[m] = Math.min(firstBin[m], k); endBin[m] = k + 1; }
            }
        }
        for (int k = 0; k < 161; k++) for (int r = 0; r < 5; r++) {
            cos[k][r] = Math.cos(-2 * Math.PI * k * r / WINDOW);
            sin[k][r] = Math.sin(-2 * Math.PI * k * r / WINDOW);
        }
        for (int half = 1; half < 64; half *= 2) {
            double wr = Math.cos(-Math.PI / half), wi = Math.sin(-Math.PI / half);
            double ar = 1, ai = 0;
            for (int j = 0; j < half; j++) {
                fftReal[half+j] = ar; fftImag[half+j] = ai;
                double next = ar * wr - ai * wi;
                ai = ar * wi + ai * wr; ar = next;
            }
        }
    }

    private static float bfloat(float value) {
        int bits = Float.floatToRawIntBits(value);
        return Float.intBitsToFloat((bits + 0x7fff + ((bits >>> 16) & 1)) & 0xffff0000);
    }

    /** Returns contiguous [mel, frame] FP32 features. No implicit padding. */
    public float[] extract(float[] audio, int offset, int length) throws InterruptedException {
        if (offset < 0 || length < WINDOW || offset > audio.length - length)
            throw new IllegalArgumentException("Need at least 320 valid 16 kHz samples");
        int frames = 1 + (length - WINDOW) / HOP;
        float[] result = new float[MELS * frames];
        double[][] re = new double[5][64], im = new double[5][64];
        float[] power = new float[161];
        for (int t = 0; t < frames; t++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("GigaAM frontend cancelled");
            for (int r = 0; r < 5; r++) {
                for (int n = 0; n < 64; n++) {
                    // Float multiplication matches the reference's windowed FP32 input.
                    re[r][n] = audio[offset + t * HOP + 5 * n + r] * window[5 * n + r];
                    im[r][n] = 0;
                }
                fft64(re[r], im[r]);
            }
            // Exact 320-point DFT: five interleaved 64-point FFTs, not a padded FFT512.
            for (int k = 0; k <= WINDOW / 2; k++) {
                double real = 0, imaginary = 0;
                for (int r = 0; r < 5; r++) {
                    int q = k & 63;
                    real += re[r][q] * cos[k][r] - im[r][q] * sin[k][r];
                    imaginary += re[r][q] * sin[k][r] + im[r][q] * cos[k][r];
                }
                // Normalized PCM bounds both components by WINDOW; no scaled hypot needed.
                float magnitude = (float) Math.sqrt(real * real + imaginary * imaginary);
                power[k] = magnitude * magnitude;
            }
            for (int m = 0; m < MELS; m++) {
                float energy = 0;
                for (int k = firstBin[m]; k < endBin[m]; k++) energy += power[k] * filters[m][k];
                result[m * frames + t] = (float) Math.log(Math.max(1e-9f, Math.min(1e9f, energy)));
            }
        }
        return result;
    }

    private void fft64(double[] re, double[] im) {
        for (int i = 1, j = 0; i < 64; i++) {
            int bit = 32;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double v = re[i]; re[i] = re[j]; re[j] = v;
                v = im[i]; im[i] = im[j]; im[j] = v;
            }
        }
        for (int size = 2; size <= 64; size <<= 1) {
            for (int start = 0; start < 64; start += size) {
                for (int j = 0; j < size / 2; j++) {
                    double ar = fftReal[size/2+j], ai = fftImag[size/2+j];
                    int a = start + j, b = a + size / 2;
                    double br = re[b] * ar - im[b] * ai, bi = re[b] * ai + im[b] * ar;
                    re[b] = re[a] - br; im[b] = im[a] - bi;
                    re[a] += br; im[a] += bi;
                }
            }
        }
    }
}
