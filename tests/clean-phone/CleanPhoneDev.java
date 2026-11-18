package com.voicespace.app;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** Exercise the production selector directly on the fixed, complete development partition. */
public class CleanPhoneDev {
    public static void main(String[] args) throws Exception {
        Path dir=Path.of("build/phone-adapt"), out=Path.of("build/clean-phone");
        try(var clean=new GigaAmRecognizer(Path.of("build/model-alternative").toFile(),-5);
            var writer=Files.newBufferedWriter(out.resolve("dev.tsv"))) {
            if(clean.pauseAware()) throw new AssertionError();
            for(String id: Files.readAllLines(out.resolve("dev-ids"))) {
                var b=ByteBuffer.wrap(Files.readAllBytes(dir.resolve(id+".pcm"))).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                float[] pcm=new float[b.remaining()]; for(int i=0;i<pcm.length;i++) pcm[i]=b.get()/32768f;
                StringJoiner text=new StringJoiner(" "); for(var s:clean.recognize(pcm,null)) text.add(s.text);
                writer.write(id+"\t"+text); writer.newLine();
            }
        }
    }
}
