package com.voicespace.app;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.sound.sampled.*;

/** ASR-only paired runner; times exclude model load, WAV I/O and scoring. */
public class AsrBench {
    public static void main(String[] args) throws Exception {
        try (var asr = new GigaAmRecognizer(new File(args[0]), args.length > 3 ? Integer.parseInt(args[3]) : 1);
             var out = Files.newBufferedWriter(Path.of(args[2]))) {
            for (String name : Files.readAllLines(Path.of(args[1]))) {
                try (var stream = AudioSystem.getAudioInputStream(new File(name))) {
                    var f=stream.getFormat();
                    if (!f.getEncoding().equals(AudioFormat.Encoding.PCM_SIGNED) || f.getSampleRate()!=16000 || f.getChannels()!=1 || f.isBigEndian() || f.getSampleSizeInBits()!=16) throw new IOException(name);
                    byte[] b=stream.readAllBytes(); float[] pcm=new float[b.length/2];
                    for(int i=0;i<pcm.length;i++) pcm[i]=(short)((b[2*i]&255)|(b[2*i+1]<<8))/32768f;
                    long start=System.nanoTime(), prev=0;
                    var words=new StringJoiner(" ");
                    for(var w:asr.recognize(pcm,null)) {
                        if(w.startMs<prev || w.endMs<w.startMs || w.endMs>pcm.length/16) throw new AssertionError("Invalid emission span");
                        prev=w.startMs; words.add(w.text);
                    }
                    out.write(name+"\t"+((System.nanoTime()-start)*1e-9)+"\t"+words+"\n"); out.flush();
                }
            }
        }
    }
}
