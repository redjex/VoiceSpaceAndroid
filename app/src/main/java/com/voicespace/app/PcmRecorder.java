package com.voicespace.app;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Real 16 kHz mono PCM capture; no audio leaves the device. */
final class PcmRecorder {
    private AudioRecord audio;
    private Thread thread;
    private volatile boolean running;
    private volatile Exception failure;
    private volatile long samples;
    private volatile float amplitude;
    private File target;
    boolean isRecording() { return running; }
    long elapsedMs() { return samples * 1000 / 16000; }
    float amplitude() { return amplitude; }
    long samplesAvailable() { return samples; }

    @SuppressLint("MissingPermission")
    void start(File file) throws Exception {
        if (running) throw new IllegalStateException("Already recording");
        int minimum = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) throw new IllegalStateException("Microphone does not support 16 kHz PCM");
        audio = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(minimum * 2, 8192));
        if (audio.getState() != AudioRecord.STATE_INITIALIZED) { audio.release(); audio = null; throw new IllegalStateException("Microphone unavailable"); }
        target = file; samples = 0; amplitude = 0; failure = null;
        try {
            // Both model workers may open the file as soon as start returns.
            try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                output.setLength(0); output.write(header(0));
            }
            audio.startRecording();
        }
        catch (Exception error) { audio.release(); audio = null; throw error; }
        running = true;
        thread = new Thread(() -> {
            try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                output.seek(44);
                short[] buffer = new short[2048];
                byte[] bytes = new byte[4096];
                long lastHeaderSamples = 0;
                while (running && samples < 16000L * 60 * 60) {
                    int count = audio.read(buffer, 0, buffer.length);
                    if (count < 0) { if (running) throw new IllegalStateException("Microphone read failed: " + count); break; }
                    int peak = 0;
                    for (int i = 0; i < count; i++) {
                        peak = Math.max(peak, Math.abs((int) buffer[i]));
                        bytes[i * 2] = (byte) buffer[i]; bytes[i * 2 + 1] = (byte) (buffer[i] >> 8);
                    }
                    output.write(bytes, 0, count * 2); samples += count;
                    amplitude = peak / 32768f;
                    if (samples - lastHeaderSamples >= 16000L * 5) {
                        long position = 44 + samples * 2;
                        output.seek(0); output.write(header(samples * 2)); output.seek(position);
                        lastHeaderSamples = samples;
                    }
                }
                output.seek(0); output.write(header(samples * 2));
            } catch (Exception error) { failure = error; }
            finally { running = false; }
        }, "voicespace-microphone");
        thread.start();
    }
    long stop() throws Exception {
        running = false;
        if (audio != null) {
            try { audio.stop(); } catch (IllegalStateException ignored) { }
        }
        try {
            if (thread != null) thread.join(2000);
        } finally {
            if (audio != null) { audio.release(); audio = null; }
        }
        if (thread != null && thread.isAlive()) thread.join(1000);
        if (thread != null && thread.isAlive()) throw new IllegalStateException("Microphone did not stop");
        thread = null;
        if (failure != null) throw failure;
        if (samples == 0 || target == null || target.length() <= 44) throw new IllegalStateException("Empty recording");
        return elapsedMs();
    }
    static long recover(File file) throws Exception {
        long bytes = Math.max(0, file.length() - 44);
        bytes -= bytes % 2;
        if (bytes == 0) return 0;
        try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
            output.setLength(bytes + 44); output.seek(0); output.write(header(bytes));
        }
        return bytes * 1000 / 32000;
    }
    private static byte[] header(long length) {
        ByteBuffer buffer = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put(new byte[]{'R','I','F','F'}).putInt((int) (length + 36));
        buffer.put(new byte[]{'W','A','V','E','f','m','t',' '}).putInt(16).putShort((short) 1)
                .putShort((short) 1).putInt(16000).putInt(32000).putShort((short) 2).putShort((short) 16);
        buffer.put(new byte[]{'d','a','t','a'}).putInt((int) length);
        return buffer.array();
    }
}
