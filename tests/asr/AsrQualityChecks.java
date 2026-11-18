package com.voicespace.app;

import android.media.AudioFormat;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Host JVM regression suite; compile with AudioDecoder, AsrBoundary, GigaAmFrontend and android.jar. */
public final class AsrQualityChecks {
    static void check(boolean value, String label) { if (!value) throw new AssertionError(label); }

    public static void main(String[] args) throws Exception {
        float[] continuous = new float[64000]; Arrays.fill(continuous, .001f);
        check(AsrBoundary.liveEnd(continuous, 64000, false) == 0, "do not cut continuous quiet speech at 4 s");
        Arrays.fill(continuous, 54400, 57600, .00001f);
        int cut = AsrBoundary.liveEnd(continuous, 64000, false);
        check(cut >= 55200 && cut <= 56800, "early cut centered inside the pause");
        continuous = new float[96000]; Arrays.fill(continuous, .1f);
        cut = AsrBoundary.liveEnd(continuous, 96000, false);
        check(cut > 0 && cut <= 96000, "bounded latency without pause");
        check(AsrBoundary.liveEnd(continuous, 96000, true) == 96000, "flush all final audio");
        check(AsrBoundary.liveEnd(continuous, 96001, true) <= 80001, "live tail context");
        float[] recording = new float[320001];
        cut = AsrBoundary.offlineEnd(recording, 0);
        check(cut > 0 && cut % 160 == 0 && recording.length - cut >= 16000, "offline final second stays together");
        check(AsrBoundary.offlineEnd(recording, cut) == recording.length, "offline finish");

        // NumPy rfft, bfloat-rounded periodic Hann and HTK filterbank per pinned onnx-asr v3.
        float[] input = new float[497]; input[17 + 160] = .5f; input[17 + 260] = -.25f;
        float[] mel = new GigaAmFrontend().extract(input, 17, 480);
        int[] bins = {1,8,19,37,63};
        double[] reference = {-1.5054724,-3.7625167,-1.8197652,-3.7279453,-1.3494651,-3.3688462,
                -.4647668,-2.6259005,.5041112,-1.6459284};
        check(mel.length == 128, "mel shape");
        for (int i = 0; i < reference.length; i++) check(Math.abs(mel[2*bins[i/2]+i%2] - reference[i]) < 1e-5, "mel parity");

        double rejected = rms(tone(192000, 10000)), passed = rms(tone(192000, 4000));
        check(passed > .34 && passed < .36 && rejected < .001, "192 kHz anti-alias/passband");
        check(tone(44100, 1000).length == 16000, "fractional resample exactly one second");
        longAudio();
        System.out.printf("ASR quality checks passed; 192 kHz -> 16 kHz RMS: 4 kHz %.6f, 10 kHz %.6f%n", passed, rejected);
    }

    static void longAudio() throws Exception {
        File saved;
        try (PcmChunks scratch = new PcmChunks(new File(System.getProperty("java.io.tmpdir")))) {
            saved = scratch.file;
            int totalSamples = 16_000 * 601 + 59;
            try (FileOutputStream stream = new FileOutputStream(saved)) {
                AudioDecoder.Samples writer = new AudioDecoder.Samples(stream);
                ByteBuffer block = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i < totalSamples; i++) {
                    block.putShort((short)i);
                    if (!block.hasRemaining() || i == totalSamples - 1) {
                        block.flip(); writer.append(block, 1, 16000, AudioFormat.ENCODING_PCM_16BIT); block.clear();
                    }
                }
                writer.finish();
            }
            long[] consumed = {0};
            PcmChunks.forEach(saved, (chunk, start, total) -> {
                check(start == consumed[0] && total == totalSamples && chunk.length <= AsrBoundary.OFFLINE_MAX, "bounded contiguous chunks");
                for (int i = 0; i < chunk.length; i++) check(chunk[i] == (short)(start+i) / 32768f, "PCM seam and amplitude");
                consumed[0] += chunk.length;
            });
            check(consumed[0] == totalSamples, "exact long tail");
            try {
                PcmChunks.forEach(saved, (chunk, start, total) -> Thread.currentThread().interrupt());
                throw new AssertionError("ignored cancellation");
            } catch (InterruptedException expected) { Thread.interrupted(); }
        }
        check(!saved.exists(), "scratch cleanup");
    }

    static float[] tone(int rate, int hz) throws Exception {
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        AudioDecoder.Samples decoder = new AudioDecoder.Samples(stream);
        ByteBuffer block = ByteBuffer.allocate(2 * 509).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < rate; i++) {
            block.putShort((short)Math.round(16384 * Math.sin(2*Math.PI*hz*i/rate)));
            if (!block.hasRemaining() || i+1 == rate) {
                block.flip(); decoder.append(block, 1, rate, AudioFormat.ENCODING_PCM_16BIT); block.clear();
            }
        }
        decoder.finish();
        ByteBuffer output = ByteBuffer.wrap(stream.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        float[] samples = new float[output.remaining()/2];
        for (int i = 0; i < samples.length; i++) samples[i] = output.getShort()/32768f;
        return samples;
    }
    static double rms(float[] samples) {
        double sum = 0;
        for (int i = 100; i < samples.length-100; i++) sum += samples[i]*(double)samples[i];
        return Math.sqrt(sum/(samples.length-200));
    }
}
