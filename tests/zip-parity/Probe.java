package com.voicespace.app;

import java.io.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;
import com.k2fsa.sherpa.onnx.*;

interface ChunkRecognizer extends AutoCloseable {
    List<RecordingStore.Segment> recognize(float[] samples, Consumer<String> progress) throws Exception;
}

public final class Probe {
    public static void main(String[] args) throws Exception {
        File root = new File(args[0]);
        try (ZipformerRecognizer asr = new ZipformerRecognizer(root);
             DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(new File(root,"pcm"))))) {
            // Independent upstream Java API use, same ABI & native binary; bypass the wrapper.
            String model = new File(root,"zipformer-ru").getPath()+"/";
            OfflineRecognizer direct = new OfflineRecognizer(OfflineRecognizerConfig.builder()
                .setFeatureConfig(FeatureConfig.builder().setSampleRate(16000).setFeatureDim(80).setDither(0).build())
                .setOfflineModelConfig(OfflineModelConfig.builder().setTokens(model+"tokens.txt").setProvider("cpu")
                    .setNumThreads(2).setTransducer(OfflineTransducerModelConfig.builder().setEncoder(model+"encoder.int8.onnx")
                    .setDecoder(model+"decoder.onnx").setJoiner(model+"joiner.int8.onnx").build()).build())
                .setDecodingMethod("modified_beam_search").setMaxActivePaths(4).build());
            int clips = in.readInt();
            for (int k=0;k<clips;k++) {
                float[] x = new float[in.readInt()];
                for (int i=0;i<x.length;i++) x[i] = Short.reverseBytes(in.readShort()) / 32768f;
                OfflineRecognizerResult[] raw = new OfflineRecognizerResult[1];
                List<RecordingStore.Segment> words = asr.recognizeObserved(x, r -> raw[0]=r);
                OfflineStream stream = direct.createStream();
                OfflineRecognizerResult control;
                try { stream.acceptWaveform(x,16000); direct.decode(stream); control = direct.getResult(stream); }
                finally { stream.release(); }
                JSONArray assembly = new JSONArray();
                for (RecordingStore.Segment word : words) assembly.put(word.text);
                System.out.println(new JSONObject().put("index",k).put("text",raw[0].getText())
                    .put("pieces",new JSONArray(Arrays.asList(raw[0].getTokens())))
                    .put("direct_text",control.getText()).put("direct_pieces",new JSONArray(Arrays.asList(control.getTokens())))
                    .put("direct_times",new JSONArray(control.getTimestamps()))
                    .put("times",new JSONArray(raw[0].getTimestamps())).put("words",assembly));
            }
            direct.release();
        }
    }
}
