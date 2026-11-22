package com.voicespace.app;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Recorder WAV read in place vs the same samples as headerless PCM, and the cost of alignment.
 * Args: modelDir pcm scratch.wav */
public class PassCheck {
    public static void main(String[] args) throws Exception {
        File pcm = new File(args[1]), wav = new File(args[2]);
        int data = (int) pcm.length();
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        h.put("RIFF".getBytes("US-ASCII")).putInt(data + 36).put("WAVEfmt ".getBytes("US-ASCII")).putInt(16).putShort((short) 1)
                .putShort((short) 1).putInt(16000).putInt(32000).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes("US-ASCII")).putInt(data);
        try (FileOutputStream out = new FileOutputStream(wav)) { out.write(h.array()); Files.copy(pcm.toPath(), out); }
        List<NemotronDiarizer.Turn> a, b;
        try (NemotronDiarizer d = new NemotronDiarizer(new File(args[0]))) { a = d.diarize(pcm, null); b = d.diarize(wav, 44, null); }
        if (a.size() != b.size()) throw new AssertionError("turn count");
        for (int i = 0; i < a.size(); i++)
            if (a.get(i).speaker != b.get(i).speaker || a.get(i).startMs != b.get(i).startMs || a.get(i).endMs != b.get(i).endMs)
                throw new AssertionError("turn " + i);
        System.out.println("in-place WAV turns identical to PCM turns: " + a.size());
        List<RecordingStore.Segment> words = new ArrayList<>();
        for (long t = 0; t + 300 < data / 32; t += 400) { // 2.5 words per second
            RecordingStore.Segment s = new RecordingStore.Segment();
            s.startMs = t; s.endMs = t + 300; s.text = "w"; words.add(s);
        }
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 200; i++) { long t = System.nanoTime(); SpeakerAlignment.assign(words, a); best = Math.min(best, System.nanoTime() - t); }
        System.out.printf(java.util.Locale.ROOT, "alignment of %d words to %d turns: %.3f ms%n", words.size(), a.size(), best / 1e6);
    }
}
