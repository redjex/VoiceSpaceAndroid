package com.voicespace.app;

import java.io.*;
import java.util.*;

public class FusionChecks {
    static void require(boolean b){if(!b)throw new AssertionError();}
    static final String[] VOCAB={"▁а","б","<blk>"};
    public static void main(String[] args) throws Exception {
        // Independent oracle: enumerate all 3^5 frame alignments, collapse labels and sum.
        Random rng=new Random(144); boolean repeated=false;
        for(int trial=0;trial<100;trial++) {
            float[] s=new float[15]; for(int i=0;i<15;i++)s[i]=(float)Math.log(.01+rng.nextDouble());
            Map<String,Double> mass=new HashMap<>(), best=new HashMap<>();
            Map<String,String> timing=new HashMap<>();
            for(int code=0;code<243;code++) {
                int path=code,last=2; String key="",times=""; double sum=0;
                for(int t=0;t<5;t++) {
                    int id=path%3; path/=3; sum+=s[3*t+id];
                    if(id!=2 && id!=last){key+=(char)id;times+=(char)t;} last=id;
                }
                mass.merge(key,Math.exp(sum),Double::sum);
                if(sum>best.getOrDefault(key,Double.NEGATIVE_INFINITY)){best.put(key,sum);timing.put(key,times);}
            }
            var h=GigaAmRecognizer.ctc(s,VOCAB,2,256,2,null,0,0);
            String win=Collections.max(mass.entrySet(),Map.Entry.comparingByValue()).getKey();
            require(h.key.equals(win)); require(Math.abs(h.score()-Math.log(mass.get(win)))<1e-7);
            String times="",key="";
            for(var t=h.trace();t!=null;t=t.previous){times=(char)t.frame+times;key=(char)t.token+key;}
            require(key.equals(win) && times.equals(timing.get(win)));
            repeated |= key.contains("\0\0") || key.contains("\1\1");
        }
        require(repeated);
        var lm=new GigaAmRecognizer.CharLM(new File("build/ctc-fusion/ru-ctc.lm"));
        Arrays.fill(lm.table,(short)0); lm.table[1]=-4096; // acoustic winner а penalized at BOS
        float[] s={-.1f,-.2f,-8f,-8f,-8f,0};
        require(GigaAmRecognizer.ctc(s,VOCAB,2,1,2,null,0,0).key.equals("\0"));
        require(GigaAmRecognizer.ctc(s,VOCAB,2,1,2,lm,1,0).key.equals("\1")); // width 1: cannot be achieved by final reranking
        Arrays.fill(lm.table,(short)-1024);
        var h=GigaAmRecognizer.ctc(new float[]{0,-20,-20,0,-20,-20,-20,-20,0,0,-20,-20},new String[]{"▁Ёж","б","<blk>"},2,1,2,lm,.5,0);
        require(h.key.equals("\0\0") && h.lm==-2.5); // ёж + space + ёж, no double scoring a stay
        System.out.println("CTC exhaustive mass, trace, repeat/blank and in-search LM checks passed");
    }
}
