package com.voicespace.app;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/** Platform decoding, mono downmix and windowed-sinc antialiased resampling to 16 kHz. */
final class AudioDecoder {
    static void decode(String path, File pcm16le) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try (FileOutputStream stream = new FileOutputStream(pcm16le)) {
            Samples samples = new Samples(stream);
            extractor.setDataSource(path);
            MediaFormat format = null;
            for (int track = 0; track < extractor.getTrackCount(); track++) {
                MediaFormat candidate = extractor.getTrackFormat(track);
                String mime = candidate.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { extractor.selectTrack(track); format = candidate; break; }
            }
            if (format == null) throw new IllegalArgumentException("No audio track");
            String mime = format.getString(MediaFormat.KEY_MIME);
            if ("audio/raw".equals(mime)) { decodeRaw(extractor, format, samples); return; }
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0); codec.start();
            int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int encoding = AudioFormat.ENCODING_PCM_16BIT;
            boolean inputEnded = false, outputEnded = false;
            long lastProgress = android.os.SystemClock.elapsedRealtime();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (!outputEnded) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                if (!inputEnded) {
                    int index = codec.dequeueInputBuffer(10000);
                    if (index >= 0) {
                        ByteBuffer input = codec.getInputBuffer(index);
                        int count = extractor.readSampleData(input, 0);
                        if (count < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputEnded = true;
                        } else {
                            codec.queueInputBuffer(index, 0, count, extractor.getSampleTime(), 0); extractor.advance();
                        }
                    }
                }
                int index = codec.dequeueOutputBuffer(info, 10000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat actual = codec.getOutputFormat();
                    channels = actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT); rate = actual.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    encoding = actual.containsKey(MediaFormat.KEY_PCM_ENCODING) ? actual.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
                } else if (index >= 0) {
                    ByteBuffer output = codec.getOutputBuffer(index);
                    if (output != null && info.size > 0) {
                        output.position(info.offset); output.limit(info.offset + info.size);
                        samples.append(output.slice().order(ByteOrder.LITTLE_ENDIAN), channels, rate, encoding);
                    }
                    outputEnded = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    codec.releaseOutputBuffer(index, false); lastProgress = android.os.SystemClock.elapsedRealtime();
                }
                if (android.os.SystemClock.elapsedRealtime() - lastProgress > 30000) throw new IllegalStateException("Audio decoder stalled");
            }
            samples.finish();
        } finally {
            if (codec != null) { try { codec.stop(); } catch (Exception ignored) { } codec.release(); }
            extractor.release();
        }
    }
    private static void decodeRaw(MediaExtractor extractor, MediaFormat format, Samples output) throws Exception {
        ByteBuffer buffer = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN);
        int encoding = format.containsKey(MediaFormat.KEY_PCM_ENCODING) ? format.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
        while (true) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            buffer.clear(); int count = extractor.readSampleData(buffer, 0); if (count < 0) break;
            buffer.position(0); buffer.limit(count);
            output.append(buffer, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), format.getInteger(MediaFormat.KEY_SAMPLE_RATE), encoding);
            extractor.advance();
        }
        output.finish();
    }
    static final class Samples {
        private final OutputStream stream;
        private final byte[] block = new byte[16384];
        private int used;
        private long size;
        Samples(OutputStream stream) { this.stream = stream; }
        private long frames;
        // Next source position in units of 1/16000 input frame: no accumulated phase drift.
        private long next;
        private int radius;
        private float[] ring;
        private float[][] kernels;
        private int sampleRate;
        void append(ByteBuffer pcm, int channels, int rate, int encoding) throws IOException {
            if (channels < 1 || channels > 8 || rate < 8000 || rate > 192000) throw new IllegalArgumentException("Unsupported audio format");
            int bytes = encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : encoding == AudioFormat.ENCODING_PCM_16BIT ? 2 : encoding == AudioFormat.ENCODING_PCM_8BIT ? 1 : 0;
            if (bytes == 0) throw new IllegalArgumentException("Unsupported PCM encoding");
            if (pcm.remaining() % (channels * bytes) != 0) throw new IllegalArgumentException("Incomplete PCM frame");
            if (sampleRate == 0) {
                sampleRate = rate;
                if (rate != 16000) {
                    // Keep the transition band in output Hz; fixed 32 input taps leak
                    // ultrasonic content into the speech band at 96/192 kHz.
                    radius = Math.max(16, (rate + 999) / 1000);
                    ring = new float[2 * radius + 1]; kernels = kernels(rate, radius);
                }
            }
            if (sampleRate != rate) throw new IllegalArgumentException("Audio sample rate changed mid-stream");
            while (pcm.remaining() >= channels * bytes) {
                float mono = 0;
                for (int channel = 0; channel < channels; channel++) mono += encoding == AudioFormat.ENCODING_PCM_FLOAT ? pcm.getFloat()
                        : encoding == AudioFormat.ENCODING_PCM_16BIT ? pcm.getShort() / 32768f : ((pcm.get() & 255) - 128) / 128f;
                if (!Float.isFinite(mono)) throw new IllegalArgumentException("Non-finite PCM sample");
                mono = Math.max(-1, Math.min(1, mono / channels));
                // Native recordings already have the model rate: preserve samples exactly.
                if (rate == 16000) { add(mono); continue; }
                ring[(int) (frames % ring.length)] = mono; frames++;
                while (next / 16000 + radius < frames) emit();
            }
        }
        private void emit() throws IOException {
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
        private void add(float value) throws IOException {
            int sample = Math.min(32767, Math.round(value * 32768f));
            block[used++] = (byte) sample;
            block[used++] = (byte) (sample >> 8);
            size++;
            if (used == block.length) { stream.write(block); used = 0; }
        }
        private static float[][] kernels(int rate, int radius) {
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
        void finish() throws IOException {
            while (sampleRate > 0 && next < frames * 16000L) emit();
            if (size < 1600) throw new IllegalArgumentException("Audio is empty or too short");
            stream.write(block, 0, used); used = 0;
        }
    }
}
