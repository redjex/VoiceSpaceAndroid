package com.voicespace.app;

import java.util.Arrays;
import java.io.IOException;
import java.io.RandomAccessFile;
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
    private final double[] cos = new double[FFT], sin = new double[FFT];
    private final int[] reverse = new int[FFT];

    NemotronFrontend() {
        // Store each stage's original recurrence once (preserves butterfly rounding).
        for (int half = 1; half < FFT; half <<= 1) {
            double angle = -Math.PI / half, cr = Math.cos(angle), ci = Math.sin(angle);
            double wr = 1, wi = 0;
            for (int j = half; j < 2 * half; j++) {
                cos[j] = wr; sin[j] = wi;
                double next = wr * cr - wi * ci;
                wi = wr * ci + wi * cr; wr = next;
            }
        }
        for (int i = 0; i < FFT; i++) reverse[i] = Integer.reverse(i) >>> (32 - Integer.numberOfTrailingZeros(FFT));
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
        return extract(audio, 0, audio.length, firstFrame, frames);
    }

    /** Read only the requested STFT windows, including the preceding preemphasis sample. */
    float[] extract(RandomAccessFile pcm, long samples, long firstFrame, int frames) throws IOException {
        return extract(pcm, 0, samples, firstFrame, frames);
    }

    float[] extract(RandomAccessFile pcm, int dataOffset, long samples, long firstFrame, int frames) throws IOException {
        long first = Math.max(0, firstFrame * HOP - WINDOW / 2 - 1);
        long end = Math.min(samples, (firstFrame + frames - 1) * HOP + WINDOW / 2);
        float[] audio = new float[Math.toIntExact(end - first)];
        pcm.seek(dataOffset + first * 2);
        byte[] buf = new byte[8192];
        for (int offset = 0; offset < audio.length;) {
            int n = Math.min(buf.length / 2, audio.length - offset);
            pcm.readFully(buf, 0, n * 2);
            for (int i = 0; i < n; i++)
                audio[offset++] = (short) ((buf[i * 2] & 255) | buf[i * 2 + 1] << 8) / 32768f;
        }
        return extract(audio, first, samples, firstFrame, frames);
    }

    private float[] extract(float[] audio, long firstSample, long samples, long firstFrame, int frames) {
        float[] result = new float[frames * MELS];
        double[] re = new double[FFT], im = new double[FFT], power = new double[FFT / 2 + 1];
        long validFrames = samples / HOP;
        for (int f = 0; f < frames; f++) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException("Diarization interrupted");
            long absoluteFrame = firstFrame + f;
            if (absoluteFrame >= validFrames) continue;
            Arrays.fill(re, 0); Arrays.fill(im, 0);
            long start = absoluteFrame * HOP - FFT / 2;
            for (int j = (FFT - WINDOW) / 2; j < (FFT + WINDOW) / 2; j++) {
                long index = start + j;
                // Preemphasis happens before constant padding, including at recording boundaries.
                if (index >= 0 && index < samples) {
                    int i = (int) (index - firstSample);
                    float sample = index == 0 ? audio[0] : audio[i] - 0.97f * audio[i - 1];
                    if (!Float.isFinite(sample)) throw new IllegalArgumentException("Non-finite audio sample");
                    re[reverse[j]] = sample * window[j];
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

    private void fft(double[] re, double[] im) {
        for (int n = 2; n <= FFT; n <<= 1) {
            for (int i = 0; i < FFT; i += n) {
                for (int j = 0; j < n / 2; j++) {
                    double wr = cos[n / 2 + j], wi = sin[n / 2 + j];
                    int a = i + j, b = a + n / 2;
                    double tr = wr * re[b] - wi * im[b], ti = wr * im[b] + wi * re[b];
                    re[b] = re[a] - tr; im[b] = im[a] - ti;
                    re[a] += tr; im[a] += ti;
                }
            }
        }
    }
}
