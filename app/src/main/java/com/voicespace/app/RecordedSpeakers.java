package com.voicespace.app;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** Speaker-only pass. Never mutate the saved transcript while inference is in flight. */
final class RecordedSpeakers {
    static boolean apply(RecordingStore.Entry entry, List<RecordingStore.Segment> source, File models, File cache,
            Consumer<String> progress) throws Exception {
        List<NemotronDiarizer.Turn> turns;
        File audio = new File(entry.audioPath);
        // The app's own recordings already are the decoder's output behind a fixed header: read them in place.
        if (recorderWav(audio)) {
            try (NemotronDiarizer diarizer = new NemotronDiarizer(models)) {
                turns = diarizer.diarize(audio, HEADER, progress);
            }
        } else try (PcmChunks scratch = new PcmChunks(cache)) {
            AudioDecoder.decode(entry.audioPath, scratch.file);
            try (NemotronDiarizer diarizer = new NemotronDiarizer(models)) {
                turns = diarizer.diarize(scratch.file, progress);
            }
        }
        return applyTurns(entry, source, turns);
    }

    private static final int HEADER = 44;

    /** Exactly what PcmRecorder finalizes: 16 kHz mono PCM16, and long enough for AudioDecoder to accept. */
    static boolean recorderWav(File audio) {
        long data = audio.length() - HEADER;
        if (data < 3200 || data > Integer.MAX_VALUE || (data & 1) != 0) return false;
        ByteBuffer expected = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN);
        expected.put(new byte[]{'R','I','F','F'}).putInt((int) data + 36);
        expected.put(new byte[]{'W','A','V','E','f','m','t',' '}).putInt(16).putShort((short) 1)
                .putShort((short) 1).putInt(16000).putInt(32000).putShort((short) 2).putShort((short) 16);
        expected.put(new byte[]{'d','a','t','a'}).putInt((int) data);
        byte[] header = new byte[HEADER];
        try (RandomAccessFile input = new RandomAccessFile(audio, "r")) {
            input.readFully(header);
        } catch (IOException unreadable) { return false; }
        return Arrays.equals(header, expected.array());
    }

    static boolean applyTurns(RecordingStore.Entry entry, List<RecordingStore.Segment> source,
            List<NemotronDiarizer.Turn> turns) throws InterruptedException {
        List<RecordingStore.Segment> labeled = new ArrayList<>(source.size());
        for (RecordingStore.Segment s : source) {
            RecordingStore.Segment copy = new RecordingStore.Segment();
            copy.startMs = s.startMs; copy.endMs = s.endMs; copy.text = s.text;
            labeled.add(copy);
        }
        int count = TranscriptionPipeline.assignSpeakers(labeled, turns);
        if (count == 0) return false;
        entry.segments = TranscriptionPipeline.group(labeled);
        entry.speakerCount = count;
        return true;
    }
}
