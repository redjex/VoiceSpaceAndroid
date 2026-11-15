package com.voicespace.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/** Exercises the shipped screen; it never launches an external provider or records audio. */
public final class DesignSmokeTest extends Instrumentation {
    private Bundle arguments;
    private int assertions;

    @Override public void onCreate(Bundle args) { super.onCreate(args); arguments = args; start(); }
    @Override public void onStart() {
        Bundle output = new Bundle();
        try {
            if ("true".equals(arguments.getString("speech_regression"))) {
                output.putString("stream", SpeechPipelineChecks.run());
                finish(Activity.RESULT_OK, output); return;
            }
            if ("true".equals(arguments.getString("redesign"))) {
                RedesignChecks.Result result = RedesignChecks.run(this);
                output.putString("stream", result.summary);
                finish(result.failed == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, output);
                return;
            }
            if ("true".equals(arguments.getString("playback"))) {
                output.putString("stream", PlaybackChecks.run(this));
                finish(Activity.RESULT_OK, output); return;
            }
            if ("true".equals(arguments.getString("install_models"))) {
                SpeechModels models = new SpeechModels(getTargetContext());
                final long[] last = {-1};
                models.download((done, total) -> {
                    long percent = done * 100 / total;
                    if (percent / 10 != last[0]) {
                        last[0] = percent / 10;
                        Bundle update = new Bundle(); update.putString("stream", "Models " + percent + "%\n"); sendStatus(0, update);
                    }
                });
                if (!models.ready()) throw new AssertionError("Installed models not ready");
                output.putString("stream", "PASS actual HTTPS model download + SHA-256 + installation: " + models.totalBytes() + " bytes\n");
                finish(Activity.RESULT_OK, output); return;
            }
            if ("true".equals(arguments.getString("engine_models"))) {
                SpeechModels models = new SpeechModels(getTargetContext());
                if (!models.ready()) throw new AssertionError("Models must be installed first");
                String path = arguments.getString("audio_path");
                if (path == null) path = new File(getTargetContext().getExternalFilesDir(null), "podcast-clip.wav").getAbsolutePath();
                if (!new File(path).isFile()) throw new AssertionError("Missing audio fixture: " + path + "; push a WAV or supply -e audio_path PATH");
                RecordingStore.Entry entry = new RecordingStore.Entry(); entry.audioPath = path;
                long started = SystemClock.elapsedRealtime();
                TranscriptionPipeline.process(entry, models.directory, text -> {
                    Bundle update = new Bundle(); update.putString("stream", text + "\n"); sendStatus(0, update);
                });
                if (!"completed".equals(entry.status) || entry.segments.isEmpty()) throw new AssertionError("Pipeline state: " + entry.status);
                double elapsed = (SystemClock.elapsedRealtime() - started) / 1000.0;
                org.json.JSONArray rows = new org.json.JSONArray();
                for (RecordingStore.Segment segment : entry.segments) {
                    if (segment.startMs < 0 || segment.endMs <= segment.startMs) throw new AssertionError("Invalid segment timestamps");
                    rows.put(new org.json.JSONObject().put("start", segment.startMs / 1000.0)
                            .put("end", segment.endMs / 1000.0).put("speaker", String.valueOf(segment.speaker)).put("text", segment.text));
                }
                org.json.JSONObject report = new org.json.JSONObject().put("source", path).put("elapsed_seconds", elapsed)
                        .put("speaker_count", entry.speakerCount).put("segments", rows)
                        .put("quality_note", "Real local inference; accuracy requires a human reference; timestamps are emission estimates.");
                File destination = new File(getTargetContext().getExternalFilesDir(null), "podcast-inference-report.json");
                try (FileOutputStream stream = new FileOutputStream(destination)) {
                    stream.write(report.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                StringBuilder result = new StringBuilder("PASS real compact Android inference; seconds=" + elapsed + "; estimated speakers=" + entry.speakerCount + "; report=" + destination + "\n");
                for (RecordingStore.Segment segment : entry.segments) result.append(segment.startMs).append("–").append(segment.endMs)
                        .append(" [").append(segment.speaker).append("] ").append(segment.text).append('\n');
                output.putString("stream", result.toString()); finish(Activity.RESULT_OK, output); return;
            }
            if ("true".equals(arguments.getString("workspace"))) {
                output.putString("stream", "\n" + WorkspaceChecks.run(this) + "\n");
                finish(Activity.RESULT_OK, output); return;
            }
            if ("true".equals(arguments.getString("onboarding"))) {
                testOnboarding();
                output.putString("stream", "\nPASS onboarding: " + assertions + " checks; three pages, back, skip, completion, screenshots.\n");
                finish(Activity.RESULT_OK, output);
                return;
            }
            getTargetContext().getSharedPreferences("onboarding", 0).edit().putBoolean("complete", true).commit();
            if ("true".equals(arguments.getString("auth"))) {
                AuthClient client = new AuthClient(getTargetContext());
                org.json.JSONObject original = client.load();
                try {
                    String secret = AuthClient.random();
                    client.save(new org.json.JSONObject().put("token", secret));
                    check(secret.equals(client.load().getString("token")), "Keystore encrypted session round-trip");
                    String persisted = getTargetContext().getSharedPreferences("auth", 0).getString("state", "");
                    check(!persisted.contains(secret), "session token not stored in plaintext");
                } finally {
                    if (original.length() == 0) client.clear(); else client.save(original);
                }
                check("ok".equals(client.request("/health", null, null).getString("status")), "Android reaches actual local auth server");
                org.json.JSONObject providers = client.request("/auth/providers", null, null);
                check(!providers.getBoolean("google") && !providers.getBoolean("telegram"), "unconfigured providers explicitly unavailable");
            }
            android.os.ParcelFileDescriptor video = null;
            if ("true".equals(arguments.getString("video"))) {
                video = getUiAutomation().executeShellCommand("screenrecord --time-limit 12 --bit-rate 4000000 /sdcard/voicespace-entrance-final.mp4");
                // Deliberate recording lead-in, so encoder initialization cannot miss the launch.
                SystemClock.sleep(1200);
            }
            Activity activity = startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                    .putExtra("show_login", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            if ("true".equals(arguments.getString("fallback"))) {
                runOnMainSync(() -> {
                    try {
                        GlowBackgroundView view = findBackground(activity.getWindow().getDecorView());
                        java.lang.reflect.Field field = GlowBackgroundView.class.getDeclaredField("aurora");
                        field.setAccessible(true);
                        field.set(view, null);
                        view.invalidate();
                    } catch (Exception failure) { throw new AssertionError(failure); }
                });
            }
            waitForIdleSync();
            SystemClock.sleep(200);
            Bitmap entrance = getUiAutomation().takeScreenshot();
            writeImage(entrance, "entrance");
            waitForButtons(activity);
            runOnMainSync(() -> {
                Button google = activity.findViewById(R.id.google_sign_in);
                Button telegram = activity.findViewById(R.id.telegram_sign_in);
                check(google != null && telegram != null, "exactly two provider controls exist");
                check(google.getText().toString().equals("Войти через Google"), "Google label");
                check(telegram.getText().toString().equals("Войти через Telegram"), "Telegram label");
                check(google.getWidth() == telegram.getWidth(), "equal button widths");
                check(google.getCompoundDrawablesRelative()[0] != null, "Google asset exists");
                check(telegram.getCompoundDrawablesRelative()[0] != null, "Telegram asset exists");
                check(google.getCompoundPaddingLeft() == google.getCompoundPaddingRight(), "Google label centered with balanced icon space");
                check(telegram.getCompoundPaddingLeft() == telegram.getCompoundPaddingRight(), "Telegram label centered with balanced icon space");
                check("android.widget.Button".contentEquals(google.createAccessibilityNodeInfo().getClassName()), "native accessibility role");
                check(google.isFocusable() && telegram.isFocusable(), "keyboard focusable");
                float density = activity.getResources().getDisplayMetrics().density;
                check(google.getHeight() >= 48 * density && telegram.getHeight() >= 48 * density, "48dp touch target");
                check(telegram.getTop() - google.getBottom() >= 12 * density - 1, "12dp separation");
                assertTextFits(google); assertTextFits(telegram);
                Rect visible = new Rect();
                check(google.getGlobalVisibleRect(visible) && visible.width() == google.getWidth(), "button fits screen width");
                TextView title = activity.findViewById(R.id.brand_name);
                check(title.getText().toString().equals("VoiceSpace"), "single brand heading");
                google.performClick();
            });
            waitForIdleSync();
            SystemClock.sleep(200);
            checkDialog("Google");
            dismissDialog();
            waitForIdleSync();
            waitForButtons(activity);
            runOnMainSync(() -> ((Button) activity.findViewById(R.id.telegram_sign_in)).performClick());
            waitForIdleSync();
            SystemClock.sleep(200);
            checkDialog("Telegram");
            dismissDialog();
            waitForIdleSync();
            SystemClock.sleep(2800);
            Bitmap settled = getUiAutomation().takeScreenshot();
            writeImage(settled, "settled");
            runOnMainSync(() -> {
                try {
                    GlowBackgroundView view = findBackground(activity.getWindow().getDecorView());
                    java.lang.reflect.Field field = GlowBackgroundView.class.getDeclaredField("motion");
                    field.setAccessible(true);
                    android.animation.ValueAnimator motion = (android.animation.ValueAnimator) field.get(view);
                    callActivityOnPause(activity);
                    check(motion.isPaused() || !motion.isStarted(), "animation pauses with host Activity");
                    callActivityOnResume(activity);
                } catch (Exception failure) { throw new AssertionError(failure); }
            });
            boolean reduced = "true".equals(arguments.getString("reduced"));
            if (!reduced) {
                int changes = 0;
                for (int y = settled.getHeight() * 4 / 5; y < settled.getHeight() - 100; y += 30)
                    for (int x = 30; x < settled.getWidth() - 30; x += 30)
                        if (settled.getPixel(x, y) != entrance.getPixel(x, y)) changes++;
                check(changes > 20, "entrance changes bottom glow: " + changes + " samples");
            } else {
                SystemClock.sleep(450);
                Bitmap still = getUiAutomation().takeScreenshot();
                int changes = 0;
                for (int y = settled.getHeight() * 4 / 5; y < settled.getHeight() - 100; y += 30)
                    for (int x = 30; x < settled.getWidth() - 30; x += 30)
                        if (settled.getPixel(x, y) != still.getPixel(x, y)) changes++;
                check(changes == 0, "reduced motion is static: " + changes + " changed samples");
                still.recycle();
            }
            output.putString("stream", "\nPASS " + arguments.getString("label", "default") + ": " + assertions
                    + " checks; real provider buttons, labels, touch targets, text bounds, honest auth dialogs, screenshots.\n"
                    + "Screenshots: " + getTargetContext().getExternalFilesDir(null) + "\n");
            if (video != null) {
                try (java.io.InputStream stream = new android.os.ParcelFileDescriptor.AutoCloseInputStream(video)) {
                    byte[] buffer = new byte[1024];
                    while (stream.read(buffer) != -1) { /* Wait for screenrecord completion, no polling. */ }
                }
            }
            entrance.recycle(); settled.recycle();
            finish(Activity.RESULT_OK, output);
        } catch (Throwable error) {
            try { writeImage(getUiAutomation().takeScreenshot(), "failure"); } catch (Exception ignored) { }
            output.putString("stream", "\nFAIL: " + error + "\n");
            finish(Activity.RESULT_CANCELED, output);
        }
    }

    private void assertTextFits(TextView view) {
        check(view.getLayout() != null, "label has layout");
        for (int i = 0; i < view.getLineCount(); i++) check(view.getLayout().getEllipsisCount(i) == 0, "no ellipsized label");
        check(view.getLayout().getHeight() <= view.getHeight() - view.getCompoundPaddingTop() - view.getCompoundPaddingBottom(), "label fits button height");
    }
    private void testOnboarding() throws Exception {
        getTargetContext().getSharedPreferences("onboarding", 0).edit().putBoolean("complete", false).commit();
        Activity activity = startActivitySync(new Intent(getTargetContext(), OnboardingActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        waitForIdleSync();
        for (int page = 0; page < 3; page++) {
            final int current = page;
            runOnMainSync(() -> {
                TextView heading = activity.findViewById(R.id.onboarding_title);
                check(heading.getText().length() > 0, "page heading exists");
                check(((android.widget.ImageView) activity.findViewById(R.id.onboarding_art)).getDrawable() != null, "downloaded 3D art exists");
                Button next = activity.findViewById(R.id.onboarding_next);
                check(next.getHeight() >= 48 * activity.getResources().getDisplayMetrics().density, "next accessible touch target");
                check(next.getText().toString().equals(current == 2 ? "Начать" : "Далее"), "page CTA");
                assertTextFits(next);
                assertTextFits(heading);
                assertTextFits(activity.findViewById(R.id.onboarding_description));
                Rect nextBounds = new Rect();
                check(next.getGlobalVisibleRect(nextBounds) && nextBounds.height() == next.getHeight(), "navigation fully visible above system inset");
                if (activity.getResources().getConfiguration().fontScale <= 1.3f) {
                    TextView body = activity.findViewById(R.id.onboarding_description);
                    int[] bodyPosition = new int[2];
                    body.getLocationOnScreen(bodyPosition);
                    int gap = nextBounds.top - bodyPosition[1] - body.getHeight();
                    check(gap >= 0 && gap <= 32 * activity.getResources().getDisplayMetrics().density,
                            "copy-to-navigation gap bounded to 32dp, actual px: " + gap);
                }
            });
            SystemClock.sleep(300);
            writeImage(getUiAutomation().takeScreenshot(), "page-" + (page + 1));
            if (page < 2) { runOnMainSync(() -> activity.findViewById(R.id.onboarding_next).performClick()); waitForIdleSync(); }
        }
        runOnMainSync(() -> activity.findViewById(R.id.onboarding_back).performClick());
        waitForIdleSync();
        runOnMainSync(() -> check(((TextView) activity.findViewById(R.id.onboarding_title)).getText().toString().equals("Бесплатно"), "back returns to second page"));
        runOnMainSync(() -> activity.findViewById(R.id.onboarding_next).performClick());
        runOnMainSync(() -> activity.findViewById(R.id.onboarding_next).performClick());
        waitForIdleSync();
        check(getTargetContext().getSharedPreferences("onboarding", 0).getBoolean("complete", false), "completion persisted");
        Activity skip = startActivitySync(new Intent(getTargetContext(), OnboardingActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        waitForIdleSync();
        runOnMainSync(() -> skip.findViewById(R.id.onboarding_skip).performClick());
        waitForIdleSync();
        check(skip.isFinishing(), "skip exits introduction");
        if ("true".equals(arguments.getString("preview"))) {
            getTargetContext().getSharedPreferences("onboarding", 0).edit().putBoolean("complete", false).commit();
        }
    }
    private void waitForButtons(Activity activity) {
        boolean[] enabled = {false};
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (!enabled[0] && SystemClock.uptimeMillis() < deadline) {
            runOnMainSync(() -> enabled[0] = activity.findViewById(R.id.google_sign_in).isEnabled()
                    && activity.findViewById(R.id.telegram_sign_in).isEnabled());
            if (!enabled[0]) SystemClock.sleep(50);
        }
        check(enabled[0], "provider buttons ready after asynchronous session restore");
    }
    private GlowBackgroundView findBackground(View root) {
        if (root instanceof GlowBackgroundView) return (GlowBackgroundView) root;
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup parent = (android.view.ViewGroup) root;
            for (int i = 0; i < parent.getChildCount(); i++) {
                GlowBackgroundView found = findBackground(parent.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
    private void checkDialog(String provider) {
        AccessibilityNodeInfo window = getUiAutomation().getRootInActiveWindow();
        long deadline = SystemClock.uptimeMillis() + 10000;
        while ((window == null || window.findAccessibilityNodeInfosByText("Вход ещё не подключён").isEmpty())
                && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(50);
            window = getUiAutomation().getRootInActiveWindow();
        }
        check(window != null && !window.findAccessibilityNodeInfosByText("Вход ещё не подключён").isEmpty(), "honest auth state");
        List<AccessibilityNodeInfo> messages = window.findAccessibilityNodeInfosByText("Сейчас вход не выполняется.");
        check(!messages.isEmpty() && messages.get(0).getText().toString().contains(provider), "provider-specific disclosure");
    }
    private void dismissDialog() {
        AccessibilityNodeInfo window = getUiAutomation().getRootInActiveWindow();
        for (AccessibilityNodeInfo node : window.findAccessibilityNodeInfosByText("Понятно")) {
            if (node.isClickable()) { node.performAction(AccessibilityNodeInfo.ACTION_CLICK); return; }
        }
        throw new AssertionError("Dismiss button missing");
    }
    private void writeImage(Bitmap image, String name) throws Exception {
        File path = new File(getTargetContext().getExternalFilesDir(null), arguments.getString("label", "default") + "-" + name + ".png");
        try (FileOutputStream stream = new FileOutputStream(path)) { image.compress(Bitmap.CompressFormat.PNG, 100, stream); }
    }
    private void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }
}
