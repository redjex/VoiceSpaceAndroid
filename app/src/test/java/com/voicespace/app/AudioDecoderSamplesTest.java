package com.voicespace.app;

import android.media.AudioFormat;
import org.junit.Test;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import static org.junit.Assert.*;

public class AudioDecoderSamplesTest {
    /** The resampler as shipped before the bulk-read rewrite; its output is the contract. */
    private static final class Reference {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        long frames, next; int radius, sampleRate; float[] ring; float[][] kernels;
        void append(ByteBuffer pcm, int channels, int rate, int encoding) {
            int bytes = encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : encoding == AudioFormat.ENCODING_PCM_16BIT ? 2 : 1;
            if (sampleRate == 0) {
                sampleRate = rate;
                if (rate != 16000) { radius = Math.max(16, (rate + 999) / 1000); ring = new float[2 * radius + 1]; kernels = kernels(rate, radius); }
            }
            while (pcm.remaining() >= channels * bytes) {
                float mono = 0;
                for (int channel = 0; channel < channels; channel++) mono += encoding == AudioFormat.ENCODING_PCM_FLOAT ? pcm.getFloat()
                        : encoding == AudioFormat.ENCODING_PCM_16BIT ? pcm.getShort() / 32768f : ((pcm.get() & 255) - 128) / 128f;
                mono = Math.max(-1, Math.min(1, mono / channels));
                if (rate == 16000) { add(mono); continue; }
                ring[(int) (frames % ring.length)] = mono; frames++;
                while (next / 16000 + radius < frames) emit();
            }
        }
        void emit() {
            long center = next / 16000;
            int phase = (int) ((next % 16000) * 1024 / 16000);
            double value = 0;
            long first = Math.max(0, center - radius + 1), end = Math.min(frames, center + radius + 1);
            int index = (int) (first % ring.length), tap = (int) (first - center + radius - 1);
            float[] kernel = kernels[phase];
            for (long frame = first; frame < end; frame++) {
                value += ring[index++] * kernel[tap++];
                if (index == ring.length) index = 0;
            }
            add((float) Math.max(-1, Math.min(1, value))); next += sampleRate;
        }
        void add(float value) {
            int sample = Math.min(32767, Math.round(value * 32768f));
            out.write(sample); out.write(sample >> 8);
        }
        static float[][] kernels(int rate, int radius) {
            float[][] result = new float[1024][2 * radius];
            double cutoff = Math.min(1, 16000.0 / rate) * .94;
            for (int phase = 0; phase < result.length; phase++) {
                double sum = 0;
                for (int tap = 0; tap < 2 * radius; tap++) {
                    double x = tap - (radius - 1) - phase / 1024.0;
                    double sinc = Math.abs(x) < 1e-9 ? cutoff : Math.sin(Math.PI * cutoff * x) / (Math.PI * x);
                    double window = .5 + .5 * Math.cos(Math.PI * x / radius);
                    result[phase][tap] = (float) (sinc * window); sum += result[phase][tap];
                }
                for (int tap = 0; tap < 2 * radius; tap++) result[phase][tap] /= sum;
            }
            return result;
        }
        byte[] finish() {
            while (sampleRate > 0 && next < frames * 16000L) emit();
            return out.toByteArray();
        }
    }

    private static ByteBuffer block(Random random, int frames, int channels, int encoding, boolean direct) {
        int bytes = encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : encoding == AudioFormat.ENCODING_PCM_16BIT ? 2 : 1;
        ByteBuffer buffer = (direct ? ByteBuffer.allocateDirect(frames * channels * bytes + 6) : ByteBuffer.allocate(frames * channels * bytes + 6))
                .order(ByteOrder.LITTLE_ENDIAN);
        buffer.position(3); // Codec buffers are slices that need not start at zero.
        for (int i = 0; i < frames * channels; i++) {
            if (bytes == 4) buffer.putFloat((float) (random.nextGaussian() * .6));
            else if (bytes == 2) buffer.putShort((short) (random.nextInt(4) == 0 ? random.nextInt(65536) : random.nextGaussian() * 3000));
            else buffer.put((byte) random.nextInt(256));
        }
        buffer.limit(buffer.position()); buffer.position(3);
        return buffer;
    }

