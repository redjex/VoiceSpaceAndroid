package com.voicespace.app;
import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** Cache the production frontend and encoder outputs; score with the actual mobile beam. */
public class PhoneScores {
    static Path dir=Path.of("build/phone-adapt"), model=Path.of("build/model-alternative");
    public static void main(String[] args) throws Exception {
        if(args[0].equals("extract")) {
            var f=new GigaAmFrontend(); var env=OrtEnvironment.getEnvironment();
            try(var opt=new OrtSession.SessionOptions()) {
                opt.setIntraOpNumThreads(2); opt.setInterOpNumThreads(1);
                try(var s=env.createSession(model.resolve("v3_e2e_ctc.int8.onnx").toString(),opt)) {
                    for(String id:Files.readAllLines(dir.resolve("ids"))) {
                        var shorts=ByteBuffer.wrap(Files.readAllBytes(dir.resolve(id+".pcm"))).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                        float[] pcm=new float[shorts.remaining()]; for(int i=0;i<pcm.length;i++) pcm[i]=shorts.get()/32768f;
                        float[] x=f.extract(pcm,0,pcm.length); int t=x.length/64;
                        try(var a=OnnxTensor.createTensor(env,FloatBuffer.wrap(x),new long[]{1,64,t}); var n=OnnxTensor.createTensor(env,new long[]{t});
                            var res=s.run(Map.of("features",a,"feature_lengths",n))) {
                            var scores=((OnnxTensor)res.get(0)).getFloatBuffer(); var b=ByteBuffer.allocate(scores.remaining()*4).order(ByteOrder.LITTLE_ENDIAN);
                            b.asFloatBuffer().put(scores); Files.write(dir.resolve(id+".f32"),b.array());
                        }
                    }
                }
            }
        } else if (args[0].equals("smoke")) {
            // Exercise the public mobile selector against the independent cached-score path.
            try(var base=new GigaAmRecognizer(model.toFile(),-2); var adapted=new GigaAmRecognizer(model.toFile(),-4)) {
                if(adapted.pauseAware()) throw new AssertionError("-4 must use standard chunk boundaries");
                var hyps=Files.readAllLines(dir.resolve("hyps.tsv"));
                for(String line:hyps.subList(0,Math.min(6,hyps.size()))) {
                    String[] fields=line.split("\t",-1); var b=ByteBuffer.wrap(Files.readAllBytes(dir.resolve(fields[0]+".pcm"))).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                    float[] pcm=new float[b.remaining()]; for(int i=0;i<pcm.length;i++) pcm[i]=b.get()/32768f;
                    int k=1; for(var recognizer:new GigaAmRecognizer[]{base,adapted}) {
                        StringJoiner words=new StringJoiner(" "); for(var segment:recognizer.recognize(pcm,null)) words.add(segment.text);
                        if(!words.toString().equals(fields[k++].trim().replaceAll(" +"," "))) throw new AssertionError("Recognizer parity: "+fields[0]);
                    }
                }
            }
        } else {
            var lm=new GigaAmRecognizer.CharLM(model.resolve("ru-ctc.lm").toFile());
            boolean tune=args[0].equals("tune");
            var adapters=new ArrayList<GigaAmRecognizer.PhoneAdapter>();
            if(tune) for(int i=0;i<5;i++) adapters.add(new GigaAmRecognizer.PhoneAdapter(dir.resolve("candidate-"+i).toFile()));
            else adapters.add(new GigaAmRecognizer.PhoneAdapter(model.resolve("ru-phone-ctc.adapter").toFile()));
            String[] vocab=new String[257]; for(String line:Files.readAllLines(model.resolve("v3_e2e_ctc_vocab.txt"))) {
                int i=line.lastIndexOf(' '); vocab[Integer.parseInt(line.substring(i+1))]=line.substring(0,i);
            }
            try(var w=Files.newBufferedWriter(dir.resolve(tune?"tune.tsv":"hyps.tsv"))) {
                for(String id:Files.readAllLines(dir.resolve("dev-ids"))) {
                    var b=ByteBuffer.wrap(Files.readAllBytes(dir.resolve(id+".f32"))).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
                    float[] raw=new float[b.remaining()]; b.get(raw); w.write(id);
                    for(int pass=0;pass<=adapters.size();pass++) {
                        float[] x=raw.clone(); if(pass!=0) adapters.get(pass-1).apply(x);
                        var h=GigaAmRecognizer.ctc(x,vocab,256,GigaAmRecognizer.CTC_WIDTH,GigaAmRecognizer.CTC_TOP,lm,GigaAmRecognizer.CTC_ALPHA,GigaAmRecognizer.CTC_BONUS);
                        w.write("\t"); for(char c:h.key.toCharArray()) w.write(c==0?"�":vocab[c].replace('▁',' '));
                    }
                    w.newLine();
                }
            }
        }
    }
}
