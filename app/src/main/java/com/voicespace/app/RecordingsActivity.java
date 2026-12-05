package com.voicespace.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.Context;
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
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Authenticated, local-first recording workspace. No microphone use before a user tap. */
public final class RecordingsActivity extends Activity implements RecordingsView.Actions, AppLanguage.Listener, AppTheme.Listener {
    private static final int MICROPHONE = 41, IMPORT = 42, NOTIFICATIONS = 43, EXPORT = 44;
    private boolean overlayAsked;
    private String exportText;
    private final RecordingService.Host serviceHost = new RecordingService.Host() {
        @Override public boolean recording() { return recorder != null; }
        @Override public long elapsedMs() { return recorder == null ? 0 : recorder.elapsedMs(); }
        @Override public void stop() { finishRecording(); }
    };
    private final Handler handler = new Handler(Looper.getMainLooper());
    // Process-wide serial ownership: rotation cannot start a second native job over the first.
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static volatile boolean speechWorkerRunning;
    private AuthClient authClient;
    private AuthController auth;
    private CloudSync cloudSync;
    private String syncUserId, syncToken;
    private boolean localMode;
    private RecordingStore store;
    private RecordingsView workspace;
    private PcmRecorder recorder;
    private LiveTranscriber live;
    private RecordingStore.Entry liveEntry;
    private boolean liveFailed;
    private RecordingStore.Entry active;
    private android.media.MediaPlayer player;
    private String playingId;
    private boolean importing;
    private SpeechModels speechModels;
    private java.util.concurrent.Future<?> job;
    private boolean working, signingOut;
    private int downloadPercent;
    private volatile Thread jobThread;
    private volatile boolean cancelRequested;
    private java.util.List<RecordingStore.Entry> entries = new java.util.ArrayList<>();
    private long lastAutosaveMs;
    private final Runnable meter = new Runnable() {
        @Override public void run() {
            if (recorder == null) return;
            if (!recorder.isRecording()) { finishRecording(); return; }
            long elapsed = recorder.elapsedMs();
            if (active != null && elapsed - lastAutosaveMs >= 5000) {
                active.durationMs = elapsed;
                lastAutosaveMs = elapsed;
                try { store.save(active); } catch (Exception ignored) { }
            }
            if (workspace != null) workspace.updateElapsed(elapsed);
            handler.postDelayed(this, 250);
        }
    };

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppTheme.wrap(AppLanguage.wrap(base)));
    }

    @Override public void onAppLanguageChanged() {
        if (workspace != null) {
            syncModelMeta();
            workspace.refreshLanguage();
            render();
        }
    }

    @Override public void onAppThemeChanged() {
        setTheme(AppTheme.style());
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(AppTheme.BG));
        if (workspace != null) workspace.refreshTheme();
    }

    @Override public void onCreate(Bundle state) {
        AppTheme.load(this); setTheme(AppTheme.style());
        super.onCreate(state);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(AppTheme.BG));
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        getWindow().setStatusBarColor(AppTheme.BG);
        getWindow().setNavigationBarColor(AppTheme.BG);
        if (android.os.Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> {
                    if (workspace == null || !workspace.navigateBack()) finish();
                });
        authClient = new AuthClient(this);
        cloudSync = new CloudSync(this);
        org.json.JSONObject localState = AuthController.loadLocal(authClient);
        boolean hasToken = AuthController.hasToken(localState);
        org.json.JSONObject cachedUser = AuthController.cachedUser(localState);
        syncToken = hasToken ? localState.optString("token", null) : null;
        syncUserId = cachedUser != null ? cachedUser.optString("id", null) : null;
        localMode = !hasToken;
        String displayName = localMode ? getString(R.string.op_local_account)
                : cachedUser != null ? cachedUser.optString("name", "") : "";
        String avatarUrl = !localMode && cachedUser != null && !cachedUser.isNull("avatarUrl")
                ? cachedUser.optString("avatarUrl", null) : null;
        openWorkspace(displayName, avatarUrl);
        auth = new AuthController(authClient, new AuthController.Listener() {
            @Override public void openBrowser(String url) { }
            @Override public void busy(boolean busy) { }
            @Override public void waiting() { }
            @Override public void signedIn(org.json.JSONObject user) {
                localMode = false;
                syncUserId = user.optString("id", null);
                org.json.JSONObject latest = AuthController.loadLocal(authClient);
                syncToken = AuthController.hasToken(latest) ? latest.optString("token", null) : null;
                if (workspace != null) {
                    String avatar = user.isNull("avatarUrl") ? null : user.optString("avatarUrl", null);
                    workspace.setAccount(user.optString("name", ""), avatar, false);
                }
                triggerSync();
            }
            @Override public void signedOut() {
                localMode = true;
                syncUserId = null; syncToken = null;
                if (cloudSync != null) cloudSync.cancel();
                if (signingOut) {
                    signingOut = false;
                    getSharedPreferences("onboarding", MODE_PRIVATE).edit().putBoolean("signed_out", true).apply();
                    Intent login = new Intent(RecordingsActivity.this, MainActivity.class)
                            .putExtra("show_login", true)
                            .putExtra("signed_out", true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(login);
                    finish();
                    return;
                }
                if (workspace != null) workspace.setAccount(getString(R.string.op_local_account), null, true);
            }
            @Override public void error(String code) { }
        });
        if (hasToken) {
            triggerSync();
            auth.syncInBackground();
        }
    }
    private void triggerSync() {
        if (cloudSync == null || store == null || localMode || syncUserId == null || syncToken == null) return;
        cloudSync.syncAsync(store, syncUserId, syncToken, () -> handler.post(() -> {
            if (isDestroyed() || isFinishing() || store == null) return;
            entries = store.list();
            render();
        }));
    }
    private void openWorkspace(String name, String avatarUrl) {
        store = new RecordingStore(this);
        entries = speechWorkerRunning ? store.list() : store.recoverInterrupted();
        workspace = new RecordingsView(this, name, this);
        workspace.setLocalMode(localMode);
        if (avatarUrl != null) workspace.setAccountAvatarUrl(avatarUrl);
        speechModels = new SpeechModels(this);
        workspace.setModelsReady(speechModels.ready());
        syncModelMeta();
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            workspace.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, 0, safe.right, 0);
                workspace.setSystemInsets(safe.top, safe.bottom);
                return insets;
            });
        } else workspace.setFitsSystemWindows(true);
        setContentView(workspace); render();
    }
    private void syncModelMeta() {
        if (workspace == null || speechModels == null) return;
        long total = speechModels.totalBytes(), remaining = speechModels.remainingBytes();
        workspace.setModelStatus(speechModels.storageSummary());
        workspace.setModelSizes(speechModels.localizedMb(total), speechModels.localizedMb(remaining), remaining < total && remaining > 0);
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
        if (!speechModels.ready()) { workspace.openModelsPage(null); return; }
        if (speechWorkerRunning) { message(getString(R.string.op_models_busy), getString(R.string.op_wait_processing)); return; }
        active = store.create(getString(R.string.op_new_recording), ".wav");
        active.status = "recording";
        lastAutosaveMs = 0;
        recorder = new PcmRecorder();
        try {
            store.save(active);
            recorder.start(new File(active.audioPath));
            startLive(active, recorder);
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            render(); handler.post(meter);
            if (RecordingService.enabled(this)) RecordingService.start(this, serviceHost);
        } catch (Exception error) {
            try { recorder.stop(); } catch (Exception ignored) { }
            new File(active.audioPath).delete(); recorder = null; active = null;
            message(getString(R.string.op_microphone_unavailable), getString(R.string.op_check_microphone));
        }
    }
    private void startLive(RecordingStore.Entry entry, PcmRecorder capture) {
        liveFailed = false;
        LiveTranscriber session = new LiveTranscriber(new File(entry.audioPath), capture::samplesAvailable);
        live = session;
        liveEntry = entry;
        workspace.showLive(entry, getString(R.string.op_live_loading));
        cancelRequested = false;
        job = submitSpeech(() -> {
            try {
                java.util.concurrent.atomic.AtomicReference<LiveTranscriber.Update> pending = new java.util.concurrent.atomic.AtomicReference<>();
                boolean[] speakerFailed = {false}; // UI-thread owned
                session.runLive(speechModels.directory, snapshot -> {
                    // Never queue a history of full snapshots if the UI is busy.
                    if (pending.getAndSet(snapshot) != null) return;
                    handler.post(() -> {
                        LiveTranscriber.Update latest = pending.getAndSet(null);
                        if (isDestroyed() || live != session) return;
                        entry.segments = latest.segments; entry.speakerCount = latest.speakers;
                        entry.durationMs = Math.max(entry.durationMs, capture.elapsedMs());
                        lastAutosaveMs = entry.durationMs;
                        speakerFailed[0] = latest.speakerFailed;
                        try { store.save(entry); }
                        catch (Exception error) { liveFailed = true; }
                        workspace.showLive(entry, latest.speakerFailed ? getString(R.string.op_live_text_only) : recorder != null
                                ? getString(R.string.op_live_running)
                                : getString(R.string.op_live_remaining));
                    });
                });
                handler.post(() -> {
                    if (isDestroyed() || live != session) return;
                    live = null; liveEntry = null; working = false; releaseService();
                    entry.status = liveFailed || cancelRequested ? "failed" : entry.segments.isEmpty() ? "no_speech"
                            : speakerFailed[0] || entry.speakerCount == 0 ? "speaker_error" : "completed";
                    try { store.save(entry); } catch (Exception error) { message(getString(R.string.op_text_save_error), getString(R.string.op_text_save_detail)); }
                    entries = store.list(); workspace.setBusy(false); render();
                    workspace.showTranscript(entry);
                    triggerSync();
                    if (entry.hasCompleteText() && speechModels.ready()) processRecording(entry, entry.segments);
                });
            } catch (Exception | OutOfMemoryError error) {
                handler.post(() -> {
                    if (isDestroyed() || live != session) return;
                    liveFailed = true; live = null; liveEntry = null; working = false; releaseService();
                    workspace.setBusy(false);
                    workspace.showLive(entry, getString(R.string.op_live_unavailable));
                    if (recorder == null) {
                        entry.status = "failed"; try { store.save(entry); } catch (Exception ignored) { }
                        entries = store.list(); render(); workspace.showTranscript(entry);
                    }
                });
            }
        });
    }
    private void finishRecording() {
        handler.removeCallbacks(meter);
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (recorder == null) return;
        RecordingStore.Entry saved = active;
        try {
            saved.durationMs = recorder.stop();
            saved.status = live != null ? "processing" : liveFailed ? "failed" : "saved";
            store.save(saved);
            entries = store.list();
        } catch (Exception error) {
            message(getString(R.string.op_save_interrupted), getString(R.string.op_save_recovery));
        } finally {
            recorder = null; active = null;
            if (live != null) {
                working = true; workspace.setBusy(true); live.finish();
                workspace.showLive(saved, getString(R.string.op_finishing_transcription));
            } else if (liveFailed) {
                workspace.showTranscript(saved);
            }
            render(); releaseService();
        }
    }
    private void releaseService() { if (recorder == null && live == null) RecordingService.stop(this); }
    @Override public void backgroundAccess(boolean overlay) {
        if (!overlay) {
            if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS);
        } else if (!android.provider.Settings.canDrawOverlays(this)) {
            overlayAsked = true;
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            } catch (android.content.ActivityNotFoundException missing) {
                message(getString(R.string.set_bg_overlay), getString(R.string.set_bg_overlay_missing));
            }
        }
    }
    @Override public void shareChat(String title, String text) {
        String name = title == null || title.trim().isEmpty() ? getString(R.string.op_new_recording) : title.trim();
        try {
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, name).putExtra(Intent.EXTRA_TEXT, text), null));
        } catch (android.content.ActivityNotFoundException missing) {
            if (workspace != null) workspace.setExportStatus(getString(R.string.op_export_error), true);
        }
    }
    @Override public void saveChatToFile(String title, String text) {
        String name = title == null || title.trim().isEmpty() ? getString(R.string.op_new_recording) : title.trim();
        try {
            exportText = text;
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/plain").putExtra(Intent.EXTRA_TITLE, name.replaceAll("[\\\\/:*?\"<>|]", "_") + ".txt"), EXPORT);
        } catch (android.content.ActivityNotFoundException missing) {
            exportText = null;
            if (workspace != null) workspace.setExportStatus(getString(R.string.op_export_error), true);
        }
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == MICROPHONE) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startRecording();
            else message(getString(R.string.op_microphone_permission), getString(R.string.op_microphone_permission_detail));
        }
    }
    @Override public void importAudio() {
        if (recorder != null || importing || working) return;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(pick, IMPORT);
    }
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == EXPORT) {
            String text = exportText; exportText = null;
            if (result != RESULT_OK || data == null || data.getData() == null) return;
            try (java.io.OutputStream output = getContentResolver().openOutputStream(data.getData())) {
                if (text == null || output == null) throw new java.io.IOException("No export target");
                output.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if (workspace != null) workspace.setExportStatus(getString(R.string.op_export_saved), false);
            } catch (Exception error) {
                if (workspace != null) workspace.setExportStatus(getString(R.string.op_export_error), true);
            }
            return;
        }
        if (code != IMPORT || result != RESULT_OK || data == null || data.getData() == null || store == null) return;
        Uri uri = data.getData(); importing = true;
        workspace.setBusy(true);
        worker.execute(() -> {
            RecordingStore.Entry entry = store.create(getString(R.string.op_imported_recording), ".audio");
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
                handler.post(() -> {
                    importing = false; entries = updated;
                    if (isDestroyed() || isFinishing()) return;
                    workspace.setBusy(false); render(); workspace.showTranscript(entry);
                    transcribe(entry.id);
                });
            } catch (Exception error) {
                new File(entry.audioPath).delete();
                handler.post(() -> { importing = false; if (!isDestroyed()) {
                    workspace.setBusy(false);
                    message(getString(R.string.op_import_error), getString(R.string.op_import_error_detail));
                } });
            }
        });
    }
    @Override public void confirmSignOut() {
        if (working || importing || recorder != null) {
            if (workspace != null) workspace.setAccountStatus(getString(R.string.op_account_wait), true);
            return;
        }
        signingOut = true;
        auth.logout();
    }
    @Override public void openLoginScreen() {
        if (working || importing || recorder != null) {
            if (workspace != null) workspace.setAccountStatus(getString(R.string.op_account_wait), true);
            return;
        }
        returnToLogin();
    }
    @Override public void openRecording(String id) {
        if (recorder != null) return;
        releasePlayer();
        for (RecordingStore.Entry entry : store.list()) if (entry.id.equals(id)) {
            workspace.showTranscript(entry);
            boolean hasAudio = entry.audioPath != null && !entry.audioPath.isEmpty() && new File(entry.audioPath).isFile();
            boolean pending = hasAudio && (entry.segments.isEmpty() ? !"no_speech".equals(entry.status) && entry.durationMs > 0
                    : "speaker_error".equals(entry.status));
            if (pending && !working && !importing && speechModels.ready())
                processRecording(entry, entry.hasCompleteText() ? entry.segments : null);
            return;
        }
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
                    releasePlayer(); message(getString(R.string.op_playback_error), getString(R.string.op_audio_unsupported)); return true;
                });
                player.prepareAsync();
            } catch (Exception error) { releasePlayer(); message(getString(R.string.op_playback_error), getString(R.string.op_audio_unavailable)); }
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
        RecordingStore.Entry selected = null;
        for (RecordingStore.Entry entry : entries) if (entry.id.equals(id)) { selected = entry; break; }
        if (selected == null) return;
        processRecording(selected, selected.hasCompleteText() ? selected.segments : null);
    }
    private void processRecording(RecordingStore.Entry selected, java.util.List<RecordingStore.Segment> speakerSource) {
        if (!speechModels.ready()) { workspace.openModelsPage(selected.id); return; }
        RecordingStore.Entry preview = selected.snapshot();
        RecordingStore.Entry entry = selected.snapshot();
        working = true; cancelRequested = false; releasePlayer(); workspace.setBusy(true);
        workspace.showTranscript(preview);
        workspace.showLive(preview, getString(speakerSource == null ? R.string.op_preparing_models : R.string.op_separating_speakers));
        job = submitSpeech(() -> {
            try {
                java.util.function.Consumer<String> progress = status -> handler.post(() -> {
                    if (!isDestroyed() && !cancelRequested) workspace.showLive(preview, status);
                });
                if (speakerSource != null) {
                    entry.status = RecordedSpeakers.apply(entry, speakerSource, speechModels.directory, getCacheDir(), progress) ? "completed" : selected.status;
                } else {
                    entry.status = "processing"; store.save(entry);
                    TranscriptionPipeline.process(this, entry, speechModels.directory, progress,
                            segments -> {
                                entry.segments = segments;
                                try { store.save(entry); } catch (Exception ignored) { }
                                handler.post(() -> {
                                    if (isDestroyed() || cancelRequested) return;
                                    preview.segments = segments;
                                    workspace.showLive(preview, getString(R.string.op_transcribing));
                                });
                            });
                }
                if (cancelRequested || Thread.currentThread().isInterrupted()) throw new InterruptedException();
                if (entry.segments.isEmpty() && !selected.segments.isEmpty())
                    throw new IllegalStateException("No replacement transcript");
                if (speakerSource == null && !entry.segments.isEmpty() && entry.speakerCount == 0 && "completed".equals(entry.status)) entry.status = "speaker_error";
                store.save(entry);
                java.util.List<RecordingStore.Entry> updated = store.list();
                handler.post(() -> {
                    working = false; entries = updated;
                    if (!isDestroyed()) { workspace.setBusy(false); render(); workspace.showTranscript(entry); }
                    triggerSync();
                });
            } catch (Exception | OutOfMemoryError error) {
                if (speakerSource != null || !selected.segments.isEmpty()) {
                    entry.segments = selected.segments; entry.speakerCount = selected.speakerCount;
                }
                entry.status = speakerSource == null ? "failed" : selected.status;
                try { store.save(entry); } catch (Exception ignored) { }
                handler.post(() -> {
                    working = false;
                    if (!isDestroyed()) {
                        workspace.setBusy(false);
                        entries = store.list();
                        render();
                        workspace.showTranscript(entry);
                        if (speakerSource == null) message(getString(cancelRequested ? R.string.op_transcription_cancelled : R.string.op_transcription_incomplete),
                                getString(cancelRequested ? R.string.op_transcription_retry : R.string.op_transcription_error_detail));
                    }
                });
            }
        });
    }
    @Override public void startModelDownload(String recordingId) {
        if (speechModels == null || recorder != null || working || importing) return;
        downloadModels(recordingId);
    }
    @Override public void cancelModelDownload() {
        if (!working) return;
        cancelJob();
        if (workspace != null) workspace.setModelDownload(true, true, downloadPercent, getString(R.string.op_cancelling));
    }
    private void downloadModels(String recordingId) {
        working = true; cancelRequested = false; downloadPercent = 0; releasePlayer();
        workspace.setBusy(true);
        workspace.setModelDownload(true, false, 0, getString(R.string.op_connecting));
        job = submitSpeech(() -> {
            try {
                long[] last = {0};
                speechModels.download((completed, total) -> {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (now - last[0] > 250 || completed == total) {
                        last[0] = now;
                        int pct = (int) (completed * 100 / Math.max(1L, total));
                        String detail = getString(R.string.op_download_progress, completed / 1000000, total / 1000000, pct);
                        handler.post(() -> {
                            downloadPercent = pct;
                            if (!cancelRequested && !isDestroyed() && workspace != null)
                                workspace.setModelDownload(true, false, pct, detail);
                        });
                    }
                });
                handler.post(() -> {
                    working = false;
                    if (!isDestroyed() && !isFinishing()) {
                        long total = speechModels.totalBytes(), remaining = speechModels.remainingBytes();
                        workspace.setBusy(false);
                        workspace.finishModelDownload(true, speechModels.storageSummary(),
                                speechModels.localizedMb(total), speechModels.localizedMb(remaining), false,
                                getString(R.string.op_models_downloaded_detail), false);
                        render();
                        if (recordingId != null) transcribe(recordingId);
                    }
                });
            } catch (Exception error) {
                handler.post(() -> {
                    working = false;
                    if (!isDestroyed()) {
                        long total = speechModels.totalBytes(), remaining = speechModels.remainingBytes();
                        workspace.setBusy(false);
                        String detail = cancelRequested ? getString(R.string.op_download_resume_detail)
                                : error.getMessage() == null ? getString(R.string.op_download_error) : error.getMessage();
                        workspace.finishModelDownload(speechModels.ready(), speechModels.storageSummary(),
                                speechModels.localizedMb(total), speechModels.localizedMb(remaining),
                                remaining < total && remaining > 0, detail, !cancelRequested);
                    }
                });
            }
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
        if (live != null) live.cancel();
        Thread running = jobThread; if (running != null) running.interrupt();
    }
    @Override public void cancelTranscription() { cancelJob(); }
    private void message(String title, String message) {
        if (!isFinishing() && !isDestroyed() && workspace != null) workspace.showBanner(title, message);
    }
    @Override protected void onResume() {
        super.onResume();
        if (overlayAsked && workspace != null) { overlayAsked = false; workspace.refreshSettings(); }
    }
    @Override protected void onStart() { super.onStart(); RecordingService.appVisible = true; }
    @Override protected void onStop() {
        RecordingService.appVisible = false;
        if (recorder != null && active != null && store != null) {
            active.durationMs = recorder.elapsedMs();
            lastAutosaveMs = active.durationMs;
            try { store.save(active); } catch (Exception ignored) { }
        }
        super.onStop();
    }
    @Override protected void onPause() {
        if (recorder != null && !RecordingService.running) finishRecording();
        releasePlayer();
        if (auth != null) auth.pause();
        super.onPause();
    }
    @Override protected void onDestroy() {
        if (recorder != null) finishRecording();
        RecordingService.stop(this);
        handler.removeCallbacks(meter);
        working = false;
        cancelJob();
        // Rotation/back while draining: preserve the last displayed text and expose retry
        // immediately, even if native inference takes a little longer to unwind.
        if (liveEntry != null) {
            liveEntry.status = "failed";
            try { store.save(liveEntry); } catch (Exception ignored) { }
            live = null; liveEntry = null;
        }
        if (auth != null) auth.destroy(); super.onDestroy();
    }
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (workspace == null || !workspace.navigateBack()) super.onBackPressed();
    }
}
