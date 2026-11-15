package com.voicespace.app;

import android.app.Instrumentation;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import java.io.File;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;

/** Uses an isolated tone fixture, never the user's recordings or microphone. */
final class PlaybackChecks {
    static String run(Instrumentation test) throws Exception {
        RecordingsActivity activity = (RecordingsActivity) test.startActivitySync(new Intent(
                test.getTargetContext(), RecordingsActivity.class).putExtra("local_mode", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        Field storeField = RecordingsActivity.class.getDeclaredField("store");
        Field playerField = RecordingsActivity.class.getDeclaredField("player");
        storeField.setAccessible(true); playerField.setAccessible(true);
        // Workspace initialization loads storage asynchronously.
        long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
        final boolean[] initialized = {false};
        while (!initialized[0] && android.os.SystemClock.elapsedRealtime() < deadline) {
            test.runOnMainSync(() -> {
                try { initialized[0] = storeField.get(activity) != null; }
                catch (IllegalAccessException e) { throw new AssertionError(e); }
            });
            if (!initialized[0]) android.os.SystemClock.sleep(50);
        }
        if (!initialized[0]) throw new AssertionError("workspace initialization");
        RecordingStore original = (RecordingStore) storeField.get(activity);
        RecordingStore isolated = new RecordingStore(test.getTargetContext(), "playback-" + java.util.UUID.randomUUID());
        RecordingStore.Entry entry = isolated.create("Playback test tone", ".wav");
        entry.durationMs = 4000;
        try {
            try (RandomAccessFile wav = new RandomAccessFile(entry.audioPath, "rw")) {
                wav.write(new byte[44]);
                for (int i = 0; i < 64000; i++) {
                    short value = (short) (Math.sin(i * 2 * Math.PI * 440 / 16000) * 4096);
                    wav.write(value & 255); wav.write((value >>> 8) & 255);
                }
            }
            PcmRecorder.recover(new File(entry.audioPath));
            isolated.save(entry);
            test.runOnMainSync(() -> {
                try { storeField.set(activity, isolated); } catch (Exception e) { throw new AssertionError(e); }
                activity.playRecording(entry.id, 0);
            });
            android.os.SystemClock.sleep(1000);
            test.runOnMainSync(() -> {
                try {
                    MediaPlayer player = (MediaPlayer) playerField.get(activity);
                    if (player == null || !player.isPlaying() || player.getCurrentPosition() < 100)
                        throw new AssertionError("real player did not advance");
                    android.media.AudioManager audio = (android.media.AudioManager) activity.getSystemService(android.content.Context.AUDIO_SERVICE);
                    boolean media = false;
                    for (android.media.AudioPlaybackConfiguration config : audio.getActivePlaybackConfigurations())
                        if (config.getAudioAttributes().getUsage() == AudioAttributes.USAGE_MEDIA) media = true;
                    if (!media)
                        throw new AssertionError("not routed as media");
                    activity.playRecording(entry.id, 0);
                    if (playerField.get(activity) != null) throw new AssertionError("stop failed");
                    activity.playRecording(entry.id, 2000);
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            });
            android.os.SystemClock.sleep(600);
            test.runOnMainSync(() -> {
                try {
                    MediaPlayer player = (MediaPlayer) playerField.get(activity);
                    if (player == null || !player.isPlaying() || player.getCurrentPosition() < 1800)
                        throw new AssertionError("timestamp playback did not seek");
                    activity.playRecording(entry.id, 0);
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            });
            return "PASS playback: real non-silent WAV, MediaPlayer advances, USAGE_MEDIA, stop and timestamp seek; host audibility needs user confirmation.\n";
        } finally {
            test.runOnMainSync(() -> {
                try { storeField.set(activity, original); } catch (Exception e) { throw new AssertionError(e); }
                activity.finish();
            });
            File audio = new File(entry.audioPath);
            new File(audio.getParentFile(), entry.id + ".json").delete();
            audio.delete(); audio.getParentFile().delete();
        }
    }
}
