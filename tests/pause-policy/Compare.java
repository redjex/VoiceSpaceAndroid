package com.voicespace.app;

import java.io.File;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** Decode the same PCM via the import reader; also check whole-buffer boundary parity. */
public class Compare {
    public static void main(String[] args) throws Exception {
        File audio = new File(args[0]);
        ShortBuffer buf = ByteBuffer.wrap(Files.readAllBytes(audio.toPath())).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        float[] pcm = new float[buf.remaining()];
        for (int i = 0; i < pcm.length; i++) pcm[i] = buf.get() / 32768f;
        for (int selector : new int[]{-2, -3}) {
            StringBuilder text = new StringBuilder();
            List<Integer> cuts = new ArrayList<>();
            try (var asr = new GigaAmRecognizer(new File("build/model-alternative"), selector)) {
                PcmChunks.forEach(audio, asr.pauseAware(), (chunk, offset, total) -> {
                    int start = cuts.isEmpty() ? 0 : cuts.get(cuts.size()-1);
                    int end = selector == -3 ? AsrBoundary.pauseEnd(pcm, start) : AsrBoundary.offlineEnd(pcm, start);
                    if (start != offset || end != offset + chunk.length || total != pcm.length ||
                            !Arrays.equals(chunk, 0, chunk.length, pcm, start, end)) throw new AssertionError("PCM coverage");
                    cuts.add(end);
                    for (var word : asr.recognize(chunk, null)) text.append(word.text).append(' ');
                });
            }
            if (cuts.get(cuts.size()-1) != pcm.length) throw new AssertionError("Truncated");
            Files.writeString(Path.of(args[0]+selector+".txt"), text);
            Files.writeString(Path.of(args[0]+selector+".cuts.json"), cuts.toString());
        }
    }
}
