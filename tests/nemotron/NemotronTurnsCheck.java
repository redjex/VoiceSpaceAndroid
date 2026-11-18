package com.voicespace.app;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.AudioFormat;

/** Standalone Java integration benchmark. Supply model dir and optional speech WAV. */
public final class NemotronTurnsCheck {
    public static void main(String[] args) throws Exception {
        float[] audio = new float[2720 * 160];
        if (args.length > 1) {
            try (AudioInputStream in = AudioSystem.getAudioInputStream(new File(args[1]))) {
                AudioFormat fmt = in.getFormat();
                if (!fmt.getEncoding().equals(AudioFormat.Encoding.PCM_SIGNED) || fmt.getSampleRate() != 16000
                        || fmt.getChannels() != 1 || fmt.getSampleSizeInBits() != 16 || fmt.isBigEndian())
                    throw new IllegalArgumentException("Need mono signed PCM16LE 16kHz");
                byte[] bytes = in.readAllBytes();
                for (int i = 0; i < audio.length; i++) {
                    int j = (2 * i) % bytes.length;
                    audio[i] = (short) ((bytes[j] & 255) | bytes[j + 1] << 8) / 32768f;
                }
            }
        }
        try (NemotronDiarizer d = new NemotronDiarizer(new File(args[0]))) {
            for (int samples : new int[]{159, audio.length, audio.length + 160}) {
                float[] input = Arrays.copyOf(audio, samples);
                List<String> progress = new ArrayList<>();
                long t = System.nanoTime();
                List<NemotronDiarizer.Turn> turns = d.diarize(input, progress::add);
                int runs = progress.size() - 1;
                System.out.printf("samples=%d inference chunks=%d elapsed=%.1f ms turns=", samples, runs, (System.nanoTime()-t) / 1e6);
                for (NemotronDiarizer.Turn turn : turns)
                    System.out.printf(" %d:%d-%d", turn.speaker, turn.startMs, turn.endMs);
                System.out.println();
                if (!Boolean.getBoolean("baseline") && runs != (samples == 159 ? 0 : samples == audio.length ? 1 : 2))
                    throw new AssertionError("Wrong number of chunks: " + progress);
            }
        }
    }
}
