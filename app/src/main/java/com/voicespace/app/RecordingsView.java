package com.voicespace.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.tabs.TabLayout;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Material Components workspace. Library components own shapes, states, ripples and tabs.
 * Audio and persistence belong to the host.
 */
public final class RecordingsView extends LinearLayout {
    public interface Actions {
        void record();
        void importAudio();
        void signOut();
        void openRecording(String id);
        void playRecording(String id, long positionMs);
        void transcribe(String id);
        void models();
    }

    private static final int BG = 0xFF111214;
    private static final int SURFACE = 0xFF191B20;
    private static final int BORDER = 0xFF2B2E36;
    private static final int ACCENT = 0xFFA9C7FF;
    private static final int INK = 0xFFF4F4F5;
    private static final int MUTED = 0xFFA4A6AD;
    private final Actions actions;
    private final String displayName;
    private final Typeface regular;
    private final Typeface medium;
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("d MMM yyyy · HH:mm", new Locale("ru"));
    private List<RecordingStore.Entry> lastEntries = Collections.emptyList();
    private boolean isRecording;
    private boolean transcriptVisible;
    private Boolean renderedRecording;
    private long lastElapsed;
    private float lastAmplitude;
    private String listKey;
    private LinearLayout list;
    private LinearLayout recordingPanel;
    private TextView count;
    private TextView timer;
    private Button recordButton;
    private Button importButton;
    private MaterialToolbar homeToolbar;
    private LevelView level;
    private boolean busy, modelsReady;
    private boolean localMode;
    private TextView modeBadge, modelTitle, modelDetail;
    private Button modelAction;
    private String modelStatus;
    public void setLocalMode(boolean value) {
        localMode = value;
        if (modeBadge != null) modeBadge.setText(value ? "Локальная библиотека" : "Аудио и расшифровки");
    }
    private boolean speakerMode;
    private Button playbackButton;
    private boolean playbackActive;
    public void setPlayback(boolean playing) {
        playbackActive = playing;
        if (playbackButton != null) playbackButton.setText(playing ? "Остановить воспроизведение" : "Слушать запись");
    }
    public boolean navigateBack() {
        if (!transcriptVisible) return false;
        render(lastEntries, isRecording, lastElapsed, lastAmplitude); return true;
    }

    public void setBusy(boolean value) {
        busy = value;
        if (recordButton != null) recordButton.setEnabled(!busy);
        if (importButton != null) importButton.setEnabled(!busy && !isRecording);
    }
    public void setModelsReady(boolean value) { modelsReady = value; updateModelCard(); }

    /** Optional storage / download detail supplied by the host, on the UI thread. */
    public void setModelStatus(String detail) { modelStatus = detail; updateModelCard(); }

    private void updateModelCard() {
        if (modelTitle == null) return;
        modelTitle.setText(modelsReady ? "Распознавание готово" : "Включите расшифровку");
        modelDetail.setText(modelsReady ? "Русский язык · обработка на устройстве" : "Русская речь и спикеры · 353 МБ");
        modelAction.setText(modelsReady ? "Настроить" : "Загрузить");
        modelAction.setContentDescription((modelsReady ? "Настроить модели. " : "Загрузить модели. ")
                + (modelStatus == null ? "" : modelStatus));
    }

    public RecordingsView(Context context, String displayName, Actions actions) {
        super(context);
        if (actions == null) throw new IllegalArgumentException("Actions are required");
        this.actions = actions;
        this.displayName = displayName == null || displayName.trim().isEmpty()
                ? "Ваш аккаунт" : displayName.trim();
        regular = Typeface.create("sans-serif", Typeface.NORMAL);
        medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        setOrientation(VERTICAL);
        setBackgroundColor(BG);
        buildHome();
        render(Collections.emptyList(), false, 0, 0);
    }

