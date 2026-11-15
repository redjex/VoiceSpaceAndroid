package com.voicespace.app;

import android.media.AudioFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Model-free regression cases for real production PCM and word/turn alignment code. */
final class SpeechPipelineChecks {
    static String run() throws Exception {
        RecordingStore.Segment handoff = word(0, 400);
        require(TranscriptionPipeline.assignSpeakers(Arrays.asList(handoff), Arrays.asList(
                turn(0, 200, 1), turn(200, 400, 2))) == 1, "handoff has one assigned speaker");
        require("1".equals(handoff.speaker), "adjacent turns are not simultaneous speech");
        RecordingStore.Segment overlap = word(100, 300);
        require(TranscriptionPipeline.assignSpeakers(Arrays.asList(overlap), Arrays.asList(
                turn(0, 400, 2), turn(100, 300, 1))) == 2, "overlap counts both speakers");
        require("Спикеры 1 + 2".equals(overlap.speaker), "stable overlapping speaker label");
        List<RecordingStore.Segment> words = Arrays.asList(word(100, 180), word(300, 340), word(500, 550));
        require(TranscriptionPipeline.assignSpeakers(words, Arrays.asList(
                turn(90, 190, 1), turn(290, 350, 2), turn(900, 1000, 3))) == 2,
                "short replies survive and unrelated noise does not inflate speaker count");
        require("1".equals(words.get(0).speaker) && "2".equals(words.get(1).speaker)
                && words.get(2).speaker.isEmpty(), "gaps remain unassigned");
        // Multiple subwords can emit on the same encoder frame.
        words = Arrays.asList(word(100, 140), word(100, 140), word(200, 240));
        TranscriptionPipeline.assignSpeakers(words, Arrays.asList(turn(90, 180, 1), turn(180, 260, 2)));
        require("1".equals(words.get(1).speaker) && "2".equals(words.get(2).speaker), "shared timestamps");
        List<RecordingStore.Segment> manyWords = new ArrayList<>();
        List<NemotronDiarizer.Turn> manyTurns = new ArrayList<>();
        for (int i = 0; i < 20000; i++) { manyWords.add(word(i * 20L, i * 20L + 10)); manyTurns.add(turn(i * 20L, i * 20L + 10, i % 8 + 1)); }
        require(TranscriptionPipeline.assignSpeakers(manyWords, manyTurns) == 8, "long fragmented transcript");
        require("8".equals(manyWords.get(19999).speaker), "last long transcript word");

        AudioDecoder.Samples pcm = new AudioDecoder.Samples();
        ByteBuffer bytes = ByteBuffer.allocate(3200).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 1600; i++) bytes.putShort((short) (i % 2 == 0 ? 32767 : -32768));
        bytes.flip(); pcm.append(bytes, 1, 16000, AudioFormat.ENCODING_PCM_16BIT);
        float[] result = pcm.result();
        require(result.length == 1600, "native PCM length preserved");
        for (int i = 0; i < result.length; i++) require(result[i] == (i % 2 == 0 ? 32767 / 32768f : -1f), "native PCM is bit exact");
        pcm = new AudioDecoder.Samples();
        bytes = ByteBuffer.allocate(9600).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 4800; i++) bytes.putShort((short) 8192);
        bytes.flip(); pcm.append(bytes, 1, 48000, AudioFormat.ENCODING_PCM_16BIT); result = pcm.result();
        require(result.length == 1600 && Math.abs(result[800] - .25f) < .0001, "48 kHz resample duration and gain");
        try {
            new AudioDecoder.Samples().append(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(0, Float.NaN),
                    1, 16000, AudioFormat.ENCODING_PCM_FLOAT);
            throw new AssertionError("NaN accepted");
        } catch (IllegalArgumentException expected) { }
        // Compare sparse filter execution with the full-bin reference using identical coefficients.
        checkFrontend(new GigaAmFrontend(), true);
        checkFrontend(new NemotronFrontend(), false);
        return "PASS speech regression: handoffs, overlap, brief replies, gaps, shared timestamps, 20000 turns, PCM identity/resampling/NaN, frontend parity\n";
    }

    private static void checkFrontend(Object frontend, boolean giga) throws Exception {
        float[] audio = new float[16000];
        for (int i = 0; i < audio.length; i++) audio[i] = (float) (.3 * Math.sin(i * .17) + .2 * Math.cos(i * .041));
        float[] sparse = giga ? ((GigaAmFrontend) frontend).extract(audio, 0, audio.length)
                : ((NemotronFrontend) frontend).extract(audio, 0, 101);
        java.lang.reflect.Field first = frontend.getClass().getDeclaredField("firstBin");
        java.lang.reflect.Field end = frontend.getClass().getDeclaredField("endBin");
        first.setAccessible(true); end.setAccessible(true);
        Arrays.fill((int[]) first.get(frontend), 0);
        Arrays.fill((int[]) end.get(frontend), giga ? 161 : 257);
        float[] dense = giga ? ((GigaAmFrontend) frontend).extract(audio, 0, audio.length)
                : ((NemotronFrontend) frontend).extract(audio, 0, 101);
        require(Arrays.equals(sparse, dense), "sparse mel features equal full-bin reference");
    }
    private static RecordingStore.Segment word(long start, long end) {
        RecordingStore.Segment word = new RecordingStore.Segment(); word.startMs = start; word.endMs = end; word.text = "тест"; return word;
    }
    private static NemotronDiarizer.Turn turn(long start, long end, int speaker) { return new NemotronDiarizer.Turn(start, end, speaker); }
    private static void require(boolean value, String label) { if (!value) throw new AssertionError(label); }
}
