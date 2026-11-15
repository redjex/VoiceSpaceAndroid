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
import java.util.LinkedHashMap;
import java.util.Map;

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
        default void leaveTranscript() { }
    }

    private static final int BG = 0xFFFFFFFF;
    private static final int BORDER = 0xFFE6E7E9;
    private static final int ACCENT = 0xFF202124;
    private static final int INK = 0xFF151619;
    private static final int MUTED = 0xFF656970;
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
    private MaterialButton recordButton;
    private MaterialButton importButton;
    private TextView recordLabel;
    private TextView libraryContext;
    private MaterialToolbar homeToolbar;
    private LevelView level;
    private boolean busy, modelsReady;
    private boolean localMode;
    private TextView modelTitle, modelDetail;
    private LinearLayout modelRow;
    private Button modelAction;
    private String modelStatus;
    public void setLocalMode(boolean value) {
        localMode = value;
        if (libraryContext != null) libraryContext.setText(value ? "На этом устройстве" : displayName);
        if (homeToolbar != null && homeToolbar.getMenu().size() > 1)
            homeToolbar.getMenu().getItem(1).setTitle(value ? "О хранении записей" : "Аккаунт");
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
        if (recordButton != null && importButton != null) updateDock();
        if (modelAction != null) modelAction.setEnabled(!value && !isRecording);
    }
    public void setModelsReady(boolean value) { modelsReady = value; updateModelCard(); }

    /** Optional storage / download detail supplied by the host, on the UI thread. */
    public void setModelStatus(String detail) { modelStatus = detail; updateModelCard(); }

    private void updateModelCard() {
        if (modelTitle == null) return;
        modelRow.setVisibility(modelsReady ? GONE : VISIBLE);
        modelTitle.setText("Аудио → текст");
        modelDetail.setText(blank(modelStatus) ? "Скачайте модели один раз, чтобы расшифровывать разговоры на устройстве" : modelStatus.trim());
        modelDetail.setVisibility(modelsReady ? GONE : VISIBLE);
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

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // The host may have shown a loading screen before attaching the workspace.
        Context context = getContext();
        while (context instanceof android.content.ContextWrapper && !(context instanceof android.app.Activity)) {
            Context base = ((android.content.ContextWrapper) context).getBaseContext();
            if (base == context) break;
            context = base;
        }
        if (context instanceof android.app.Activity) {
            android.view.Window window = ((android.app.Activity) context).getWindow();
            window.setStatusBarColor(BG);
            window.setNavigationBarColor(BG);
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility(flags);
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController controller = window.getInsetsController();
                if (controller != null) controller.setSystemBarsAppearance(
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        }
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
            updateDock();
            if (modelAction != null) modelAction.setEnabled(!busy && !recording);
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
        if (transcriptVisible) {
            actions.leaveTranscript();
            playbackActive = false;
        }
        removeAllViews();
        transcriptVisible = false;
        playbackButton = null;
        renderedRecording = null;
        listKey = null;
        MaterialToolbar toolbar = new MaterialToolbar(getContext());
        homeToolbar = toolbar;
        toolbar.setTitle("VoiceSpace");
        toolbar.setTitleTextColor(INK);
        toolbar.setBackgroundColor(BG);
        toolbar.setContentInsetStartWithNavigation(dp(20));
        toolbar.setPadding(dp(8), 0, dp(8), 0);
        toolbar.getMenu().add("Модели").setOnMenuItemClickListener(item -> { actions.models(); return true; });
        toolbar.getMenu().add(localMode ? "О хранении записей" : "Аккаунт").setOnMenuItemClickListener(item -> { actions.signOut(); return true; });
        toolbar.setMinimumHeight(dp(48));
        addView(toolbar, new LayoutParams(-1, -2));
        // Keep the native toolbar accessible while avoiding its oversized default title.
        for (int i = 0; i < toolbar.getChildCount(); i++) {
            if (toolbar.getChildAt(i) instanceof TextView) {
                TextView title = (TextView) toolbar.getChildAt(i);
                title.setTextSize(16);
                title.setTypeface(regular);
            }
        }
        divider(this);
        ScrollView scroll = scroll();
        LinearLayout page = column();
        page.setPadding(dp(24), dp(32), dp(24), dp(24));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        addView(scroll, new LayoutParams(-1, 0, 1));
        heading(page, "Мои записи", 28);
        gap(page, 8);
        libraryContext = text(localMode ? "На этом устройстве" : displayName, 14, MUTED, false);
        page.addView(libraryContext);
        gap(page, 24);
        LinearLayout models = new LinearLayout(getContext());
        modelRow = models;
        boolean largeText = getResources().getConfiguration().fontScale > 1.25f
                || getResources().getConfiguration().screenWidthDp < 360;
        models.setOrientation(largeText ? VERTICAL : HORIZONTAL);
        models.setGravity(Gravity.CENTER_VERTICAL);
        models.setPadding(dp(16), dp(12), dp(12), dp(12));
        android.graphics.drawable.GradientDrawable modelSurface = new android.graphics.drawable.GradientDrawable();
        modelSurface.setColor(0xFFF4F4F2);
        modelSurface.setCornerRadius(dp(12));
        models.setBackground(modelSurface);
        LinearLayout modelCopy = column();
        modelTitle = text("", 14, INK, true);
        modelCopy.addView(modelTitle);
        modelDetail = text("", 13, MUTED, false);
        modelDetail.setPadding(0, dp(4), 0, 0);
        modelDetail.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        modelCopy.addView(modelDetail);
        models.addView(modelCopy, largeText ? new LayoutParams(-1, -2) : new LayoutParams(0, -2, 1));
        modelAction = textButton("");
        modelAction.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        modelAction.setOnClickListener(v -> actions.models());
        models.addView(modelAction, new LayoutParams(-2, -2));
        updateModelCard();
        page.addView(models, new LayoutParams(-1, -2));
        gap(page, 16);

        recordingPanel = column();
        recordingPanel.setPadding(0, 0, 0, dp(24));
        recordingPanel.addView(text("Идёт запись", 14, 0xFFAD342D, true));
        gap(recordingPanel, 12);
        timer = text("00:00", 40, INK, false);
        timer.setFontFeatureSettings("tnum");
        recordingPanel.addView(timer);
        gap(recordingPanel, 16);
        level = new LevelView(getContext());
        recordingPanel.addView(level, new LayoutParams(-1, dp(24)));
        gap(recordingPanel, 8);
        recordingPanel.addView(text("Нажмите «Сохранить», чтобы завершить запись", 14, MUTED, false));
        gap(recordingPanel, 8);
        recordingPanel.addView(text("При выходе с экрана запись остановится. Запись — до 1 часа, расшифровка — до 10 минут", 13, MUTED, false));
        page.addView(recordingPanel, new LayoutParams(-1, -2));

        count = text("", 12, MUTED, false);
        page.addView(count);
        gap(page, 12);
        list = column();
        page.addView(list, new LayoutParams(-1, -2));

        buildDock();
    }

    /** The same three destinations remain within reach in the library and transcript. */
    private void buildDock() {
        divider(this);
        LinearLayout dock = new LinearLayout(getContext());
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(dp(24), dp(12), dp(24), dp(12));
        MaterialButton library = dockButton(R.drawable.ic_dock_list, "Список записей", false);
        library.setBackgroundTintList(ColorStateList.valueOf(transcriptVisible ? BG : 0xFFF2F3F5));
        library.setOnClickListener(v -> render(lastEntries, isRecording, lastElapsed, lastAmplitude));
        LinearLayout librarySlot = column();
        librarySlot.setGravity(Gravity.CENTER);
        librarySlot.addView(library, new LayoutParams(dp(48), dp(48)));
        TextView libraryLabel = dockLabel("Записи");
        libraryLabel.setOnClickListener(v -> { if (library.isEnabled()) library.performClick(); });
        librarySlot.addView(libraryLabel);
        dock.addView(librarySlot, new LayoutParams(0, -2, 1));

        recordButton = dockButton(R.drawable.ic_mic, "Начать запись", true);
        recordButton.setOnClickListener(v -> {
            if (transcriptVisible) render(lastEntries, isRecording, lastElapsed, lastAmplitude);
            actions.record();
        });
        LinearLayout recordSlot = column();
        recordSlot.setGravity(Gravity.CENTER);
        recordSlot.addView(recordButton, new LayoutParams(dp(56), dp(56)));
        recordLabel = dockLabel("Записать");
        recordLabel.setOnClickListener(v -> { if (recordButton.isEnabled()) recordButton.performClick(); });
        recordSlot.addView(recordLabel);
        dock.addView(recordSlot, new LayoutParams(0, -2, 1));

        importButton = dockButton(R.drawable.ic_dock_import, "Импортировать аудио", false);
        importButton.setOnClickListener(v -> actions.importAudio());
        LinearLayout importSlot = column();
        importSlot.setGravity(Gravity.CENTER);
        importSlot.addView(importButton, new LayoutParams(dp(48), dp(48)));
        TextView importLabel = dockLabel("Импорт");
        importLabel.setOnClickListener(v -> { if (importButton.isEnabled()) importButton.performClick(); });
        importSlot.addView(importLabel);
        dock.addView(importSlot, new LayoutParams(0, -2, 1));
        addView(dock, new LayoutParams(-1, -2));
        updateDock();
    }

    private TextView dockLabel(String label) {
        TextView view = text(label, 12, MUTED, false);
        view.setGravity(Gravity.CENTER);
        view.setPadding(0, dp(4), 0, 0);
        view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private MaterialButton dockButton(int icon, String description, boolean primary) {
        MaterialButton control = (MaterialButton) button("", primary);
        control.setContentDescription(description);
        control.setIconResource(icon);
        control.setIconSize(dp(24));
        control.setIconPadding(0);
        control.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        control.setPadding(0, 0, 0, 0);
        control.setCornerRadius(dp(primary ? 32 : 16));
        control.setStrokeWidth(0);
        return control;
    }

    private void updateDock() {
        recordButton.setIconResource(isRecording ? R.drawable.ic_dock_stop : R.drawable.ic_mic);
        recordButton.setContentDescription(isRecording ? "Остановить запись" : "Начать запись");
        if (recordLabel != null) recordLabel.setText(isRecording ? "Сохранить" : "Записать");
        recordButton.setEnabled(!busy);
        importButton.setEnabled(!isRecording && !busy);
        importButton.setAlpha(isRecording || busy ? .45f : 1f);
    }

    private void populateList() {
        list.removeAllViews();
        int size = 0;
        for (RecordingStore.Entry entry : lastEntries) if (entry != null) size++;
        count.setText(size == 0 ? "" : "Все записи · " + size);
        count.setVisibility(size == 0 ? GONE : VISIBLE);
        if (size == 0) {
            LinearLayout empty = column();
            empty.setPadding(0, dp(32), 0, dp(40));
            TextView title = text("Пока нет записей", 24, INK, false);
            empty.addView(title);
            gap(empty, 12);
            empty.addView(text("Сохраните разговор, к которому захочется вернуться", 16, MUTED, false));
            gap(empty, 24);
            divider(empty);
            gap(empty, 16);
            empty.addView(text("Записать", 14, INK, true));
            gap(empty, 4);
            empty.addView(text("Начните с микрофона внизу экрана", 14, MUTED, false));
            gap(empty, 20);
            empty.addView(text("Импортировать аудио", 14, INK, true));
            gap(empty, 4);
            empty.addView(text("Выберите готовый файл — до 1 часа и 256 МБ", 14, MUTED, false));
            list.addView(empty, new LayoutParams(-1, -2));
            return;
        }
        for (RecordingStore.Entry entry : lastEntries) {
            if (entry == null) continue;
            LinearLayout row = column();
            row.setPadding(0, dp(20), 0, dp(20));
            row.addView(text(title(entry), 18, INK, true));
            gap(row, 8);
            String metadata = time(entry.durationMs) + " · " + date(entry.createdAt);
            row.addView(text(metadata, 13, MUTED, false));
            gap(row, 4);
            String status = status(entry);
            int speakers = actualSpeakerCount(entry);
            if (speakers > 0) status += " · Спикеров: ≈" + speakers;
            row.addView(text(status, 12, MUTED, false));
            row.setMinimumHeight(dp(48));
            row.setFocusable(true);
            row.setClickable(true);
            android.util.TypedValue selectable = new android.util.TypedValue();
            getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackground, selectable, true);
            row.setBackgroundResource(selectable.resourceId);
            row.setContentDescription(title(entry) + ". " + metadata + ". " + status + ". Открыть запись");
            row.setOnClickListener(v -> { if (!isRecording && !busy) actions.openRecording(entry.id); });
            list.addView(row, new LayoutParams(-1, -2));
            divider(list);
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
        homeToolbar = null;
        ScrollView scroll = scroll();
        LinearLayout page = column();
        page.setPadding(dp(24), dp(8), dp(24), dp(32));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        addView(scroll, new LayoutParams(-1, 0, 1));
        buildDock();
        MaterialButton back = textButton("Все записи");
        back.setIconResource(R.drawable.ic_back);
        back.setIconTint(controlColors(INK));
        back.setIconSize(dp(20));
        back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        back.setOnClickListener(v -> render(lastEntries, isRecording, lastElapsed, lastAmplitude));
        page.addView(back, new LayoutParams(-1, -2));
        gap(page, 16);
        heading(page, title(entry), 28);
        gap(page, 12);
        page.addView(text(date(entry.createdAt) + " · " + time(entry.durationMs), 14, MUTED, false));
        gap(page, 20);
        Button play = button(playbackActive ? "Остановить воспроизведение" : "Слушать запись", true);
        playbackButton = play;
        play.setOnClickListener(v -> actions.playRecording(entry.id, 0));
        page.addView(play, new LayoutParams(-1, -2));
        gap(page, 28);
        heading(page, "Расшифровка", 16);
        int speakers = actualSpeakerCount(entry);
        if (speakers > 0) {
            gap(page, 8);
            page.addView(text("Спикеров: ≈" + speakers + " · Таймкоды приблизительные", 12, MUTED, false));
        }
        if ("speaker_error".equals(entry.status)) {
            gap(page, 8);
            page.addView(text("Не удалось разделить спикеров", 14, 0xFFB3261E, false));
            Button retry = button("Повторить распознавание", false);
            retry.setEnabled(!busy);
            retry.setOnClickListener(v -> actions.transcribe(entry.id));
            page.addView(retry, new LayoutParams(-1, -2));
        }
        gap(page, 16);
        if (!hasText(entry)) {
            LinearLayout notice = column();
            notice.setPadding(0, dp(20), 0, dp(24));
            notice.addView(text("no_speech".equals(entry.status) ? "Речь не обнаружена" : "Текст пока недоступен", 16, INK, true));
            gap(notice, 12);
            notice.addView(text(modelsReady ? status(entry) : "Для расшифровки нужны модели", 14, MUTED, false));
            gap(notice, 8);
            notice.addView(text("Русская речь · записи до 10 минут", 13, MUTED, false));
            gap(notice, 20);
            Button configure = button("Настроить модели", false);
            configure.setOnClickListener(v -> actions.models());
            if (!modelsReady) notice.addView(configure, new LayoutParams(-1, -2));
            gap(notice, 12);
            Button transcribe = button("Распознать", true);
            transcribe.setEnabled(!busy);
            transcribe.setOnClickListener(v -> actions.transcribe(entry.id));
            notice.addView(transcribe, new LayoutParams(-1, -2));
            divider(page);
            page.addView(notice, new LayoutParams(-1, -2));
            return;
        }
        TabLayout tabs = new TabLayout(getContext());
        tabs.setBackgroundColor(BG);
        tabs.setTabTextColors(MUTED, INK);
        tabs.setSelectedTabIndicatorColor(INK);
        tabs.setSelectedTabIndicatorHeight(dp(2));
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
        gap(page, 16);
        List<RecordingStore.Segment> segments = new ArrayList<>();
        for (RecordingStore.Segment segment : entry.segments) {
            if (segment != null && !blank(segment.text)) segments.add(segment);
        }
        segments.sort(java.util.Comparator.comparingLong(value -> value.startMs));
        Map<String, Integer> speakerOrder = new LinkedHashMap<>();
        for (RecordingStore.Segment segment : segments) {
            String key = speakerKey(segment.speaker);
            if (!speakerOrder.containsKey(key)) speakerOrder.put(key, speakerOrder.size());
        }
        if (speakerMode) segments.sort(java.util.Comparator.comparingInt(
                (RecordingStore.Segment value) -> speakerOrder.get(speakerKey(value.speaker)))
                .thenComparingLong(value -> value.startMs));
        for (RecordingStore.Segment segment : segments) {
            LinearLayout messageRow = new LinearLayout(getContext());
            messageRow.setGravity(Gravity.START);
            MaterialCardView bubble = new MaterialCardView(getContext());
            bubble.setRadius(0);
            bubble.setCardElevation(0);
            bubble.setStrokeWidth(0);
            bubble.setCardBackgroundColor(BG);
            LinearLayout block = column();
            block.setPadding(0, dp(16), 0, dp(20));
            block.addView(text(speakerLabel(segment.speaker), 14, INK, true));
            gap(block, 4);
            Button timestamp = textButton(time(segment.startMs) + "–" + time(Math.max(segment.startMs, segment.endMs)));
            timestamp.setTextSize(13);
            timestamp.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            timestamp.setPadding(0, dp(8), 0, dp(8));
            timestamp.setTextColor(MUTED);
            timestamp.setFontFeatureSettings("tnum");
            timestamp.setContentDescription("Слушать фрагмент с " + time(segment.startMs));
            timestamp.setOnClickListener(v -> actions.playRecording(entry.id, Math.max(0, segment.startMs)));
            block.addView(timestamp, new LayoutParams(-1, -2));
            gap(block, 4);
            TextView body = text(segment.text.trim(), 16, INK, false);
            body.setLineSpacing(dp(4), 1.15f);
            body.setTextIsSelectable(true);
            block.addView(body, new LayoutParams(-1, -2));
            bubble.addView(block, new android.widget.FrameLayout.LayoutParams(-1, -2));
            LayoutParams bubbleParams = new LayoutParams(-1, -2);
            messageRow.addView(bubble, bubbleParams);
            page.addView(messageRow, new LayoutParams(-1, -2));
            divider(page);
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

    private static String speakerKey(String speaker) {
        return blank(speaker) ? "" : speaker.trim();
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
        TextView heading = text(value, size, INK, false);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        parent.addView(heading, new LayoutParams(-1, -2));
    }

    private Button button(String label, boolean primary) {
        MaterialButton button = new MaterialButton(getContext(), null, primary
                ? com.google.android.material.R.attr.materialButtonStyle
                : com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setTypeface(regular);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setCornerRadius(dp(12));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setElevation(0);
        button.setStateListAnimator(null);
        button.setBackgroundTintList(ColorStateList.valueOf(primary ? INK : BG));
        button.setTextColor(controlColors(primary ? BG : INK));
        button.setIconTint(controlColors(primary ? BG : INK));
        button.setIconSize(dp(16));
        button.setIconPadding(dp(8));
        button.setStrokeWidth(primary ? 0 : dp(1));
        button.setStrokeColor(ColorStateList.valueOf(BORDER));
        button.setRippleColor(ColorStateList.valueOf(primary ? 0x33FFFFFF : 0x14000000));
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        return button;
    }

    private ColorStateList controlColors(int enabled) {
        return new ColorStateList(new int[][] {
                new int[] {-android.R.attr.state_enabled}, new int[] {}
        }, new int[] {0xFF737373, enabled});
    }

    private void divider(LinearLayout parent) {
        View line = new View(getContext());
        line.setBackgroundColor(BORDER);
        line.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(line, new LayoutParams(-1, dp(1)));
    }

    private MaterialButton textButton(String label) {
        MaterialButton button = new MaterialButton(getContext(), null,
                androidx.appcompat.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setTypeface(regular);
        button.setTextColor(controlColors(ACCENT));
        button.setBackgroundTintList(ColorStateList.valueOf(android.graphics.Color.TRANSPARENT));
        button.setRippleColor(ColorStateList.valueOf(0x14000000));
        button.setCornerRadius(dp(12));
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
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
