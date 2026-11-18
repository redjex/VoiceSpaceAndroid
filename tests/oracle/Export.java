package com.voicespace.app;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** UTF-8 TSV: start sample, exclusive end, rank (1-based), prefix log mass, text. */
public class Export {
    public static void main(String[] args) throws Exception {
        long[] base = {0};
        StringBuilder first = new StringBuilder();
        try (var out = Files.newBufferedWriter(Path.of(args[2]));
             var asr = new GigaAmRecognizer(new File(args[0]), 4, (start,end,ranked) -> {
                 int rank = 0;
                 for (var h : ranked.entrySet()) {
                     String text = h.getKey();
                     if (++rank == 1) first.append(text);
                     if (text.matches("(?s).*[\\t\\r\\n].*")) throw new IOException("Invalid TSV text");
                     out.write((base[0]+start)+"\t"+(base[0]+end)+"\t"+rank+"\t"+h.getValue()+"\t"+text+"\n");
                 }
             })) {
            PcmChunks.forEach(new File(args[1]), (pcm,offset,total) -> {
                base[0] = offset;
                first.setLength(0);
                var words = new StringJoiner(" ");
                for (var w : asr.recognize(pcm,null)) words.add(w.text);
                if (!first.toString().equals(words.toString())) throw new AssertionError("Rank 1 mismatch");
            });
        }
    }
}
