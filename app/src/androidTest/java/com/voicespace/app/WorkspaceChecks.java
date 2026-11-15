package com.voicespace.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;

/** Isolated UI fixtures only. Never logs in, opens user recordings, or starts the microphone. */
final class WorkspaceChecks {
    static String run(Instrumentation test) throws Exception {
        require(!ai.onnxruntime.OrtEnvironment.getEnvironment().getVersion().isEmpty(), "ONNX JNI loads on emulator ABI/page size");
        testStorageAndDecoder(test);
        ModelDownloadChecks.run(test);
        Activity activity = test.startActivitySync(new Intent().setClassName(test.getTargetContext(),
                "com.voicespace.app.WorkspacePreviewActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        test.waitForIdleSync();
        final RecordingsView[] ui = new RecordingsView[1];
        test.runOnMainSync(() -> {
            ui[0] = (RecordingsView) ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
            require(find(ui[0], "Пока нет записей") != null, "empty state");
            View record = find(ui[0], "Начать запись");
            require(record instanceof Button, "record is native button");
            require(record instanceof com.google.android.material.button.MaterialButton, "record uses real Material Components");
            require(record.getHeight() >= 48 * activity.getResources().getDisplayMetrics().density, "record touch target");
            require(findButton(ui[0], "Импортировать аудио") != null, "import action is a button");
            require(find(ui[0], "Список записей") != null, "bottom library navigation");
            View setup = find(ui[0], "Аудио → текст");
            require(setup != null, "model setup label exists before models are installed");
            require(setup.isShown(), "missing models show setup on home screen");
            // Keep the same view across the transition: a failed text lookup must not
            // be confused with a setup row that remained visible.
            ui[0].setModelsReady(true);
            require(!setup.isShown(), "installed models hide setup: " + visibilityPath(setup));
            ui[0].setModelsReady(false);
            require(setup.isShown(), "removing models restores setup: " + visibilityPath(setup));
            ui[0].setModelsReady(true);
            require(!setup.isShown(), "reinstalled models hide setup: " + visibilityPath(setup));
            checkText(ui[0]);
        });
        image(test, "workspace-empty");
        RecordingStore.Entry fixture = new RecordingStore.Entry();
        fixture.id = "fixture"; fixture.title = "Проверка интерфейса · тест";
        fixture.durationMs = 23000; fixture.createdAt = System.currentTimeMillis(); fixture.status = "completed";
        RecordingStore.Segment first = new RecordingStore.Segment();
        first.startMs = 1000; first.endMs = 6500; first.speaker = "1"; first.text = "Тестовый фрагмент для проверки отображения.";
        RecordingStore.Segment second = new RecordingStore.Segment();
        second.startMs = 8000; second.endMs = 12000; second.speaker = "2"; second.text = "Другой спикер и точное время из тестовой разметки.";
        fixture.segments.add(first); fixture.segments.add(second);
        test.runOnMainSync(() -> {
            ui[0].render(Collections.singletonList(fixture), false, 0, 0);
            require(find(ui[0], "Расшифровка готова · Спикеров: ≈2") != null, "distinct speaker count");
        });
        test.waitForIdleSync();
        image(test, "workspace-library-fixture");
        test.runOnMainSync(() -> {
            ui[0].showTranscript(fixture);
        });
        test.waitForIdleSync();
        test.runOnMainSync(() -> {
            require(find(ui[0], "00:01–00:06") instanceof Button, "second timestamps and seek role");
            require(find(ui[0], "Спикер 1") != null && find(ui[0], "Спикер 2") != null, "speaker labels");
            require(find(ui[0], first.text) != null, "transcript text"); checkText(ui[0]);
            int[] firstPosition = new int[2], secondPosition = new int[2];
            find(ui[0], first.text).getLocationOnScreen(firstPosition);
            find(ui[0], second.text).getLocationOnScreen(secondPosition);
            require(firstPosition[0] == secondPosition[0], "transcript blocks share editorial left alignment");
            View library = find(ui[0], "Список записей");
            require(library != null && library.isShown(), "library dock remains available in transcript");
            require(findButton(ui[0], "Начать запись") != null && findButton(ui[0], "Импортировать аудио") != null,
                    "transcript retains microphone and import actions");
            require(findType(ui[0], com.google.android.material.tabs.TabLayout.class) != null, "transcript uses library tabs");
        });
        image(test, "workspace-transcript-fixture");
        test.runOnMainSync(() -> {
            com.google.android.material.tabs.TabLayout tabs = (com.google.android.material.tabs.TabLayout)
                    findType(ui[0], com.google.android.material.tabs.TabLayout.class);
            tabs.getTabAt(1).select();
        });
        test.waitForIdleSync();
        test.runOnMainSync(() -> {
            require(find(ui[0], first.text) != null && find(ui[0], second.text) != null, "speaker tab preserves text");
            checkText(ui[0]);
        });
        image(test, "workspace-speakers-fixture");
        test.runOnMainSync(() -> {
            fixture.segments.clear(); fixture.status = "awaiting_models";
            ui[0].showTranscript(fixture);
            require(find(ui[0], "Текст пока недоступен") != null, "no fabricated transcript");
            ui[0].render(Collections.emptyList(), true, 65000, .5f);
        });
        test.waitForIdleSync();
        test.runOnMainSync(() -> {
            require(find(ui[0], "01:05") != null, "recording elapsed");
            require(find(ui[0], "Остановить запись") != null, "stop action");
            Button importAction = findButton(ui[0], "Импортировать аудио");
            require(importAction != null && importAction.isShown(), "import button remains visible during recording");
            require(!importAction.isEnabled(), "no import during recording");
            ui[0].render(Collections.emptyList(), false, 0, 0);
            require(importAction.isEnabled(), "stopping recording restores import button");
        });
        test.waitForIdleSync();
        Instrumentation.ActivityMonitor monitor = test.addMonitor(RecordingsActivity.class.getName(), null, false);
        test.getTargetContext().startActivity(new Intent(test.getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        Activity local = test.waitForMonitorWithTimeout(monitor, 5000);
        test.removeMonitor(monitor);
        require(local != null && local.getIntent().getBooleanExtra("local_mode", false), "launcher opens server-free mode");
        test.waitForIdleSync();
        test.runOnMainSync(() -> {
            View root = local.findViewById(android.R.id.content);
            require(find(root, "Начать запись") != null, "local recording without login");
            require(findButton(root, "Импортировать аудио") != null, "local import without login");
        });
        image(test, "workspace-local");
        test.runOnMainSync(() -> {
            com.google.android.material.appbar.MaterialToolbar toolbar = (com.google.android.material.appbar.MaterialToolbar)
                    findType(local.findViewById(android.R.id.content), com.google.android.material.appbar.MaterialToolbar.class);
            require(toolbar != null, "production Material toolbar");
            require(toolbar.getMenu().performIdentifierAction(toolbar.getMenu().getItem(0).getItemId(), 0), "production models dialog opens");
        });
        test.waitForIdleSync();
        image(test, "workspace-model-dialog");
        test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
        return "PASS workspace: ONNX JNI, WAV recovery, atomic metadata, decoder, UI, timestamps, speakers, launcher local mode without auth; no microphone used.";
    }
    private static void testStorageAndDecoder(Instrumentation test) throws Exception {
        RecordingStore store = new RecordingStore(test.getTargetContext(), "instrumentation-" + java.util.UUID.randomUUID());
        RecordingStore.Entry entry = store.create("Тестовая звуковая волна", ".wav");
        entry.status = "recording";
        try {
            store.save(entry);
            try (FileOutputStream output = new FileOutputStream(entry.audioPath)) {
                output.write(new byte[44]);
                java.nio.ByteBuffer pcm = java.nio.ByteBuffer.allocate(32000).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i < 16000; i++) pcm.putShort((short) (Math.sin(i * 2 * Math.PI * 440 / 16000) * 8192));
                output.write(pcm.array());
            }
            store.recoverInterrupted();
            RecordingStore.Entry restored = store.list().get(0);
            require(restored.durationMs == 1000 && "saved".equals(restored.status), "interrupted PCM recovered");
            float[] audio = AudioDecoder.decode(restored.audioPath);
            require(Math.abs(audio.length - 16000) <= 2, "decoder keeps 16 kHz timing");
            float peak = 0; for (float value : audio) peak = Math.max(peak, Math.abs(value));
            require(peak > .2f && peak < .3f, "decoder preserves PCM level");
        } finally {
            File audio = new File(entry.audioPath);
            new File(audio.getParentFile(), entry.id + ".json").delete();
            audio.delete(); audio.getParentFile().delete();
        }
    }
    private static String visibilityPath(View view) {
        StringBuilder result = new StringBuilder();
        while (view != null) {
            if (result.length() > 0) result.append(" <- ");
            result.append(view.getClass().getSimpleName()).append('[')
                    .append(view.getVisibility()).append(']');
            android.view.ViewParent parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }
        return result.toString();
    }
    private static Button findButton(View view, String text) {
        // Empty-state explanatory text can repeat a dock button's accessible name.
        return (Button) find(view, text, Button.class);
    }
    private static View find(View view, String text) {
        return find(view, text, View.class);
    }
    private static View find(View view, String text, Class<?> type) {
        if (type.isInstance(view)) {
            if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return view;
            if (view.getContentDescription() != null && text.contentEquals(view.getContentDescription())) return view;
        }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            View match = find(((ViewGroup) view).getChildAt(i), text, type); if (match != null) return match;
        }
        return null;
    }
    private static View findType(View view, Class<?> type) {
        if (type.isInstance(view)) return view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            View result = findType(((ViewGroup) view).getChildAt(i), type);
            if (result != null) return result;
        }
        return null;
    }
    private static void checkText(View view) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            if (text.getLayout() != null) {
                int available = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
                for (int line = 0; line < text.getLineCount(); line++) require(text.getLayout().getLineMax(line) <= available + 2,
                        "text fits: " + text.getText());
            }
        }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) checkText(((ViewGroup) view).getChildAt(i));
    }
    private static void image(Instrumentation test, String label) throws Exception {
        // A drawn frame can still belong to a dialog/window transition. Capture its settled state.
        test.waitForIdleSync();
        android.os.SystemClock.sleep(350);
        java.util.concurrent.CountDownLatch drawn = new java.util.concurrent.CountDownLatch(1);
        test.runOnMainSync(() -> android.view.Choreographer.getInstance().postFrameCallback(first ->
                android.view.Choreographer.getInstance().postFrameCallback(second -> drawn.countDown())));
        require(drawn.await(3, java.util.concurrent.TimeUnit.SECONDS), "UI frame drawn before screenshot");
        Bitmap bitmap = test.getUiAutomation().takeScreenshot();
        if ("workspace-empty".equals(label)) {
            int light = 0, samples = 0;
            for (int y = bitmap.getHeight() / 5; y < bitmap.getHeight() * 4 / 5; y += 24) {
                for (int x = 24; x < bitmap.getWidth() - 24; x += 24) {
                    int color = bitmap.getPixel(x, y);
                    if (android.graphics.Color.red(color) > 235 && android.graphics.Color.green(color) > 235
                            && android.graphics.Color.blue(color) > 235) light++;
                    samples++;
                }
            }
            require(light > samples * .8, "Antigravity workspace has a predominantly light, quiet surface");
        }
        try (FileOutputStream output = new FileOutputStream(new File(test.getTargetContext().getExternalFilesDir(null), label + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
        } finally { bitmap.recycle(); }
    }
    private static void require(boolean valid, String message) { if (!valid) throw new AssertionError(message); }
}
