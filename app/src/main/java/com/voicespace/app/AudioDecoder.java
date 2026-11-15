package com.voicespace.app;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Platform decoding, mono downmix and windowed-sinc antialiased resampling to 16 kHz. */
final class AudioDecoder {
    private static final int MAX_SAMPLES = 16000 * 60 * 10;
    static float[] decode(String path) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(path);
            MediaFormat format = null;
            for (int track = 0; track < extractor.getTrackCount(); track++) {
                MediaFormat candidate = extractor.getTrackFormat(track);
                String mime = candidate.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { extractor.selectTrack(track); format = candidate; break; }
            }
            if (format == null) throw new IllegalArgumentException("No audio track");
            if (format.containsKey(MediaFormat.KEY_DURATION) && format.getLong(MediaFormat.KEY_DURATION) > 600000000L)
                throw new IllegalArgumentException("Transcription currently limited to 10 minutes");
            String mime = format.getString(MediaFormat.KEY_MIME);
            if ("audio/raw".equals(mime)) return decodeRaw(extractor, format);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0); codec.start();
            Samples samples = new Samples();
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
            return samples.result();
        } finally {
            if (codec != null) { try { codec.stop(); } catch (Exception ignored) { } codec.release(); }
            extractor.release();
        }
    }
    private static float[] decodeRaw(MediaExtractor extractor, MediaFormat format) throws Exception {
        Samples output = new Samples();
        ByteBuffer buffer = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN);
        int encoding = format.containsKey(MediaFormat.KEY_PCM_ENCODING) ? format.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
        while (true) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            buffer.clear(); int count = extractor.readSampleData(buffer, 0); if (count < 0) break;
            buffer.position(0); buffer.limit(count);
            output.append(buffer, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), format.getInteger(MediaFormat.KEY_SAMPLE_RATE), encoding);
            extractor.advance();
        }
        return output.result();
    }
    static final class Samples {
        private float[] values = new float[16000 * 30];
        private int size;
        private long frames;
        private double next;
        private final float[] ring = new float[64];
        private float[][] kernels;
        private int sampleRate;
        void append(ByteBuffer pcm, int channels, int rate, int encoding) {
            if (channels < 1 || channels > 8 || rate < 8000 || rate > 192000) throw new IllegalArgumentException("Unsupported audio format");
            int bytes = encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : encoding == AudioFormat.ENCODING_PCM_16BIT ? 2 : encoding == AudioFormat.ENCODING_PCM_8BIT ? 1 : 0;
            if (bytes == 0) throw new IllegalArgumentException("Unsupported PCM encoding");
            if (pcm.remaining() % (channels * bytes) != 0) throw new IllegalArgumentException("Incomplete PCM frame");
            if (sampleRate == 0) { sampleRate = rate; if (rate != 16000) kernels = kernels(rate); }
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
                while (next + 16 < frames) emit();
            }
        }
        private void emit() {
            long center = (long) next;
            int phase = Math.min(1023, (int) ((next - center) * 1024));
            double value = 0;
            for (int tap = 0; tap < 32; tap++) {
                long frame = center + tap - 15;
                if (frame >= 0 && frame < frames) value += ring[(int) (frame % ring.length)] * kernels[phase][tap];
            }
            add((float) Math.max(-1, Math.min(1, value))); next += sampleRate / 16000.0;
        }
        private void add(float value) {
            if (size >= MAX_SAMPLES) throw new IllegalArgumentException("Transcription currently limited to 10 minutes");
            if (size == values.length) values = Arrays.copyOf(values, Math.min(MAX_SAMPLES, values.length * 2));
            values[size++] = value;
        }
        private static float[][] kernels(int rate) {
            float[][] result = new float[1024][32];
            double cutoff = Math.min(1, 16000.0 / rate) * .94;
            for (int phase = 0; phase < result.length; phase++) {
                double sum = 0;
                for (int tap = 0; tap < 32; tap++) {
                    double x = tap - 15 - phase / 1024.0;
                    double sinc = Math.abs(x) < 1e-9 ? cutoff : Math.sin(Math.PI * cutoff * x) / (Math.PI * x);
                    double window = .5 + .5 * Math.cos(Math.PI * x / 16);
                    result[phase][tap] = (float) (sinc * window); sum += result[phase][tap];
                }
                for (int tap = 0; tap < 32; tap++) result[phase][tap] /= sum;
            }
            return result;
        }
        float[] result() {
            while (sampleRate > 0 && next < frames) emit();
            if (size < 1600) throw new IllegalArgumentException("Audio is empty or too short");
            return Arrays.copyOf(values, size);
        }
    }
}
