package com.voicespace.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;

/** Opt-in end-to-end check; inject real speech into the emulator microphone after 'microphone ready'. */
public final class LiveRecordingCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        if (args == null || !"1".equals(args.getString("injectAudio"))) {
            Bundle skipped = new Bundle(); skipped.putString("skipped", "External audio injector required");
            finish(Activity.RESULT_CANCELED, skipped); return;
        }
        start();
    }

    @Override public void onStart() {
        RecordingsActivity activity = null;
        Bundle result = new Bundle();
        try {
            SpeechModels models = new SpeechModels(getTargetContext());
            for (String[] spec : SpeechModels.FILES) if (!new File(models.directory, spec[0]).isFile())
                throw new AssertionError("Install pinned models first");
            models.download((done, total) -> {}); // verify local files and stamp
            activity = (RecordingsActivity) startActivitySync(new Intent(getTargetContext(), RecordingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("local_mode", true));
            final RecordingsActivity ui = activity;
            RecordingStore store = new RecordingStore(ui, "device", true);
            long started = System.currentTimeMillis();
            runOnMainSync(ui::record);
            RecordingStore.Entry recording = store.list().stream().filter(e -> "recording".equals(e.status)
                    && e.createdAt >= started).findFirst().orElseThrow(() -> new AssertionError("Microphone did not start"));
            Bundle ready = new Bundle(); ready.putString("state", "microphone ready"); sendStatus(1, ready);
            long deadline = SystemClock.elapsedRealtime() + 90000;
            String id = null;
            while (SystemClock.elapsedRealtime() < deadline && id == null) {
                for (RecordingStore.Entry entry : store.list()) {
                    if (!recording.id.equals(entry.id) || !"recording".equals(entry.status) || entry.speakerCount < 2) continue;
                    java.util.Set<String> labels = new java.util.TreeSet<>();
                    for (RecordingStore.Segment s : entry.segments) {
                        if (s.text.isEmpty() || !s.speaker.matches("[1-8]")) continue;
                        String label = ui.getString(R.string.ws_speaker, s.speaker);
                        boolean[] visible = {false};
                        runOnMainSync(() -> visible[0] = contains(ui.getWindow().getDecorView(), label));
                        if (visible[0]) labels.add(label);
                    }
                    if (labels.size() >= 2) { id = entry.id; result.putString("liveLabels", labels.toString()); break; }
                }
                if (id == null) SystemClock.sleep(250);
            }
            if (id == null) {
                RecordingStore.Entry last = store.list().stream().filter(e -> recording.id.equals(e.id)).findFirst().get();
                throw new AssertionError("No two labeled speakers before stop: WAV bytes=" + new File(last.audioPath).length()
                        + ", status=" + last.status + ", segments=" + last.segments.size() + ", speakers=" + last.speakerCount);
            }
            // Tell the injector to close its stream while AudioRecord is still consuming.
            // Its final ~300 ms cannot drain after Stop on some emulator builds.
            Bundle labeled = new Bundle(); labeled.putString("state", "labels visible"); sendStatus(2, labeled);
            SystemClock.sleep(3000);
            runOnMainSync(ui::record);
            deadline = SystemClock.elapsedRealtime() + 90000;
            do {
                for (RecordingStore.Entry entry : store.list()) if (id.equals(entry.id) && "completed".equals(entry.status)) {
                    if (entry.durationMs <= 0 || entry.speakerCount == 0) throw new AssertionError("Incomplete final metadata");
                    result.putLong("durationMs", entry.durationMs); result.putInt("segments", entry.segments.size());
                    finish(Activity.RESULT_OK, result); return;
                }
                SystemClock.sleep(250);
            } while (SystemClock.elapsedRealtime() < deadline);
            throw new AssertionError("Did not finish after stop");
        } catch (Throwable error) {
            result.putString("error", android.util.Log.getStackTraceString(error)); finish(Activity.RESULT_CANCELED, result);
        } finally {
            if (activity != null) runOnMainSync(activity::finish);
        }
    }
    private boolean contains(View view, String text) {
        if (!view.isShown()) return false;
        if (view instanceof TextView && text.contentEquals(((TextView)view).getText())) return true;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup)view).getChildCount(); i++)
            if (contains(((ViewGroup)view).getChildAt(i), text)) return true;
        return false;
    }
}
