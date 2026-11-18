package com.voicespace.app;
import java.nio.*;
import java.nio.file.*;
import java.io.*;
import java.util.*;

/** Private intermediates: per-clip offline speaker turns and unadapted ASR. */
public class Infer {
    public static void main(String[] args) throws Exception {
        Path work=Path.of("build/phone-audit");
        try(var diar=new NemotronDiarizer(new File("build/nemotron"));
            var asr=new GigaAmRecognizer(new File("build/model-alternative"),-2);
            var out=Files.newBufferedWriter(work.resolve("java.tsv"))) {
            for(String id:Files.readAllLines(work.resolve("ids"))) {
                Path p=Path.of("build/phone-adapt",id+".pcm");
                var turns=new StringJoiner(";");
                for(var t:diar.diarize(p.toFile(),null)) turns.add(t.startMs+","+t.endMs+","+t.speaker);
                var s=ByteBuffer.wrap(Files.readAllBytes(p)).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                float[] x=new float[s.remaining()]; for(int i=0;i<x.length;i++) x[i]=s.get()/32768f;
                var hyp=new StringJoiner(" "); for(var seg:asr.recognize(x,null)) hyp.add(seg.text);
                out.write(id+"\t"+turns+"\t"+hyp); out.newLine();
            }
        }
    }
}
