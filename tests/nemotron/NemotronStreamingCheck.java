package com.voicespace.app;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

/** Desktop ORT regression using a speech fixture repeated across two cache updates. */
public final class NemotronStreamingCheck {
    public static void main(String[] args) throws Exception {
        byte[] voice;
        try (AudioInputStream in = AudioSystem.getAudioInputStream(new File(args[1]))) {
            AudioFormat f = in.getFormat();
            if (!AudioFormat.Encoding.PCM_SIGNED.equals(f.getEncoding()) || f.isBigEndian()
                    || f.getChannels() != 1 || f.getSampleSizeInBits() != 16 || f.getSampleRate() != 16000)
                throw new IllegalArgumentException("Expected a mono 16 kHz PCM16 WAV");
            voice = in.readNBytes(32 * 32000);
        }
        if (voice.length == 0) throw new IllegalArgumentException("Empty fixture");
        Path pcm = Files.createTempFile(Path.of("build"), "streaming-check-", ".pcm");
        int chunk = 2720 * 160;
        try (NemotronDiarizer d = new NemotronDiarizer(new File(args[0]))) {
            for (int n : new int[]{0, 159, chunk, 2 * chunk + 16000 + 93}) {
                byte[] bytes = new byte[n * 2];
                for (int j = 0; j < bytes.length; j++) bytes[j] = voice[j % voice.length];
                Files.write(pcm, bytes);
                float[] audio = new float[n];
                for (int j = 0; j < n; j++) audio[j] = (short)((bytes[2*j] & 255) | bytes[2*j+1] << 8) / 32768f;
                NemotronFrontend frontend = new NemotronFrontend();
                try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(pcm.toFile(), "r")) {
                    for (int start = 0; start < n / 160; start += 2720) {
                        int count = Math.min(3040, n / 160 + 1 - start);
                        if (!Arrays.equals(frontend.extract(audio, start, count), frontend.extract(file, n, start, count)))
                            throw new AssertionError("Different features at " + start);
                    }
                }
                List<String> p = new ArrayList<>(), q = new ArrayList<>();
                List<NemotronDiarizer.Turn> expected = d.diarize(audio, p::add), actual = d.diarize(pcm.toFile(), q::add);
                if (!p.equals(q) || expected.size() != actual.size()) throw new AssertionError("Turn count or progress");
                for (int i = 0; i < actual.size(); i++) {
                    NemotronDiarizer.Turn a = actual.get(i), e = expected.get(i);
                    if (a.startMs != e.startMs || a.endMs != e.endMs || a.speaker != e.speaker)
                        throw new AssertionError("Turn mismatch at " + i);
                }
                if (n > 2 * chunk && actual.stream().noneMatch(t -> t.endMs > 54400))
                    throw new AssertionError("Fixture needs speech in the third chunk");
                System.out.printf("%d samples: identical features, %d turns, %s%n", n, actual.size(), q);
            }
            Files.write(pcm, new byte[1]);
            try { d.diarize(pcm.toFile(), null); throw new AssertionError("Odd length accepted"); }
            catch (IOException expected) { /* truncated sample */ }
        } finally { Files.deleteIfExists(pcm); }
    }
}