    @Test public void bulkResamplerMatchesPriorImplementationBitForBit() throws Exception {
        Random random = new Random(7);
        int[] rates = {8000, 11025, 16000, 22050, 32000, 44100, 48000, 96000, 192000};
        int[] encodings = {AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_8BIT};
        for (int rate : rates) for (int channels : new int[]{1, 2, 6}) for (int encoding : encodings) {
            if (channels == 6 && rate != 48000) continue;
            Reference reference = new Reference();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PcmChunks.Feed feed = new PcmChunks.Feed();
            AudioDecoder.Samples samples = new AudioDecoder.Samples(out, feed);
            long left = rate * 3L + 17;
            for (int n = 0; left > 0; n++) {
                int frames = (int) Math.min(left, n % 5 == 0 ? 1 : 1 + random.nextInt(9000));
                ByteBuffer buffer = block(random, frames, channels, encoding, n % 2 == 0);
                reference.append(buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN), channels, rate, encoding);
                samples.append(buffer, channels, rate, encoding);
                assertFalse("input consumed", buffer.hasRemaining());
                left -= frames;
            }
            samples.finish();
            byte[] expected = reference.finish();
            assertArrayEquals(rate + " Hz, " + channels + " ch, encoding " + encoding, expected, out.toByteArray());
            assertEquals(expected.length / 2, feed.await(0));
        }
    }

    @Test public void rejectsNonFiniteAndShortAudio() throws Exception {
        AudioDecoder.Samples samples = new AudioDecoder.Samples(new ByteArrayOutputStream());
        ByteBuffer bad = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        bad.putFloat(0).putFloat(Float.NaN).flip();
        try { samples.append(bad, 1, 48000, AudioFormat.ENCODING_PCM_FLOAT); fail("NaN accepted"); }
        catch (IllegalArgumentException expected) { }
        AudioDecoder.Samples brief = new AudioDecoder.Samples(new ByteArrayOutputStream());
        brief.append(ByteBuffer.allocate(3198).order(ByteOrder.LITTLE_ENDIAN), 1, 16000, AudioFormat.ENCODING_PCM_16BIT);
        try { brief.finish(); fail("Short audio accepted"); } catch (IllegalArgumentException expected) { }
    }

    private static List<float[]> chunks(File file, PcmChunks.Feed feed, long[] totals) throws Exception {
        List<float[]> result = new ArrayList<>();
        long[] next = {0};
        PcmChunks.Consumer consumer = (chunk, offset, total) -> {
            assertEquals(next[0], offset); next[0] += chunk.length; result.add(chunk);
            if (totals != null) totals[0] = total;
        };
        if (feed == null) PcmChunks.forEach(file, consumer); else PcmChunks.forEach(file, false, feed, consumer);
        return result;
    }

    @Test public void followingAGrowingFileCutsTheSameChunksAsTheFinishedFile() throws Exception {
        try (PcmChunks scratch = new PcmChunks(new File(System.getProperty("java.io.tmpdir")))) {
            int total = 16000 * 75 + 333;
            Random random = new Random(3);
            ByteBuffer pcm = ByteBuffer.allocate(total * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < total; i++) // speech-like bursts with pauses so cuts depend on the content
                pcm.putShort((short) ((i / 9000) % 3 == 2 ? random.nextInt(8) : random.nextGaussian() * 4000));
            pcm.flip();
            PcmChunks.Feed feed = new PcmChunks.Feed();
            feed.expect(total - 5000);
            Thread writer = new Thread(() -> {
                try (FileOutputStream stream = new FileOutputStream(scratch.file)) {
                    AudioDecoder.Samples samples = new AudioDecoder.Samples(stream, feed);
                    while (pcm.hasRemaining()) {
                        ByteBuffer part = pcm.duplicate().order(ByteOrder.LITTLE_ENDIAN);
                        part.limit(Math.min(pcm.limit(), pcm.position() + 2 * 7001)); pcm.position(part.limit());
                        samples.append(part, 1, 16000, AudioFormat.ENCODING_PCM_16BIT);
                        Thread.sleep(1);
                    }
                    samples.finish(); feed.finish(null);
                } catch (Throwable error) { feed.finish(error); }
            });
            writer.start();
            long[] reported = {0};
            List<float[]> streamed = chunks(scratch.file, feed, reported);
            writer.join();
            List<float[]> whole = chunks(scratch.file, null, null);
            assertEquals(whole.size(), streamed.size());
            assertTrue(whole.size() >= 4);
            for (int i = 0; i < whole.size(); i++) assertArrayEquals(whole.get(i), streamed.get(i), 0f);
            assertEquals(total, reported[0]);
            assertEquals(total, feed.total());
        }
    }

    @Test public void decoderFailureAndCancellationReachTheReader() throws Exception {
        try (PcmChunks scratch = new PcmChunks(new File(System.getProperty("java.io.tmpdir")))) {
            try (FileOutputStream stream = new FileOutputStream(scratch.file)) { stream.write(new byte[64000]); }
            PcmChunks.Feed failing = new PcmChunks.Feed();
            failing.written(32000);
            new Thread(() -> failing.finish(new IOException("codec"))).start();
            try { chunks(scratch.file, failing, null); fail("Decoder failure lost"); }
            catch (IOException expected) { assertEquals("codec", expected.getMessage()); }

            PcmChunks.Feed stalled = new PcmChunks.Feed();
            stalled.written(32000);
            Thread reader = Thread.currentThread();
            new Thread(() -> { try { Thread.sleep(100); } catch (InterruptedException ignored) { } reader.interrupt(); }).start();
            try { chunks(scratch.file, stalled, null); fail("Cancellation ignored"); }
            catch (InterruptedException expected) { }
            finally { Thread.interrupted(); }
            assertEquals(0, stalled.total());
        }
    }
}