    /** Call on the UI thread. Amplitude is a real normalized microphone level, 0..1. */
    public void render(List<RecordingStore.Entry> entries, boolean recording, long elapsedMs, float amplitude) {
        lastEntries = entries == null ? Collections.emptyList() : new ArrayList<>(entries);
        isRecording = recording;
        lastElapsed = Math.max(0, elapsedMs);
        lastAmplitude = Float.isNaN(amplitude) ? 0 : Math.max(0, Math.min(1, amplitude));
        if (transcriptVisible) buildHome();
        String elapsed = time(lastElapsed);
        if (!elapsed.contentEquals(timer.getText())) timer.setText(elapsed);
        level.setLevel(lastAmplitude);
        // Capture ticks must not reset button text, accessibility focus, layout or scroll.
        if (renderedRecording == null || renderedRecording != recording) {
            renderedRecording = recording;
            recordingPanel.setVisibility(recording ? VISIBLE : GONE);
            recordButton.setText(recording ? "Остановить запись" : "Начать запись");
            recordButton.setContentDescription(recording ? "Остановить и сохранить запись" : "Начать запись с микрофона");
        recordButton.setEnabled(!busy);
        importButton.setEnabled(!recording && !busy);
            importButton.setAlpha(recording ? .45f : 1f);
            if (homeToolbar != null) for (int i = 0; i < homeToolbar.getMenu().size(); i++)
                homeToolbar.getMenu().getItem(i).setEnabled(!recording);
        }
        String key = entriesKey(lastEntries);
        if (!key.equals(listKey)) {
            listKey = key;
            populateList();
        }
    }

