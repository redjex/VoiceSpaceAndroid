package com.voicespace.app;

import java.nio.*;
import java.nio.file.*;
import java.util.*;

public class HeadIO {
    public static void main(String[] args) throws Exception {
        Path work=Path.of("build/head-tune"), data=Path.of("build/phone-adapt"), model=Path.of("build/model-alternative");
        if (args[0].equals("recording")) {
            var b=ByteBuffer.wrap(Files.readAllBytes(work.resolve("external.pcm"))).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            float[] pcm=new float[b.remaining()]; for(int i=0;i<pcm.length;i++) pcm[i]=b.get()/32768f;
            for (Path dir:List.of(model,work.resolve("merged"))) try(var r=new GigaAmRecognizer(dir.toFile(),-2)) {
                var text=new StringJoiner(" "); for(var seg:r.recognize(pcm,null)) text.add(seg.text);
                Files.writeString(work.resolve(dir.getFileName()+".txt"),text.toString());
            }
            return;
        }
        if (args[0].equals("features")) {
            var frontend=new GigaAmFrontend();
            for (String id: Files.readAllLines(work.resolve("ids"))) {
                var b=ByteBuffer.wrap(Files.readAllBytes(data.resolve(id+".pcm"))).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                float[] pcm=new float[b.remaining()]; for(int i=0;i<pcm.length;i++) pcm[i]=b.get()/32768f;
                float[] f=frontend.extract(pcm,0,pcm.length); var out=ByteBuffer.allocate(f.length*4).order(ByteOrder.LITTLE_ENDIAN);
                out.asFloatBuffer().put(f); Files.write(work.resolve(id+".feat"),out.array());
            }
            return;
        }
        var lm=new GigaAmRecognizer.CharLM(model.resolve("ru-ctc.lm").toFile()); String[] vocab=new String[257];
        for(String line:Files.readAllLines(model.resolve("v3_e2e_ctc_vocab.txt"))) {int i=line.lastIndexOf(' '); vocab[Integer.parseInt(line.substring(i+1))]=line.substring(0,i);}
        try(var out=Files.newBufferedWriter(work.resolve("hyps.tsv"))) {
            for(String id:Files.readAllLines(work.resolve("eval-ids"))) {
                out.write(id); for(String kind:new String[]{"base","tuned"}) {
                    var b=ByteBuffer.wrap(Files.readAllBytes(work.resolve(id+"."+kind))).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
                    float[] x=new float[b.remaining()]; b.get(x);
                    var h=GigaAmRecognizer.ctc(x,vocab,256,GigaAmRecognizer.CTC_WIDTH,GigaAmRecognizer.CTC_TOP,lm,GigaAmRecognizer.CTC_ALPHA,GigaAmRecognizer.CTC_BONUS);
                    out.write("\t"); for(char c:h.key.toCharArray()) out.write(c==0?"�":vocab[c].replace('▁',' '));
                } out.newLine();
            }
        }
    }
}
