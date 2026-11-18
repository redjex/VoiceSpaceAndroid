package com.voicespace.app;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.sound.sampled.*;

// Strict loader: preparation is responsible for conversion to mono PCM16 16 kHz.
public class Bench {
    public static void main(String[] args) throws Exception {
        try (var asr = new GigaAmRecognizer(new File(args[0])); var diar = new NemotronDiarizer(new File(args[1]));
             var out = Files.newBufferedWriter(Path.of(args[3]))) {
            for (String name : Files.readAllLines(Path.of(args[2]))) {
                float[] pcm;
                try (var stream = AudioSystem.getAudioInputStream(new File(name))) {
                    var f = stream.getFormat();
                    if (!f.getEncoding().equals(AudioFormat.Encoding.PCM_SIGNED) || f.getSampleRate()!=16000 || f.getChannels()!=1 || f.isBigEndian() || f.getSampleSizeInBits()!=16) throw new IOException(name+": "+f);
                    byte[] b = stream.readAllBytes(); pcm = new float[b.length/2];
                    for(int i=0;i<pcm.length;i++) pcm[i]=(short)((b[2*i]&255)|(b[2*i+1]<<8))/32768f;
                }
                var words = new StringJoiner(" "); var turns = new StringJoiner(";");
                for(var w:asr.recognize(pcm,null)) words.add(w.text);
                for(var t:diar.diarize(pcm,null)) turns.add(t.startMs+","+t.endMs+","+t.speaker);
                out.write(name+"\t"+pcm.length+"\t"+words+"\t"+turns+"\n"); out.flush();
            }
        }
    }
}