    private void buildHome() {
        removeAllViews();
        transcriptVisible = false;
        playbackButton = null;
        renderedRecording = null;
        listKey = null;
        MaterialToolbar toolbar = new MaterialToolbar(getContext());
        homeToolbar = toolbar;
        toolbar.setTitle("VoiceSpace");
        toolbar.setTitleTextColor(INK);
        android.graphics.drawable.Drawable mark = getContext().getDrawable(R.drawable.voice_mark);
        android.graphics.Bitmap markBitmap = android.graphics.Bitmap.createBitmap(dp(28), dp(28), android.graphics.Bitmap.Config.ARGB_8888);
        mark.setBounds(0, 0, markBitmap.getWidth(), markBitmap.getHeight());
        mark.draw(new Canvas(markBitmap));
        toolbar.setLogo(new android.graphics.drawable.BitmapDrawable(getResources(), markBitmap));
        toolbar.setContentInsetStartWithNavigation(dp(20));
        toolbar.setPadding(dp(8), 0, dp(8), 0);
        toolbar.getMenu().add("Модели").setOnMenuItemClickListener(item -> { actions.models(); return true; });
        toolbar.getMenu().add("О приложении").setOnMenuItemClickListener(item -> { actions.signOut(); return true; });
        addView(toolbar, new LayoutParams(-1, dp(64)));
        ScrollView scroll = scroll();
        LinearLayout page = column();
        page.setPadding(dp(24), dp(24), dp(24), dp(24));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        addView(scroll, new LayoutParams(-1, 0, 1));
        heading(page, "Мои записи", 34);
        gap(page, 8);
        modeBadge = text(localMode ? "Локальная библиотека" : "Аудио и расшифровки", 14, MUTED, false);
        page.addView(modeBadge);
        gap(page, 28);
        LinearLayout models = column();
        models.setPadding(dp(20), dp(16), dp(20), dp(8));
        modelTitle = text("", 15, INK, true);
        models.addView(modelTitle);
        gap(models, 6);
        modelDetail = text("", 13, MUTED, false);
        models.addView(modelDetail);
        modelAction = textButton("");
        modelAction.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        modelAction.setOnClickListener(v -> actions.models());
        models.addView(modelAction, new LayoutParams(-2, -2));
        updateModelCard();
        MaterialCardView modelCard = card();
        modelCard.addView(models);
        page.addView(modelCard, new LayoutParams(-1, -2));
        gap(page, 28);

        recordingPanel = column();
        recordingPanel.setPadding(dp(20), dp(20), dp(20), dp(20));
        recordingPanel.setBackgroundColor(SURFACE);
        recordingPanel.addView(text("●  Идёт запись", 14, 0xFFF1A9A9, true));
        gap(recordingPanel, 12);
        timer = text("00:00", 36, INK, true);
        timer.setFontFeatureSettings("tnum");
        recordingPanel.addView(timer);
        gap(recordingPanel, 16);
        level = new LevelView(getContext());
        recordingPanel.addView(level, new LayoutParams(-1, dp(24)));
        gap(recordingPanel, 12);
        recordingPanel.addView(text("Уровень микрофона · запись на устройстве", 12, MUTED, false));
        page.addView(recordingPanel, new LayoutParams(-1, -2));

        count = text("", 12, MUTED, true);
        page.addView(count);
        gap(page, 12);
        list = column();
        page.addView(list, new LayoutParams(-1, -2));

        LinearLayout footer = column();
        footer.setPadding(dp(24), dp(12), dp(24), dp(16));
        // At large font sizes use natural-height rows rather than cramped half-width labels.
        boolean stacked = getResources().getConfiguration().fontScale > 1.25f
                || getResources().getConfiguration().screenWidthDp < 360;
        LinearLayout bottom = new LinearLayout(getContext());
        bottom.setOrientation(stacked ? VERTICAL : HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        recordButton = button("Начать запись", true);
        ((MaterialButton) recordButton).setIconResource(R.drawable.ic_mic);
        recordButton.setOnClickListener(v -> actions.record());
        bottom.addView(recordButton, stacked ? new LayoutParams(-1, -2) : new LayoutParams(0, -2, 1));
        importButton = button("Импортировать аудио", false);
        importButton.setOnClickListener(v -> actions.importAudio());
        LayoutParams importParams = stacked ? new LayoutParams(-1, -2) : new LayoutParams(0, -2, 1);
        if (stacked) importParams.topMargin = dp(10); else importParams.leftMargin = dp(10);
        bottom.addView(importButton, importParams);
        footer.addView(bottom, new LayoutParams(-1, -2));
        gap(footer, 10);
        TextView privacy = text("Аудио остаётся на устройстве", 12, MUTED, false);
        privacy.setGravity(Gravity.CENTER);
        footer.addView(privacy, new LayoutParams(-1, -2));
        addView(footer, new LayoutParams(-1, -2));
    }

    private void populateList() {
        list.removeAllViews();
        int size = 0;
        for (RecordingStore.Entry entry : lastEntries) if (entry != null) size++;
        count.setText(size == 0 ? "" : "Все записи · " + size);
        if (size == 0) {
            LinearLayout empty = column();
            empty.setPadding(dp(12), dp(40), dp(12), dp(40));
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView mic = new ImageView(getContext());
            mic.setImageResource(R.drawable.ic_mic);
            mic.setImageTintList(ColorStateList.valueOf(MUTED));
            mic.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            empty.addView(mic, new LayoutParams(dp(36), dp(36)));
            gap(empty, 24);
            TextView title = text("Пока нет записей", 22, INK, true);
            title.setGravity(Gravity.CENTER);
            empty.addView(title);
            gap(empty, 12);
            TextView description = text("Запишите разговор\nили добавьте готовое аудио", 15, MUTED, false);
            description.setGravity(Gravity.CENTER);
            empty.addView(description);
            list.addView(empty, new LayoutParams(-1, -2));
            return;
        }
        for (RecordingStore.Entry entry : lastEntries) {
            if (entry == null) continue;
            LinearLayout card = column();
            card.setPadding(dp(18), dp(20), dp(18), dp(20));
            card.addView(text(title(entry), 18, INK, true));
            gap(card, 9);
            String metadata = time(entry.durationMs) + " · " + date(entry.createdAt);
            card.addView(text(metadata, 13, MUTED, false));
            gap(card, 12);
            String status = status(entry);
            int speakers = actualSpeakerCount(entry);
            if (speakers > 0) status += " · Спикеров: ≈" + speakers;
            card.addView(text(status, 12, hasText(entry) ? 0xFFD0D2D7 : MUTED, false));
            MaterialCardView container = card();
            container.setFocusable(true);
            container.setClickable(true);
            container.setContentDescription(title(entry) + ". " + metadata + ". " + status + ". Открыть запись");
            container.setOnClickListener(v -> actions.openRecording(entry.id));
            container.addView(card);
            list.addView(container, new LayoutParams(-1, -2));
            gap(list, 10);
        }
    }

    /** Opens an honest, selectable transcript. render(...) explicitly returns to the home. */
    public void showTranscript(RecordingStore.Entry entry) {
        speakerMode = false;
        buildTranscript(entry);
    }
    private void buildTranscript(RecordingStore.Entry entry) {
        if (entry == null) return;
        removeAllViews();
        transcriptVisible = true;
        ScrollView scroll = scroll();
        LinearLayout page = column();
        page.setPadding(dp(24), dp(20), dp(24), dp(36));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        addView(scroll, new LayoutParams(-1, -1));
        Button back = textButton("←  Все записи");
        back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        back.setOnClickListener(v -> render(lastEntries, isRecording, lastElapsed, lastAmplitude));
        page.addView(back, new LayoutParams(-1, -2));
        gap(page, 20);
        heading(page, title(entry), 28);
        gap(page, 10);
        page.addView(text(date(entry.createdAt) + " · " + time(entry.durationMs), 14, MUTED, false));
        gap(page, 20);
        Button play = button(playbackActive ? "Остановить воспроизведение" : "Слушать запись", true);
        playbackButton = play;
        play.setOnClickListener(v -> actions.playRecording(entry.id, 0));
        page.addView(play, new LayoutParams(-1, -2));
        gap(page, 28);
        heading(page, "Расшифровка", 20);
        int speakers = actualSpeakerCount(entry);
        if (speakers > 0) {
            gap(page, 8);
            page.addView(text("Спикеров: ≈" + speakers + " · Таймкоды приблизительные", 12, MUTED, false));
        }
        if ("speaker_error".equals(entry.status)) {
            gap(page, 8);
            page.addView(text("Речь распознана, но разделить спикеров не удалось.", 13, 0xFFF1A9A9, false));
            Button retry = button("Повторить распознавание", false);
            retry.setEnabled(!busy);
            retry.setOnClickListener(v -> actions.transcribe(entry.id));
            page.addView(retry, new LayoutParams(-1, -2));
        }
        gap(page, 18);
        if (!hasText(entry)) {
            LinearLayout notice = column();
            notice.setPadding(dp(20), dp(22), dp(20), dp(22));
            notice.addView(text("no_speech".equals(entry.status) ? "Речь не обнаружена" : "Текст пока недоступен", 18, INK, true));
            gap(notice, 10);
            notice.addView(text(modelsReady ? "GigaAM распознаёт русскую речь, Nemotron разделяет спикеров. Обработка выполняется на устройстве; первый запуск может занять несколько минут. Пока доступны записи до 10 минут."
                    : "Скачайте GigaAM и Nemotron, чтобы распознавать русскую речь и разделять спикеров на устройстве. Компактные модели INT8 занимают ≈352 МБ.", 15, MUTED, false));
            gap(notice, 14);
            notice.addView(text("Статус: " + status(entry), 13, MUTED, false));
            gap(notice, 20);
            Button configure = button("Настроить модели", false);
            configure.setOnClickListener(v -> actions.models());
            if (!modelsReady) notice.addView(configure, new LayoutParams(-1, -2));
            gap(notice, 10);
            Button transcribe = button("Распознать", true);
            transcribe.setEnabled(!busy);
            transcribe.setOnClickListener(v -> actions.transcribe(entry.id));
            notice.addView(transcribe, new LayoutParams(-1, -2));
            MaterialCardView noticeCard = card();
            noticeCard.addView(notice);
            page.addView(noticeCard, new LayoutParams(-1, -2));
            return;
        }
        TabLayout tabs = new TabLayout(getContext());
        tabs.setTabMode(getResources().getConfiguration().fontScale > 1.25f ? TabLayout.MODE_SCROLLABLE : TabLayout.MODE_FIXED);
        String[] labels = {"По времени", "По спикерам"};
        for (int index = 0; index < labels.length; index++) {
            tabs.addTab(tabs.newTab().setText(labels[index]), speakerMode == (index == 1));
        }
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            public void onTabSelected(TabLayout.Tab tab) {
                speakerMode = tab.getPosition() == 1;
                buildTranscript(entry);
            }
            public void onTabUnselected(TabLayout.Tab tab) { }
            public void onTabReselected(TabLayout.Tab tab) { }
        });
        page.addView(tabs, new LayoutParams(-1, -2));
        gap(page, 18);
        List<RecordingStore.Segment> segments = new ArrayList<>(entry.segments);
        if (speakerMode) segments.sort(java.util.Comparator.comparing((RecordingStore.Segment value) -> value.speaker)
                .thenComparingLong(value -> value.startMs));
        for (RecordingStore.Segment segment : segments) {
            if (segment == null || blank(segment.text)) continue;
            LinearLayout block = column();
            block.setPadding(dp(16), dp(8), dp(16), dp(20));
            Button timestamp = textButton(time(segment.startMs) + "–" + time(Math.max(segment.startMs, segment.endMs)));
            timestamp.setTextSize(13);
            timestamp.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            timestamp.setPadding(0, dp(10), 0, dp(10));
            timestamp.setTextColor(ACCENT);
            timestamp.setFontFeatureSettings("tnum");
            timestamp.setContentDescription("Слушать фрагмент с " + time(segment.startMs));
            timestamp.setOnClickListener(v -> actions.playRecording(entry.id, Math.max(0, segment.startMs)));
            block.addView(timestamp, new LayoutParams(-1, -2));
            gap(block, 10);
            String speaker = speakerLabel(segment.speaker);
            int[] colors = {0xFF9CCBEE, 0xFFB8D7BB, 0xFFE1CAA9, 0xFFC5BBE0};
            block.addView(text(speaker, 14, colors[Math.floorMod(speaker.hashCode(), colors.length)], true));
            gap(block, 8);
            TextView body = text(segment.text.trim(), 17, INK, false);
            body.setLineSpacing(dp(5), 1.12f);
            body.setTextIsSelectable(true);
            block.addView(body, new LayoutParams(-1, -2));
            page.addView(block, new LayoutParams(-1, -2));
            gap(page, 12);
        }
    }

    private String entriesKey(List<RecordingStore.Entry> entries) {
        StringBuilder key = new StringBuilder();
        for (RecordingStore.Entry entry : entries) {
            if (entry == null) continue;
            // Include all displayed fields so mutable entries also refresh correctly.
            appendKey(key, entry.id);
            appendKey(key, title(entry));
            appendKey(key, status(entry));
            key.append(entry.createdAt).append('/').append(entry.durationMs).append('/')
                    .append(actualSpeakerCount(entry)).append(';');
        }
        return key.toString();
    }

    private static void appendKey(StringBuilder key, String value) {
        String safe = value == null ? "" : value;
        key.append(safe.length()).append(':').append(safe).append(';');
    }

    private static boolean hasText(RecordingStore.Entry entry) {
        if (entry.segments != null) for (RecordingStore.Segment segment : entry.segments) {
            if (segment != null && !blank(segment.text)) return true;
        }
        return false;
    }

    private static int actualSpeakerCount(RecordingStore.Entry entry) {
        if (entry.speakerCount > 0) return entry.speakerCount;
        java.util.Set<String> speakers = new java.util.HashSet<>();
        if (entry.segments != null) for (RecordingStore.Segment segment : entry.segments) {
            if (segment != null && !blank(segment.text) && !blank(segment.speaker)) {
                speakers.add(segment.speaker.trim());
            }
        }
        return speakers.size();
    }

    private static String speakerLabel(String speaker) {
        if (blank(speaker)) return "Спикер не определён";
        String label = speaker.trim();
        if (label.matches("[0-9]+")) return "Спикер " + label;
        if (label.matches("(?i)speaker[_ -]?[0-9]+")) {
            return "Спикер " + label.replaceAll("[^0-9]", "");
        }
        return label;
    }

    private static String status(RecordingStore.Entry entry) {
        if (hasText(entry)) return "speaker_error".equals(entry.status) ? "Без разделения спикеров" : "Расшифровка готова";
        if (blank(entry.status)) return "Без расшифровки";
        switch (entry.status.toLowerCase(Locale.ROOT)) {
            case "recording": return "Записывается";
            case "processing": case "transcribing": return "Обработка аудио";
            case "pending": case "queued": return "Ожидает обработки";
            case "error": case "failed": return "Не удалось расшифровать";
            case "no_speech": return "Речь не обнаружена";
            case "saved": case "imported": case "ready": case "completed":
            case "no_model": case "awaiting_models": case "unavailable": return "Без расшифровки";
            default: return entry.status;
        }
    }

    private static String title(RecordingStore.Entry entry) {
        return blank(entry.title) ? "Без названия" : entry.title.trim();
    }

    private static boolean blank(String value) { return value == null || value.trim().isEmpty(); }

    private String date(long timestamp) {
        return timestamp > 0 ? dateFormat.format(new Date(timestamp)) : "Дата не указана";
    }

    private static String time(long ms) {
        long seconds = Math.max(0, ms) / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private ScrollView scroll() {
        ScrollView scroll = new ScrollView(getContext());
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        return scroll;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(VERTICAL);
        return layout;
    }

    private TextView text(String value, float size, int color, boolean strong) {
        TextView view = new com.google.android.material.textview.MaterialTextView(getContext());
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(strong ? medium : regular);
        view.setIncludeFontPadding(false);
        view.setLineSpacing(dp(3), 1.05f);
        return view;
    }

    private void heading(LinearLayout parent, String value, float size) {
        TextView heading = text(value, size, INK, true);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        parent.addView(heading, new LayoutParams(-1, -2));
    }

    private Button button(String label, boolean primary) {
        MaterialButton button = new MaterialButton(getContext(), null, primary
                ? com.google.android.material.R.attr.materialButtonStyle
                : com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(52));
        button.setMinimumHeight(dp(52));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(16), dp(12), dp(16), dp(12));
        return button;
    }

    private MaterialCardView card() {
        MaterialCardView card = new MaterialCardView(getContext());
        card.setCardBackgroundColor(0xFF1C1E22);
        card.setStrokeWidth(0);
        card.setCardElevation(0);
        return card;
    }

    private MaterialButton textButton(String label) {
        MaterialButton button = new MaterialButton(getContext(), null,
                androidx.appcompat.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        return button;
    }

    private void gap(LinearLayout parent, int height) {
        View space = new View(getContext());
        space.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(space, new LayoutParams(1, dp(height)));
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    /** No generated animation: every filled pixel represents the supplied microphone amplitude. */
    private final class LevelView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float amplitude;

        LevelView(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setLevel(float value) {
            if (amplitude != value) { amplitude = value; invalidate(); }
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float top = getHeight() / 2f - dp(3);
            float bottom = getHeight() / 2f + dp(3);
            paint.setColor(BORDER);
            canvas.drawRoundRect(0, top, getWidth(), bottom, dp(3), dp(3), paint);
            if (amplitude > 0) {
                paint.setColor(INK);
                canvas.drawRoundRect(0, top, getWidth() * amplitude, bottom, dp(3), dp(3), paint);
            }
        }
    }
}
