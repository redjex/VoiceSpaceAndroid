package com.voicespace.app;

import android.Manifest;
import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowInsets;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Authenticated, local-first recording workspace. No microphone use before a user tap. */
public final class RecordingsActivity extends Activity implements RecordingsView.Actions {
    private static final int MICROPHONE = 41, IMPORT = 42;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // Process-wide serial ownership: rotation cannot start a second native job over the first.
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static volatile boolean speechWorkerRunning;
    private AuthController auth;
    private boolean localMode;
    private RecordingStore store;
    private RecordingsView workspace;
    private PcmRecorder recorder;
    private RecordingStore.Entry active;
    private android.media.MediaPlayer player;
    private String playingId;
    private boolean importing;
    private SpeechModels speechModels;
    private java.util.concurrent.Future<?> job;
    private AlertDialog progressDialog;
    private TextView progressText;
    private android.widget.ProgressBar modelProgress;
    private boolean working;
    private volatile Thread jobThread;
    private volatile boolean cancelRequested;
    private java.util.List<RecordingStore.Entry> entries = new java.util.ArrayList<>();
    private final Runnable meter = new Runnable() {
        @Override public void run() {
            if (recorder == null) return;
            if (!recorder.isRecording()) { finishRecording(); return; }
            render(); handler.postDelayed(this, 250);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        getWindow().setStatusBarColor(0xFFFFFFFF);
        getWindow().setNavigationBarColor(0xFFFFFFFF);
        TextView loading = new TextView(this);
        loading.setText("Открываем записи…"); loading.setGravity(android.view.Gravity.CENTER);
        loading.setTextColor(0xFF656970); loading.setBackgroundColor(0xFFFFFFFF);
        setContentView(loading);
        if (android.os.Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> {
                    if (workspace == null || !workspace.navigateBack()) finish();
                });
        localMode = getIntent().getBooleanExtra("local_mode", false);
        if (localMode) {
            openWorkspace("device", "Без аккаунта · только на устройстве");
            return;
        }
        auth = new AuthController(new AuthClient(this), new AuthController.Listener() {
            @Override public void openBrowser(String url) { }
            @Override public void busy(boolean busy) { }
            @Override public void waiting() { returnToLogin(); }
            @Override public void signedIn(org.json.JSONObject user) {
                if (workspace != null) return;
                String id = user.optString("id");
                if (id.isEmpty()) { returnToLogin(); return; }
                openWorkspace(id, user.optString("name", ""));
            }
            @Override public void signedOut() { returnToLogin(); }
            @Override public void error(String code) {
                if ("unauthorized".equals(code)) { returnToLogin(); return; }
                new MaterialAlertDialogBuilder(RecordingsActivity.this).setTitle("Не удалось открыть аккаунт")
                        .setMessage("Проверьте подключение и попробуйте ещё раз.")
                        .setPositiveButton("Повторить", (dialog, which) -> auth.restore())
                        .setNegativeButton("Закрыть", (dialog, which) -> finish()).show();
            }
        });
    }
    private void openWorkspace(String owner, String name) {
        store = new RecordingStore(this, owner, localMode);
        if (!speechWorkerRunning) store.recoverInterrupted();
        entries = store.list();
        workspace = new RecordingsView(this, name, this);
        workspace.setLocalMode(localMode);
        speechModels = new SpeechModels(this);
        workspace.setModelsReady(speechModels.ready());
        workspace.setModelStatus(speechModels.storageSummary());
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            workspace.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        } else workspace.setFitsSystemWindows(true);
        setContentView(workspace); render();
    }
    private void returnToLogin() {
        startActivity(new Intent(this, MainActivity.class).putExtra("show_login", true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); finish();
    }
    private void render() {
        if (workspace != null) workspace.render(entries, recorder != null,
                recorder == null ? 0 : recorder.elapsedMs(), recorder == null ? 0 : recorder.amplitude());
    }
    @Override public void record() {
        if (importing || working) return;
        if (recorder != null) { finishRecording(); return; }
        releasePlayer();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MICROPHONE); return;
        }
        startRecording();
    }
    private void startRecording() {
        if (store == null || recorder != null) return;
        active = store.create("Новая запись", ".wav");
        active.status = "recording";
        recorder = new PcmRecorder();
        try {
            store.save(active);
            recorder.start(new File(active.audioPath));
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            render(); handler.post(meter);
        } catch (Exception error) {
            try { recorder.stop(); } catch (Exception ignored) { }
            new File(active.audioPath).delete(); recorder = null; active = null;
            message("Микрофон недоступен", "Проверьте разрешение на запись и закройте другие приложения, использующие микрофон.");
        }
    }
    private void finishRecording() {
        handler.removeCallbacks(meter);
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (recorder == null) return;
        RecordingStore.Entry saved = active;
        try {
            saved.durationMs = recorder.stop();
            saved.status = "saved";
            store.save(saved);
            entries = store.list();
        } catch (Exception error) {
            message("Сохранение прервано", "Аудиофайл оставлен на устройстве. При следующем открытии приложение попробует восстановить запись. Проверьте свободное место.");
        } finally { recorder = null; active = null; render(); }
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == MICROPHONE) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startRecording();
            else message("Нужен доступ к микрофону", "Разрешите запись в настройках приложения или импортируйте готовый аудиофайл.");
        }
    }
    @Override public void importAudio() {
        if (recorder != null || importing || working) return;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(pick, IMPORT);
    }
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != IMPORT || result != RESULT_OK || data == null || data.getData() == null || store == null) return;
        Uri uri = data.getData(); importing = true;
        workspace.setBusy(true);
        worker.execute(() -> {
            RecordingStore.Entry entry = store.create("Импортированная запись", ".audio");
            try {
                try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst()) entry.title = cursor.getString(0);
                }
                try (InputStream input = getContentResolver().openInputStream(uri);
                     FileOutputStream output = new FileOutputStream(entry.audioPath)) {
                    if (input == null) throw new IllegalArgumentException("No audio stream");
                    byte[] buffer = new byte[65536]; long total = 0; int count;
                    while ((count = input.read(buffer)) != -1) {
                        total += count;
                        if (total > 256L * 1024 * 1024 || Thread.currentThread().isInterrupted()) throw new IllegalArgumentException("Audio too large");
                        output.write(buffer, 0, count);
                    }
                }
                MediaMetadataRetriever metadata = new MediaMetadataRetriever();
                try {
                    metadata.setDataSource(entry.audioPath);
                    entry.durationMs = Long.parseLong(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                    if (entry.durationMs <= 0 || entry.durationMs > 3600000) throw new IllegalArgumentException("Unsupported duration");
                } finally { metadata.release(); }
                store.save(entry);
                java.util.List<RecordingStore.Entry> updated = store.list();
                handler.post(() -> { importing = false; entries = updated; if (!isDestroyed()) { workspace.setBusy(false); render(); workspace.showTranscript(entry); } });
            } catch (Exception error) {
                new File(entry.audioPath).delete();
                handler.post(() -> { importing = false; if (!isDestroyed()) {
                    workspace.setBusy(false);
                    message("Не удалось импортировать аудио",
                        "Не удалось прочитать или сохранить файл. Проверьте доступ к файлу и свободное место. Ограничения импорта: до 1 часа и 256 МБ.");
                } });
            }
        });
    }
    @Override public void signOut() {
        if (localMode) {
            message("Локальный режим", "Вход в аккаунт не требуется. Записи хранятся только на этом устройстве, отдельно от аккаунтов, и не отправляются на сервер. Интернет нужен для скачивания моделей. Удаление приложения удалит эти записи.");
            return;
        }
        if (working || importing) { message("Идёт обработка", "Дождитесь завершения или отмените текущую операцию."); return; }
        if (recorder != null) finishRecording();
        new MaterialAlertDialogBuilder(this).setTitle("Выйти из аккаунта?")
                .setMessage("Записи останутся на этом устройстве и будут доступны после входа в тот же аккаунт.")
                .setPositiveButton("Выйти", (dialog, which) -> auth.logout()).setNegativeButton("Отмена", null).show();
    }
    @Override public void openRecording(String id) {
        if (recorder != null) return;
        releasePlayer();
        for (RecordingStore.Entry entry : store.list()) if (entry.id.equals(id)) { workspace.showTranscript(entry); return; }
    }
    @Override public void leaveTranscript() { releasePlayer(); }
    @Override public void playRecording(String id, long positionMs) {
        if (recorder != null) return;
        for (RecordingStore.Entry entry : store.list()) if (entry.id.equals(id)) {
            if (player != null && id.equals(playingId) && positionMs == 0) { releasePlayer(); return; }
            releasePlayer();
            try {
                player = new android.media.MediaPlayer(); playingId = id;
                player.setAudioAttributes(new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());
                player.setDataSource(entry.audioPath);
                player.setOnPreparedListener(ready -> {
                    if (ready != player) return;
                    ready.seekTo((int) Math.max(0, Math.min(positionMs, entry.durationMs)));
                    ready.start();
                    if (workspace != null) workspace.setPlayback(true);
                });
                player.setOnCompletionListener(done -> { if (done == player) releasePlayer(); });
                player.setOnErrorListener((failed, what, extra) -> {
                    releasePlayer(); message("Не удалось воспроизвести", "Формат аудио не поддерживается устройством."); return true;
                });
                player.prepareAsync();
            } catch (Exception error) { releasePlayer(); message("Не удалось воспроизвести", "Проверьте, что аудиофайл доступен."); }
            return;
        }
    }
    private void releasePlayer() {
        if (player != null) { player.release(); player = null; }
        playingId = null;
        if (workspace != null) workspace.setPlayback(false);
    }
    @Override public void transcribe(String id) {
        if (recorder != null || importing || working) return;
        if (!speechModels.ready()) { models(); return; }
        RecordingStore.Entry selected = null;
        for (RecordingStore.Entry entry : entries) if (entry.id.equals(id)) { selected = entry; break; }
        if (selected == null) return;
        if (selected.durationMs > 600000) { message("Запись длиннее 10 минут", "В первой версии локальная расшифровка поддерживает записи до 10 минут. Исходное аудио сохранено."); return; }
        RecordingStore.Entry entry = selected;
        showProgress("Обработка на устройстве", "Готовим модели…");
        job = submitSpeech(() -> {
            try {
                entry.status = "processing"; store.save(entry);
                TranscriptionPipeline.process(entry, speechModels.directory, this::updateProgress);
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                store.save(entry);
                java.util.List<RecordingStore.Entry> updated = store.list();
                handler.post(() -> {
                    closeProgress(); entries = updated;
                    if (!isDestroyed()) { workspace.setBusy(false); render(); workspace.showTranscript(entry); }
                });
            } catch (Exception | OutOfMemoryError error) {
                entry.status = "failed";
                try { store.save(entry); } catch (Exception ignored) { }
                handler.post(() -> {
                    closeProgress();
                    if (!isDestroyed()) {
                        workspace.setBusy(false);
                        entries = store.list();
                        render();
                        workspace.showTranscript(entry);
                        message(cancelRequested ? "Расшифровка отменена" : "Расшифровка не завершена",
                                cancelRequested ? "Аудио сохранено. Вы можете запустить расшифровку снова."
                                        : "Аудио сохранено. Попробуйте более короткую запись и закройте другие приложения. Моделям требуется много памяти; точность и скорость зависят от устройства.");
                    }
                });
            }
        });
    }
    @Override public void models() {
        if (speechModels == null) return;
        if (speechModels.ready()) {
            new MaterialAlertDialogBuilder(this).setTitle("Модели готовы")
                    .setItems(new String[]{"О моделях", "Проверить файлы", "Лицензии"}, (dialog, which) -> {
                        if (which == 0) message("Распознавание на устройстве", "GigaAM v3 E2E · русская речь\nNemotron-3 · до 8 спикеров (оценка)\n\nАудио не отправляется. Таймкоды приблизительные. Выберите запись и нажмите «Распознать».");
                        else if (which == 1) { if (!working && !importing) downloadModels(); }
                        else showLicenses();
                    })
                    .setPositiveButton("Закрыть", null).show(); return;
        }
        if (working || importing || recorder != null) return;
        new MaterialAlertDialogBuilder(this).setTitle("Включить расшифровку")
                .setMessage("Русская речь и спикеры — на устройстве. Аудио не отправляется.\n\n"
                        + "Скачать: " + SpeechModels.mb(speechModels.remainingBytes())
                        + ". Дополнительно нужно 101 МБ свободного места.\nЗагрузка с Hugging Face; прерванную можно продолжить.")
                .setPositiveButton(speechModels.remainingBytes() < speechModels.totalBytes() ? "Продолжить загрузку" : "Скачать · " + SpeechModels.mb(speechModels.totalBytes()), (dialog, which) -> downloadModels())
                .setNeutralButton("Лицензии", (dialog, which) -> showLicenses())
                .setNegativeButton("Позже", null).show();
    }
    private void downloadModels() {
        showProgress("Загрузка моделей", "Подключаемся к Hugging Face…");
        if (modelProgress != null) { modelProgress.setIndeterminate(false); modelProgress.setMax(100); }
        job = submitSpeech(() -> {
            try {
                long[] last = {0};
                speechModels.download((completed, total) -> {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (now - last[0] > 250 || completed == total) {
                        last[0] = now;
                        updateProgress(String.format(java.util.Locale.ROOT, "%d / %d МБ · %d%%", completed / 1000000, total / 1000000, completed * 100 / total));
                        handler.post(() -> {
                            if (modelProgress != null) modelProgress.setProgress((int) (completed * 100 / total));
                        });
                    }
                });
                handler.post(() -> {
                    closeProgress();
                    if (!isDestroyed()) { workspace.setBusy(false); workspace.setModelsReady(true); workspace.setModelStatus(speechModels.storageSummary()); render(); message("Модели загружены", "Теперь откройте запись и нажмите «Распознать»."); }
                });
            } catch (Exception error) {
                handler.post(() -> {
                    closeProgress();
                    if (!isDestroyed()) {
                        workspace.setBusy(false);
                        workspace.setModelStatus(speechModels.storageSummary());
                        message(cancelRequested ? "Загрузка приостановлена" : "Загрузка не завершена",
                                cancelRequested ? "Скачанная часть сохранена. Продолжите загрузку с главного экрана."
                                        : error.getMessage() == null ? "Не удалось скачать модели. Проверьте подключение и повторите." : error.getMessage());
                    }
                });
            }
        });
    }
    private void showProgress(String title, String initial) {
        working = true; cancelRequested = false; releasePlayer(); workspace.setBusy(true);
        android.widget.LinearLayout content = new android.widget.LinearLayout(this);
        content.setOrientation(android.widget.LinearLayout.VERTICAL);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        modelProgress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        modelProgress.setIndeterminate(true);
        modelProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF202124));
        modelProgress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFF202124));
        content.addView(modelProgress, new android.widget.LinearLayout.LayoutParams(-1, Math.round(6 * getResources().getDisplayMetrics().density)));
        progressText = new TextView(this); progressText.setText(initial); progressText.setPadding(0, padding, 0, 0);
        content.addView(progressText);
        progressDialog = new MaterialAlertDialogBuilder(this).setTitle(title).setView(content)
                .setCancelable(false).setNegativeButton("Отменить", null).create();
        progressDialog.show();
        progressDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(view -> {
            progressText.setText("Отменяем операцию… Текущий расчёт может занять некоторое время.");
            progressDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            cancelJob();
        });
    }
    private java.util.concurrent.Future<?> submitSpeech(Runnable task) {
        return worker.submit(() -> {
            speechWorkerRunning = true;
            jobThread = Thread.currentThread();
            if (cancelRequested) jobThread.interrupt();
            try { task.run(); }
            finally { jobThread = null; speechWorkerRunning = false; Thread.interrupted(); }
        });
    }
    private void cancelJob() {
        cancelRequested = true;
        Thread running = jobThread; if (running != null) running.interrupt();
    }
    private void updateProgress(String text) {
        handler.post(() -> { if (!cancelRequested && !isDestroyed() && progressText != null) progressText.setText(text); });
    }
    private void closeProgress() {
        working = false;
        if (progressDialog != null) { progressDialog.dismiss(); progressDialog = null; }
        progressText = null;
        modelProgress = null;
    }
    private void showLicenses() {
        try {
            String[] names = {"gigaam-MIT.txt", "nemotron-OpenMDW-1.1.txt", "onnxruntime-MIT.txt", "Apache-2.0.txt"};
            StringBuilder text = new StringBuilder();
            for (String name : names) {
                try (InputStream input = getAssets().open("licenses/" + name)) {
                    java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[4096]; int count;
                    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    text.append(new String(output.toByteArray(), java.nio.charset.StandardCharsets.UTF_8)).append("\n\n");
                }
            }
            message("Лицензии моделей и runtime", text.toString());
        } catch (Exception error) { message("Лицензии", "GigaAM: MIT · github.com/salute-developers/GigaAM\nNemotron: OpenMDW-1.1 · openmdw.ai/license/1-1/\nONNX Runtime: MIT · github.com/microsoft/onnxruntime"); }
    }
    private void message(String title, String message) {
        if (!isFinishing() && !isDestroyed()) new MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message).setPositiveButton("Понятно", null).show();
    }
    @Override protected void onResume() {
        super.onResume();
        if (localMode) return;
        if (BuildConfig.AUTH_BASE_URL.isEmpty()) { returnToLogin(); return; }
        if (auth != null && workspace == null) auth.resume();
    }
    @Override protected void onPause() {
        if (recorder != null) finishRecording();
        releasePlayer();
        if (auth != null) auth.pause();
        super.onPause();
    }
    @Override protected void onDestroy() {
        handler.removeCallbacks(meter);
        closeProgress();
        cancelJob();
        if (auth != null) auth.destroy(); super.onDestroy();
    }
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (workspace == null || !workspace.navigateBack()) super.onBackPressed();
    }
}
