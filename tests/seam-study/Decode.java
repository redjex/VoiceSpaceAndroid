package com.voicespace.app;

import java.nio.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.stream.Collectors;
import javax.sound.sampled.AudioSystem;

public class Decode {
    static String text(GigaAmRecognizer asr, float[] pcm) throws Exception {
        return asr.recognize(pcm, null).stream().map(s -> s.text).collect(Collectors.joining(" "));
    }

    public static void main(String[] args) throws Exception {
        float[] pcm;
        try (var wav = AudioSystem.getAudioInputStream(Path.of(args[0]).toFile())) {
            var buf = ByteBuffer.wrap(wav.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            pcm = new float[buf.remaining()];
            for (int i = 0; i < pcm.length; i++) pcm[i] = buf.get() / 32768f;
        }
        try (var asr = new GigaAmRecognizer(Path.of(args[2]).toFile(), -2);
             var out = Files.newBufferedWriter(Path.of(args[3]))) {
            out.write("montage\t" + text(asr, pcm) + "\n");
            for (String line : Files.readAllLines(Path.of(args[1]))) {
                String[] fields = line.split("\t");
                var clip = Arrays.copyOfRange(pcm, Integer.parseInt(fields[1]), Integer.parseInt(fields[2]));
                out.write(fields[0] + "\t" + text(asr, clip) + "\n");
            }
        }
    }
}
