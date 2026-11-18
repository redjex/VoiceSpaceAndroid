package com.voicespace.app;

import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import javax.sound.sampled.*;

/** Compute acoustic scores once using production chunking and frontend, then sweep decoder settings. */
public class OldHoldout {
    public static void main(String[] args) throws Exception {
        Path model=Path.of("build/model-alternative"), out=Path.of("build/ctc-fusion");
        float[] pcm;
        try(var wav=AudioSystem.getAudioInputStream(new File("build/beam-eval/holdout.wav"))) {
            var bytes=ByteBuffer.wrap(wav.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            pcm=new float[bytes.remaining()]; for(int i=0;i<pcm.length;i++) pcm[i]=bytes.get()/32768f;
        }
        String[] vocab=new String[257];
        for (String s: Files.readAllLines(model.resolve("v3_e2e_ctc_vocab.txt"))) {
            int k=s.lastIndexOf(' '); vocab[Integer.parseInt(s.substring(k+1))]=s.substring(0,k);
        }
        List<float[]> chunks=new ArrayList<>();
        var env=OrtEnvironment.getEnvironment(); var frontend=new GigaAmFrontend();
        try(var opt=new OrtSession.SessionOptions()) {
            opt.setIntraOpNumThreads(2); opt.setInterOpNumThreads(1);
            try(var session=env.createSession(model.resolve("v3_e2e_ctc.int8.onnx").toString(),opt)) {
                for(int start=0;start<pcm.length;) {
                    int end=AsrBoundary.offlineEnd(pcm,start), frames=1+(end-start-320)/160;
                    float[] features=frontend.extract(pcm,start,end-start);
                    try(var x=OnnxTensor.createTensor(env,FloatBuffer.wrap(features), new long[]{1,64,frames});
                        var n=OnnxTensor.createTensor(env,new long[]{frames});
                        var result=session.run(Map.of("features",x,"feature_lengths",n))) {
                        var buf=((OnnxTensor)result.get(0)).getFloatBuffer(); float[] scores=new float[buf.remaining()];
                        buf.get(scores); chunks.add(scores);
                    }
                    start=end;
                }
            }
        }
        var lm=new GigaAmRecognizer.CharLM(out.resolve("ru-ctc.lm").toFile());
        try(var writer=Files.newBufferedWriter(out.resolve("dev.tsv"))) {
            for(double alpha:new double[]{0,.12,.25,.45}) for(double bonus:new double[]{1,2.5,4}) {
                if(alpha==0 && bonus!=1) continue;
                StringBuilder text=new StringBuilder();
                for(float[] chunk:chunks) {
                    var h=GigaAmRecognizer.ctc(chunk,vocab,256,8,12,alpha==0?null:lm,alpha,bonus);
                    for(char id:h.key.toCharArray()) text.append(vocab[id].equals("<unk>")?"�":vocab[id].replace('▁',' '));
                    text.append(' ');
                }
                writer.write(alpha+"\t"+bonus+"\t"+text+"\n"); writer.flush();
            }
        }
    }
}
