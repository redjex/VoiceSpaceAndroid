package com.voicespace.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.FrameLayout;
import com.google.android.material.button.MaterialButton;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Native conversation workspace with persistent bottom destinations. */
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
        default void cancelTranscription() { }
    }
    private static final int BG = 0xFF1D1D1D, SURFACE = 0xFF2C2C2E,
            SELECTED = 0xFF2C2C2E, ACCENT = 0xFF3AA8FD, INK = 0xFFFFFFFF, MUTED = 0xFF99989E;
    private final Actions actions;
    private String userName;
    private final boolean fallbackUserName;
    private final Typeface regular, medium;
    private int settingsReturnTab;
    private int settingsReturnScroll;
    private boolean settingsReturnBottom;
    private List<RecordingStore.Entry> entries = Collections.emptyList();
    private RecordingStore.Entry transcript;
    private boolean recording, busy, modelsReady, playback;
    private int tab;
    private long elapsed;
    private String modelStatus = "", liveStatus = "", listKey = "";
    private LinearLayout page, messages;
    private ScrollView scroll;
    private TextView clock, state, modelCopy;
    private View processingDots;
    private View liveArtwork;
    private MaterialButton recordButton, importButton, playButton;
    private int shownSegments;
    private final List<String> shownContent = new ArrayList<>();
    private float navigationPosition;
    private String accountAvatarUrl;
    private AccountAvatarView headerAvatar, profileAvatar;
    private LinearLayout footer;
    private FrameLayout workspace;
    private MaterialButton circularRecord;
    private float recordReveal;
    private android.animation.ValueAnimator recordMotion;

    public void setAccountAvatarUrl(String url) {
        accountAvatarUrl = url;
        if (headerAvatar != null) headerAvatar.setAccount(userName, url);
        if (profileAvatar != null) profileAvatar.setAccount(userName, url);
    }

    public RecordingsView(Context context, String displayName, Actions actions) {
        super(context);
        this.actions = actions;
        fallbackUserName = displayName == null || displayName.trim().isEmpty();
        userName = fallbackUserName ? getContext().getString(R.string.ws_account) : displayName.trim();
        regular = getResources().getFont(R.font.matter_regular);
        medium = getResources().getFont(R.font.matter_semibold);
        setOrientation(VERTICAL);
        setBackgroundColor(android.graphics.Color.TRANSPARENT);
        build();
    }
    public void setLocalMode(boolean value) { }
    public void refreshLanguage() {
        if (fallbackUserName) userName = getContext().getString(R.string.ws_account);
        rebuildKeepingScroll();
    }
    public void setModelsReady(boolean value) { modelsReady = value; updateControls(); }
    public void setModelStatus(String value) { modelStatus = value == null ? "" : value; updateControls(); }
    public void setBusy(boolean value) {
        if (busy == value) return;
        busy = value;
        if (tab == 0) updateControls();
        else rebuildKeepingScroll();
    }
    private void rebuildKeepingScroll() {
        int scrollY = scroll == null ? 0 : scroll.getScrollY();
        boolean bottom = scroll != null && !scroll.canScrollVertically(1);
        build();
        ScrollView rebuiltScroll = scroll;
        rebuiltScroll.post(() -> {
            if (bottom && tab == 1) rebuiltScroll.fullScroll(FOCUS_DOWN);
            else rebuiltScroll.scrollTo(0, scrollY);
        });
    }
    public void setPlayback(boolean value) {
        playback = value;
        if (playButton != null) playButton.setText(getContext().getString(value ? R.string.ws_stop : R.string.ws_listen));
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Context context = getContext();
        while (context instanceof android.content.ContextWrapper && !(context instanceof android.app.Activity))
            context = ((android.content.ContextWrapper) context).getBaseContext();
        if (context instanceof android.app.Activity) {
            android.view.Window window = ((android.app.Activity) context).getWindow();
            window.setStatusBarColor(android.os.Build.VERSION.SDK_INT >= 30 ? android.graphics.Color.TRANSPARENT : BG);
            window.setNavigationBarColor(BG);
            window.getDecorView().setSystemUiVisibility(window.getDecorView().getSystemUiVisibility()
                    & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            if (android.os.Build.VERSION.SDK_INT >= 30 && window.getInsetsController() != null)
                window.getInsetsController().setSystemBarsAppearance(0,
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        }
    }
    public boolean navigateBack() {
        if (tab == 3) { select(settingsReturnTab); return true; }
        if (tab == 0) return false;
        select(0); return true;
    }
    @Override protected void onDetachedFromWindow() {
        if (recordMotion != null) { recordMotion.cancel(); recordMotion = null; }
        super.onDetachedFromWindow();
    }
    public void render(List<RecordingStore.Entry> value, boolean active, long duration, float amplitude) {
        entries = value == null ? Collections.emptyList() : new ArrayList<>(value);
        boolean changed = recording != active;
        recording = active; elapsed = duration;
        if (changed && active) { tab = 1; build(); }
        else if (changed && tab == 1) rebuildKeepingScroll();
        if (clock != null) clock.setText(time(elapsed));
        updateControls();
        StringBuilder key = new StringBuilder();
        for (RecordingStore.Entry entry : entries)
            key.append(entry.id).append(entry.status).append(entry.durationMs).append(entry.segments.size());
        if (!listKey.equals(key.toString())) {
            listKey = key.toString();
            if (tab == 2) build();
        }
    }
    public void updateElapsed(long duration) {
        boolean newSecond = elapsed / 1000 != duration / 1000;
        elapsed = duration;
        if (clock != null && newSecond) clock.setText(time(duration));
    }
    public void showLive(RecordingStore.Entry entry, String status) {
        boolean different = transcript == null || !transcript.id.equals(entry.id);
        transcript = entry; liveStatus = status == null ? "" : status;
        if (different) { tab = 1; build(); }
        else if (tab == 1) { appendMessages(); updateControls(); }
    }
    public void showTranscript(RecordingStore.Entry entry) {
        actions.leaveTranscript(); playback = false;
        boolean same = tab == 1 && transcript != null && transcript.id.equals(entry.id);
        transcript = entry; liveStatus = ""; tab = 1;
        if (same) rebuildKeepingScroll(); else build();
    }
    private void select(int index) {
        if (tab == index) return;
        boolean returning = tab == 3 && index == settingsReturnTab;
        if (index == 3) {
            settingsReturnTab = tab;
            settingsReturnScroll = scroll == null ? 0 : scroll.getScrollY();
            settingsReturnBottom = scroll != null && !scroll.canScrollVertically(1);
        }
        actions.leaveTranscript(); playback = false;
        tab = index; build();
        if (returning) {
            ScrollView target = scroll;
            target.post(() -> {
                if (index == 1 && settingsReturnBottom) target.fullScroll(FOCUS_DOWN);
                else target.scrollTo(0, settingsReturnScroll);
            });
        }
    }
    private void build() {
        if (recordMotion != null) { recordMotion.cancel(); recordMotion = null; }
        removeAllViews();
        circularRecord = null;
        recordButton = importButton = playButton = null;
        clock = state = modelCopy = null; messages = null; shownSegments = 0; shownContent.clear();
        processingDots = null;
        liveArtwork = null;
        headerAvatar = profileAvatar = null;
        setBackground(new WorkspaceBackground(tab == 1, dp(457)));
        workspace = new FrameLayout(getContext());
        addView(workspace, new LayoutParams(-1, -1));
        LinearLayout header = row();
        header.setTag("workspace_header");
        header.setPadding(dp(17), dp(10), dp(17), dp(12));
        LinearLayout menu = row();
        menu.setPadding(dp(4), dp(4), dp(16), dp(4));
        menu.setBackground(lightRipple(SURFACE, 32));
        headerAvatar = new AccountAvatarView(getContext());
        headerAvatar.setAccount(userName, accountAvatarUrl);
        menu.addView(headerAvatar, new LayoutParams(dp(39), dp(39)));
        TextView settingsLabel = text(getContext().getString(R.string.ws_settings), 17, INK, true);
        settingsLabel.setPadding(dp(8), 0, 0, 0); menu.addView(settingsLabel);
        menu.setContentDescription(getContext().getString(R.string.ws_settings));
        menu.setOnClickListener(v -> select(3));
        menu.setMinimumHeight(dp(46));
        header.addView(menu, new LayoutParams(-2, -2));
        header.addView(new View(getContext()), new LayoutParams(0, 1, 1));
        MaterialButton models = button(getContext().getString(R.string.ws_models), true); models.setTextSize(17);
        models.setPadding(dp(22), 0, dp(22), 0); models.setOnClickListener(v -> actions.models());
        models.setMinHeight(dp(46));
        header.addView(models, new LayoutParams(-2, -2));
        if (getResources().getConfiguration().fontScale > 1.3f
                || getResources().getConfiguration().screenWidthDp < 360) {
            header.setOrientation(VERTICAL);
            header.removeViewAt(1);
            menu.setLayoutParams(new LayoutParams(-1, -2));
            LayoutParams modelParams = new LayoutParams(-1, -2);
            modelParams.topMargin = dp(8);
            models.setLayoutParams(modelParams);
        }
        EdgeScrollView contentScroll = new EdgeScrollView(getContext());
        scroll = contentScroll; scroll.setFillViewport(true);
        scroll.setClipToPadding(false); scroll.setVerticalScrollBarEnabled(false);
        page = column(); page.setPadding(dp(17), dp(tab == 3 ? 11 : tab == 1 ? 25 : 16), dp(17), dp(20));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        workspace.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        footer = column();
        if (tab == 0) home(); else if (tab == 1) conversation(); else if (tab == 2) library(); else settings();
        if (tab == 1) {
            TextView hint = text(getContext().getString(R.string.ws_live_empty_hint), 18, INK, false);
            hint.setGravity(Gravity.CENTER);
            hint.setPadding(dp(24), dp(16), dp(24), dp(16));
            hint.setAlpha(.4f);
            liveArtwork = hint;
            int artSize = dp(Math.min(340, getResources().getConfiguration().screenWidthDp - 34));
            workspace.addView(liveArtwork, new FrameLayout.LayoutParams(artSize, artSize, Gravity.CENTER));
        }
        navigation(); updateControls();
        EdgeGlass topGlass = new EdgeGlass(contentScroll, page, true);
        EdgeGlass bottomGlass = new EdgeGlass(contentScroll, page, false);
        workspace.addView(topGlass, new FrameLayout.LayoutParams(-1, dp(24), Gravity.TOP));
        workspace.addView(bottomGlass, new FrameLayout.LayoutParams(-1, dp(24), Gravity.BOTTOM));
        if (tab != 3) workspace.addView(header, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        workspace.addView(footer, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        final boolean settingsPage = tab == 3;
        View.OnLayoutChangeListener resize = (v, l, t, r, b, ol, ot, or, ob) -> {
            int top = settingsPage ? 0 : header.getHeight();
            int bottom = footer.getHeight();
            if (contentScroll.getPaddingTop() != top || contentScroll.getPaddingBottom() != bottom) {
                contentScroll.setPadding(0, top, 0, bottom);
                contentScroll.setEdges(top + dp(22), bottom + dp(22));
            }
            topGlass.setBandHeight(top + dp(22));
            bottomGlass.setBandHeight(bottom + dp(22));
        };
        header.addOnLayoutChangeListener(resize); footer.addOnLayoutChangeListener(resize);
    }
    private void home() {
        LinearLayout hero = column(); hero.setBackground(surface(SURFACE, 40)); hero.setClipToOutline(true);
        android.widget.ImageView world = image(R.drawable.figma_world_map);
        world.setBackgroundColor(ACCENT);
        world.setPadding(0, dp(12), 0, dp(13));
        hero.addView(world, new LayoutParams(-1, dp(196)));
        LinearLayout copy = column(); copy.setPadding(dp(12), dp(7), dp(12), dp(10));
        copy.addView(text(getContext().getString(R.string.ws_transcription), 20, INK, true)); gap(copy, 3);
        copy.addView(text(getContext().getString(R.string.ws_transcription_description), 15, MUTED, false));
        gap(copy, 15);
        recordButton = button(getContext().getString(R.string.ws_try), true); recordButton.setTextSize(20);
        recordButton.setOnClickListener(v -> actions.record());
        recordButton.setMinHeight(dp(60));
        copy.addView(recordButton, new LayoutParams(-1, -2)); hero.addView(copy);
        page.addView(hero, new LayoutParams(-1, -2)); gap(page, 20);
        LinearLayout help = column(); help.setPadding(dp(20), dp(8), dp(14), dp(8));
        help.setBackground(cardSurface()); help.setAddStatesFromChildren(true); help.setClipToOutline(true);
        help.addView(helpRow(getContext().getString(R.string.ws_privacy), getContext().getString(R.string.ws_privacy_subtitle), 4, () -> dialog(getContext().getString(R.string.ws_privacy), getContext().getString(R.string.ws_privacy_message))));
        View divider = new View(getContext()); divider.setBackgroundColor(0xFF414143);
        LayoutParams line = new LayoutParams(-1, dp(1)); line.leftMargin = dp(80); help.addView(divider, line);
        help.addView(helpRow(getContext().getString(R.string.ws_faq), getContext().getString(R.string.ws_faq_subtitle), 5, () -> dialog(getContext().getString(R.string.ws_faq_title), getContext().getString(R.string.ws_faq_message))));
        page.addView(help, new LayoutParams(-1, -2));
    }
    private void addImport() {
        importButton = button(getContext().getString(R.string.ws_import), false);
        importButton.setIconResource(R.drawable.ic_lucide_upload);
        importButton.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        importButton.setOnClickListener(v -> actions.importAudio());
        page.addView(importButton, new LayoutParams(-1, -2)); gap(page, 16);
    }
    private View helpRow(String title, String subtitle, int icon, Runnable action) {
        LinearLayout row = row(); row.setPadding(0, dp(7), 0, dp(7)); row.setMinimumHeight(dp(74));
        android.widget.ImageView image = new android.widget.ImageView(getContext());
        image.setImageResource(icon == 4 ? R.drawable.figma_members : R.drawable.figma_crown);
        image.setPadding(dp(6), dp(6), dp(6), dp(6));
        image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        image.setBackground(surface(ACCENT, 25)); row.addView(image, new LayoutParams(dp(50), dp(50)));
        LinearLayout labels = column(); labels.setPadding(dp(22), 0, dp(4), 0);
        labels.addView(text(title, 17, INK, true)); labels.addView(text(subtitle, 15, MUTED, false));
        row.addView(labels, new LayoutParams(0, -2, 1)); row.addView(image(R.drawable.figma_chevron), new LayoutParams(dp(20), dp(20)));
        row.setOnClickListener(v -> action.run());
        return row;
    }
    private void dialog(String title, String message) {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(getContext())
                .setTitle(title).setMessage(message).setPositiveButton(getContext().getString(R.string.ws_understood), null).show();
    }
    private android.widget.ImageView image(int resource) {
        android.widget.ImageView image = new android.widget.ImageView(getContext());
        image.setImageResource(resource);
        image.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }
    private void settings() {
        LinearLayout profile = column();
        profile.setBackground(surface(SURFACE, 40));
        profile.setPadding(dp(12), dp(18), dp(12), dp(10));
        LinearLayout identity = row(); identity.setPadding(dp(6), 0, dp(9), 0);
        profileAvatar = new AccountAvatarView(getContext());
        profileAvatar.setAccount(userName, accountAvatarUrl);
        identity.addView(profileAvatar, new LayoutParams(dp(50), dp(50)));
        TextView name = text(userName, 23, INK, true);
        name.setPadding(dp(13), 0, 0, 0);
        identity.addView(name, new LayoutParams(0, -2, 1));
        profile.addView(identity, new LayoutParams(-1, -2)); gap(profile, 15);
        MaterialButton models = button(getContext().getString(R.string.ws_connect_model), true);
        models.setTextSize(20); models.setMinHeight(dp(60));
        models.setOnClickListener(v -> actions.models());
        profile.addView(models, new LayoutParams(-1, -2));
        page.addView(profile, new LayoutParams(-1, -2)); gap(page, 10);

        LinearLayout service = settingsCard();
        service.addView(settingsRow(getContext().getString(R.string.ws_api_costs), 0, () -> dialog(getContext().getString(R.string.ws_api_costs),
                getContext().getString(R.string.ws_api_costs_message))));
        settingsDivider(service);
        service.addView(settingsRow(getContext().getString(R.string.ws_support), R.drawable.figma_support, () -> dialog(getContext().getString(R.string.ws_support),
                getContext().getString(R.string.ws_support_message))));
        page.addView(service, new LayoutParams(-1, -2)); gap(page, 10);

        LinearLayout preferences = settingsCard();
        preferences.addView(settingsRow(getContext().getString(R.string.ws_appearance), R.drawable.figma_appearance, () -> dialog(getContext().getString(R.string.ws_appearance),
                getContext().getString(R.string.ws_appearance_message))));
        settingsDivider(preferences);
        preferences.addView(settingsRow(getContext().getString(R.string.ws_change_language), R.drawable.figma_language, () -> AppLanguage.toggle(getContext())));
        page.addView(preferences, new LayoutParams(-1, -2)); gap(page, 20);
        MaterialButton signOut = button(getContext().getString(R.string.ws_sign_out), false);
        signOut.setMinHeight(dp(60));
        signOut.setTextSize(20);
        signOut.setBackgroundTintList(ColorStateList.valueOf(0xFFFF453A));
        signOut.setOnClickListener(v -> actions.signOut());
        page.addView(signOut, new LayoutParams(-1, -2));
    }
    private LinearLayout settingsCard() {
        LinearLayout card = column(); card.setBackground(cardSurface()); card.setAddStatesFromChildren(true);
        card.setPadding(0, dp(8), 0, dp(8));
        card.setClipToOutline(true); return card;
    }
    private void settingsDivider(LinearLayout card) {
        View divider = new View(getContext()); divider.setBackgroundColor(0xFF414246);
        LayoutParams params = new LayoutParams(-1, dp(1)); params.leftMargin = dp(100); params.rightMargin = dp(14);
        card.addView(divider, params);
    }
    private android.graphics.drawable.StateListDrawable cardSurface() {
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, surface(0xFF414146, 40));
        states.addState(new int[]{android.R.attr.state_focused}, surface(0xFF414146, 40));
        states.addState(new int[]{}, surface(SURFACE, 40));
        states.setEnterFadeDuration(100); states.setExitFadeDuration(160);
        return states;
    }
    private View settingsRow(String title, int resource, Runnable action) {
        LinearLayout row = row(); row.setPadding(dp(20), dp(7), dp(14), dp(7));
        row.setMinimumHeight(dp(74));
        View icon;
        if (resource == 0) {
            TextView dollar = text(getContext().getString(R.string.ws_currency_icon), 32, INK, true); dollar.setGravity(Gravity.CENTER); icon = dollar;
        } else {
            android.widget.ImageView bitmap = image(resource);
            bitmap.setPadding(dp(10), dp(10), dp(10), dp(10)); icon = bitmap;
        }
        icon.setBackground(surface(ACCENT, 25));
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(icon, new LayoutParams(dp(50), dp(50)));
        TextView label = text(title, 17, INK, true);
        LinearLayout labels = column(); labels.setPadding(dp(22), 0, dp(4), 0);
        labels.addView(label, new LayoutParams(-1, -2));
        row.addView(labels, new LayoutParams(0, -2, 1));
        if (resource == R.drawable.figma_language) {
            boolean english = "en".equals(AppLanguage.selected(getContext()));
            LinearLayout languages = row();
            languages.setPadding(dp(2), dp(2), dp(2), dp(2));
            languages.setBackground(surface(0xFF3A3A3C, 24));
            TextView ru = text("RU", 13, INK, true);
            TextView en = text("EN", 13, INK, true);
            ru.setGravity(Gravity.CENTER); en.setGravity(Gravity.CENTER);
            ru.setBackground(surface(english ? android.graphics.Color.TRANSPARENT : ACCENT, 22));
            en.setBackground(surface(english ? ACCENT : android.graphics.Color.TRANSPARENT, 22));
            ru.setSelected(!english); en.setSelected(english);
            languages.addView(ru, new LayoutParams(dp(39), dp(28)));
            languages.addView(en, new LayoutParams(dp(39), dp(28)));
            row.addView(languages, new LayoutParams(-2, -2));
            row.setContentDescription(title + ", " + getContext().getString(english
                    ? R.string.ws_language_english : R.string.ws_language_russian));
        } else {
            row.addView(image(R.drawable.figma_chevron), new LayoutParams(dp(20), dp(20)));
        }
        row.setOnClickListener(v -> action.run()); row.setFocusable(true);
        return row;
    }
    private void conversation() {
        clock = text(time(elapsed), 12, INK, true);
        clock.setFontFeatureSettings("tnum"); clock.setVisibility(recording ? VISIBLE : GONE); page.addView(clock);
        state = text("", 13, MUTED, false); state.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        page.addView(state); gap(page, 8);
        if (transcript != null && !recording && !busy) {
            playButton = button(getContext().getString(playback ? R.string.ws_stop : R.string.ws_listen), false);
            playButton.setOnClickListener(v -> actions.playRecording(transcript.id, 0));
            page.addView(playButton, new LayoutParams(-1, -2)); gap(page, 12);
            MaterialButton recognize = button(getContext().getString(transcript.hasCompleteText() ? R.string.ws_refine_speakers : R.string.ws_transcribe), false);
            recognize.setOnClickListener(v -> actions.transcribe(transcript.id));
            page.addView(recognize, new LayoutParams(-1, -2)); gap(page, 20);
        }
        if (busy && !recording) {
            MaterialButton cancel = button(getContext().getString(R.string.ws_cancel_processing), false);
            cancel.setOnClickListener(v -> actions.cancelTranscription());
            page.addView(cancel, new LayoutParams(-1, -2)); gap(page, 16);
        }
        messages = column(); page.addView(messages, new LayoutParams(-1, -2)); appendMessages();
        LinearLayout indicator = row();
        indicator.setGravity(Gravity.CENTER);
        indicator.setBackground(surface(SURFACE, 20));
        indicator.setContentDescription(getContext().getString(R.string.ws_recognition_running));
        for (int color : new int[]{0xFF99999F, 0xFFC4C4C6, INK}) {
            View dot = new View(getContext());
            dot.setBackground(surface(color, 5));
            dot.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams dotParams = new LayoutParams(dp(10), dp(10));
            dotParams.setMargins(dp(4), 0, dp(4), 0);
            indicator.addView(dot, dotParams);
        }
        page.addView(indicator, new LayoutParams(dp(80), dp(33)));
        processingDots = indicator;
    }
    private void appendMessages() {
        if (messages == null || transcript == null) return;
        boolean follow = !scroll.canScrollVertically(1);
        int stable = 0;
        while (stable < shownSegments && stable < transcript.segments.size()
                && shownContent.get(stable).equals(segmentKey(transcript.segments.get(stable)))) stable++;
        if (stable < shownSegments) {
            // Delayed labels can split/merge recent bubbles. Keep older views and selection intact.
            int last;
            while ((last = messages.getChildCount() - 1) >= 0 && (Integer)messages.getChildAt(last).getTag() >= stable)
                messages.removeViewAt(last);
            shownContent.subList(stable, shownSegments).clear(); shownSegments = stable;
        }
        while (shownSegments < transcript.segments.size()) {
            RecordingStore.Segment segment = transcript.segments.get(shownSegments++);
            shownContent.add(segmentKey(segment));
            if (segment == null || segment.text == null || segment.text.trim().isEmpty()) continue;
            boolean right = "2".equals(segment.speaker);
            LinearLayout wrapper = column(); wrapper.setTag(shownSegments - 1); wrapper.setGravity(right ? Gravity.END : Gravity.START);
            String speaker = segment.speaker == null || segment.speaker.isEmpty() ? getContext().getString(R.string.ws_speech)
                    : segment.speaker.matches("[0-9]+") ? getContext().getString(R.string.ws_speaker, segment.speaker) : segment.speaker;
            if (speaker.startsWith("Спикеры ")) speaker = getContext().getString(R.string.ws_speakers, speaker.substring(8));
            LinearLayout bubble = column(); bubble.setPadding(dp(13), dp(11), dp(13), dp(12));
            bubble.setBackground(surface(right ? ACCENT : SURFACE, 25));
            bubble.addView(text(speaker, 10, 0x8FFFFFFF, true)); gap(bubble, 4);
            TextView body = text(segment.text.trim(), 20, INK, true); body.setTextIsSelectable(true); body.setLineSpacing(0, 1f);
            bubble.addView(body, new LayoutParams(-1, -2));
            int available = (getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels)
                    - getPaddingLeft() - getPaddingRight();
            int bubbleWidth = Math.min(available - dp(34), Math.round(available * (278f / 402f)));
            if (getResources().getConfiguration().fontScale > 1.3f) bubbleWidth = available - dp(34);
            wrapper.addView(bubble, new LayoutParams(Math.max(dp(1), bubbleWidth), -2));
            LayoutParams spacing = new LayoutParams(-1, -2); spacing.bottomMargin = dp(11);
            messages.addView(wrapper, spacing);
            if (recording) { wrapper.setAlpha(0); wrapper.animate().alpha(1).setDuration(180).start(); }
        }
        if (follow) { ScrollView target = scroll; target.post(() -> target.fullScroll(FOCUS_DOWN)); }
    }
    private String segmentKey(RecordingStore.Segment segment) {
        return segment == null ? "" : segment.startMs + "|" + segment.speaker + "|" + segment.text;
    }
    private void library() {
        page.addView(text(getContext().getString(R.string.ws_library), 28, INK, true)); gap(page, 16); addImport();
        modelCopy = text("", 13, MUTED, false); page.addView(modelCopy); gap(page, 16);
        if (entries.isEmpty()) { page.addView(text(getContext().getString(R.string.ws_empty), 16, MUTED, false)); return; }
        for (RecordingStore.Entry entry : entries) {
            if ("recording".equals(entry.status)) continue;
            MaterialButton item = button(getContext().getString(R.string.ws_recording_item,
                    entry.title == null ? getContext().getString(R.string.ws_conversation) : entry.title,
                    time(entry.durationMs), getContext().getString(entry.segments.isEmpty() ? R.string.ws_audio : R.string.ws_with_text)), false);
            item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); item.setMaxLines(3);
            item.setEnabled(!recording && !busy);
            item.setOnClickListener(v -> actions.openRecording(entry.id));
            page.addView(item, new LayoutParams(-1, -2)); gap(page, 12);
        }
    }
    private void navigation() {
        LinearLayout outer = column();
        int side = 42;
        outer.setPadding(dp(side), dp(8), dp(side), dp(16));
        outer.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout dock = new NavigationDock(); dock.setPadding(dp(4), dp(4), dp(4), dp(4));
        GradientDrawable outline = surface(0xFF252527, 48); outline.setStroke(dp(1), 0xFF414143); dock.setBackground(outline);
        String[] labels = {getContext().getString(R.string.ws_home), getContext().getString(R.string.ws_live_chat), getContext().getString(R.string.ws_library)};
        for (int i = 0; i < labels.length; i++) {
            final int destination = i;
            LinearLayout item = column(); item.setGravity(Gravity.CENTER);
            item.setPadding(dp(2), dp(7), dp(2), dp(7));
            android.widget.ImageView icon = image(new int[]{R.drawable.figma_nav_home, R.drawable.figma_nav_live, R.drawable.figma_nav_list}[i]);
            icon.setImageTintList(ColorStateList.valueOf(tab == i ? ACCENT : MUTED));
            android.widget.FrameLayout slot = new android.widget.FrameLayout(getContext());
            slot.addView(icon, new android.widget.FrameLayout.LayoutParams(
                    dp(i == 0 ? 25.93f : i == 1 ? 24 : 22),
                    dp(i == 0 ? 23.57f : i == 1 ? 23 : 18), Gravity.CENTER));
            item.addView(slot, new LayoutParams(dp(26), dp(24))); gap(item, 4);
            TextView label = text(labels[i], 12, tab == i ? ACCENT : MUTED, true);
            label.setGravity(Gravity.CENTER); label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(label, new LayoutParams(-1, -2));
            item.setSelected(tab == i); item.setContentDescription(tab == i ? getContext().getString(R.string.ws_selected_destination, labels[i]) : labels[i]);
            item.setOnClickListener(v -> select(destination));
            item.setMinimumHeight(dp(62)); item.setFocusable(true);
            dock.addView(item, new LayoutParams(0, -2, 1));
        }
        FrameLayout bar = new FrameLayout(getContext());
        FrameLayout.LayoutParams dockParams = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL);
        MaterialButton record = button("", false);
        record.setPadding(0, 0, 0, 0);
        record.setMinHeight(0); record.setMinimumHeight(0);
        record.setIconPadding(0); record.setIconSize(dp(26));
        record.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        record.setCornerRadius(dp(35));
        record.setStrokeWidth(dp(1));
        record.setStrokeColor(ColorStateList.valueOf(0xFF414143));
        record.setIconTint(ColorStateList.valueOf(MUTED));
        record.setOnClickListener(v -> actions.record());
        circularRecord = record;
        FrameLayout.LayoutParams recordParams = new FrameLayout.LayoutParams(dp(70), dp(70), Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        bar.addView(record, recordParams);
        // Draw the dock over the growing circle's contact edge.
        bar.addView(dock, dockParams);
        outer.addView(bar, new LayoutParams(getResources().getConfiguration().screenWidthDp > 500 ? dp(340) : -1, -2));
        Runnable position = () -> {
            int diameter = dock.getHeight() > 0 ? dock.getHeight() : dp(70);
            float growth = Math.min(1f, recordReveal / .82f);
            growth = growth * growth * (3f - 2f * growth);
            float separation = Math.max(0f, (recordReveal - .72f) / .28f);
            separation = separation * separation * (3f - 2f * separation);
            int size = Math.max(1, Math.round(diameter * growth));
            int overlap = Math.round(dp(3) * growth * (1f - separation));
            int gap = Math.round(dp(8) * separation);
            recordParams.width = size; recordParams.height = size;
            record.setLayoutParams(recordParams);
            record.setCornerRadius(size / 2);
            record.setIconSize(Math.max(1, Math.round(dp(26) * growth)));
            dockParams.rightMargin = Math.max(0, size + gap - overlap);
            dock.setLayoutParams(dockParams);
            record.setTranslationX(0);
            record.setVisibility(recordReveal <= 0 ? INVISIBLE : VISIBLE);
            record.setEnabled(tab == 1 && (recording || !busy));
            record.setImportantForAccessibility(tab == 1 ? IMPORTANT_FOR_ACCESSIBILITY_YES : IMPORTANT_FOR_ACCESSIBILITY_NO);
        };
        dock.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot) position.run();
        });
        position.run();
        float target = tab == 1 ? 1f : 0f;
        if (android.animation.ValueAnimator.areAnimatorsEnabled() && Math.abs(recordReveal - target) > .001f) {
            recordMotion = android.animation.ValueAnimator.ofFloat(recordReveal, target);
            recordMotion.setDuration(420);
            recordMotion.setInterpolator(new android.view.animation.PathInterpolator(.22f, 1f, .36f, 1f));
            recordMotion.addUpdateListener(animation -> { recordReveal = (float) animation.getAnimatedValue(); position.run(); });
            recordMotion.start();
        } else { recordReveal = target; position.run(); }
        footer.addView(outer, new LayoutParams(-1, -2));
    }
    /** The original flat pill slides beneath the unchanged icon/label slots. */
    private final class NavigationDock extends LinearLayout {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int destination = tab;
        private android.animation.ValueAnimator motion;
        NavigationDock() {
            super(RecordingsView.this.getContext());
            setOrientation(HORIZONTAL); setGravity(Gravity.CENTER_VERTICAL); setWillNotDraw(false);
        }
        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (destination == 3) return;
            if (!android.animation.ValueAnimator.areAnimatorsEnabled() || Math.abs(navigationPosition - destination) < .001f) {
                navigationPosition = destination; invalidate(); return;
            }
            motion = android.animation.ValueAnimator.ofFloat(navigationPosition, destination);
            motion.setDuration(280);
            motion.setInterpolator(new android.view.animation.PathInterpolator(.22f, 1f, .36f, 1f));
            motion.addUpdateListener(animation -> {
                navigationPosition = (float) animation.getAnimatedValue(); invalidate();
            });
            motion.start();
        }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            if (destination == 3) return;
            float width = (getWidth() - getPaddingLeft() - getPaddingRight()) / 3f;
            float position = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 2 - navigationPosition : navigationPosition;
            float left = getPaddingLeft() + position * width;
            paint.setColor(SELECTED);
            canvas.drawRoundRect(left, getPaddingTop(), left + width, getHeight() - getPaddingBottom(), dp(40), dp(40), paint);
        }
        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility != VISIBLE && motion != null) {
                motion.cancel(); navigationPosition = destination;
            }
        }
        @Override protected void onDetachedFromWindow() {
            if (motion != null) { motion.cancel(); motion = null; }
            super.onDetachedFromWindow();
        }
    }
    private void updateControls() {
        if (liveArtwork != null) liveArtwork.setVisibility(
                !recording && !busy && transcript == null ? VISIBLE : GONE);
        if (circularRecord != null) {
            circularRecord.setIconResource(recording ? R.drawable.ic_dock_stop : R.drawable.ic_lucide_mic);
            circularRecord.setBackgroundTintList(ColorStateList.valueOf(recording ? ACCENT : 0xFF252527));
            circularRecord.setIconTint(ColorStateList.valueOf(recording ? INK : MUTED));
            circularRecord.setContentDescription(getContext().getString(recording ? R.string.ws_stop_recording : R.string.ws_start_recording));
            circularRecord.setEnabled(tab == 1 && (recording || !busy));
        }
        if (processingDots != null) processingDots.setVisibility(
                (recording || busy) && !isRecognitionUnavailable() ? VISIBLE : GONE);
        if (recordButton != null) {
            recordButton.setEnabled(recording || !busy);
            recordButton.setText(getContext().getString(recording ? R.string.ws_stop_recording : tab == 0 ? R.string.ws_try : R.string.ws_start_recording));
            recordButton.setContentDescription(getContext().getString(recording ? R.string.ws_save_recording : R.string.ws_start_recording));
            recordButton.setAlpha(recordButton.isEnabled() ? 1f : .45f);
        }
        if (importButton != null) importButton.setEnabled(!recording && !busy);
        if (modelCopy != null) modelCopy.setText(modelsReady ? getContext().getString(R.string.ws_models_ready) : getContext().getString(R.string.ws_download_models, modelStatus));
        if (state != null) {
            String concise = isRecognitionUnavailable() ? getContext().getString(recording ? R.string.ws_unavailable_recording : R.string.ws_unavailable_saved)
                    : isPreparingRecognition() ? getContext().getString(R.string.ws_preparing)
                     : recording ? (liveStatus.isEmpty() ? getContext().getString(R.string.op_live_running) : liveStatus)
                    : busy ? (liveStatus.startsWith("Diarization ") ? getContext().getString(R.string.op_separating_speakers) + " " + liveStatus.substring(12)
                            : liveStatus.isEmpty() ? getContext().getString(R.string.ws_processing) : liveStatus)
                    : transcript == null ? "" : "speaker_error".equals(transcript.status) ? getContext().getString(R.string.op_speaker_retry)
                    : "failed".equals(transcript.status) ? getContext().getString(R.string.op_transcription_retry)
                    : transcript.segments.isEmpty() ? getContext().getString(R.string.ws_no_text) : "";
            state.setText(concise); state.setContentDescription(concise);
            state.setVisibility(concise.isEmpty() ? GONE : VISIBLE);
        }
    }
    // Status callbacks are supplied by the host; accept both supported UI languages.
    private boolean isRecognitionUnavailable() {
        String status = liveStatus.toLowerCase(Locale.ROOT);
        return status.contains("недоступен") || status.contains("unavailable");
    }
    private boolean isPreparingRecognition() {
        String status = liveStatus.toLowerCase(Locale.ROOT);
        return status.contains("загружаем") || status.contains("готовим")
                || status.contains("loading") || status.contains("preparing");
    }
    private MaterialButton button(String label, boolean primary) {
        MaterialButton view = new MaterialButton(getContext());
        view.setText(label); view.setAllCaps(false); view.setTextSize(15);
        view.setTypeface(medium);
        view.setIncludeFontPadding(false);
        view.setMinWidth(0); view.setMinimumWidth(0); view.setMinHeight(dp(52));
        view.setInsetTop(0); view.setInsetBottom(0); view.setCornerRadius(dp(32));
        view.setElevation(0); view.setStateListAnimator(null);
        view.setPadding(dp(18), dp(14), dp(18), dp(14));
        view.setBackgroundTintList(ColorStateList.valueOf(primary ? ACCENT : SURFACE));
        ColorStateList colors = new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{MUTED, INK});
        view.setTextColor(colors); view.setIconTint(colors); view.setIconSize(dp(22));
        view.setStrokeWidth(0);
        view.setRippleColor(ColorStateList.valueOf(0x28FFFFFF));
        return view;
    }
    private android.graphics.drawable.Drawable lightRipple(int color, int radius) {
        return new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x28FFFFFF),
                surface(color, radius), surface(INK, radius));
    }
    private GradientDrawable surface(int color, int radius) {
        GradientDrawable background = new GradientDrawable(); background.setColor(color);
        background.setCornerRadius(dp(radius)); return background;
    }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(getContext()); view.setText(value); view.setTextSize(size); view.setTextColor(color);
        view.setTypeface(bold ? medium : regular);
        view.setIncludeFontPadding(false);
        view.setLineSpacing(0, 1f); return view;
    }
    /** Masks only scrolling content; controls remain sharp in sibling overlay views. */
    private final class EdgeScrollView extends ScrollView {
        private final android.graphics.Paint mask = new android.graphics.Paint();
        private android.graphics.Shader topMask, bottomMask;
        private int topEdge, bottomEdge;
        private float topOpacity, bottomOpacity;
        private long lastFrame;
        EdgeScrollView(Context context) {
            super(context);
            mask.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
        }
        void setEdges(int top, int bottom) {
            topEdge = top; bottomEdge = bottom;
            updateMasks();
            invalidate();
        }
        private int maskColor(float opacity, float strength) {
            return (Math.round(255 * (1f - opacity * strength)) << 24) | 0x00FFFFFF;
        }
        private void updateMasks() {
            topMask = new android.graphics.LinearGradient(0, 0, 0, Math.max(1, topEdge),
                    new int[]{maskColor(topOpacity, 1), maskColor(topOpacity, 199f / 255), 0xFFFFFFFF},
                    new float[]{0, .65f, 1}, android.graphics.Shader.TileMode.CLAMP);
            bottomMask = new android.graphics.LinearGradient(0, 0, 0, Math.max(1, bottomEdge),
                    new int[]{0xFFFFFFFF, maskColor(bottomOpacity, 199f / 255), maskColor(bottomOpacity, 1)},
                    new float[]{0, .35f, 1}, android.graphics.Shader.TileMode.CLAMP);
        }
        private float approach(float value, float target, float step) {
            return value < target ? Math.min(target, value + step) : Math.max(target, value - step);
        }
        void updateFade() {
            long now = android.os.SystemClock.uptimeMillis();
            float step = Math.min(32, lastFrame == 0 ? 16 : now - lastFrame) / 200f;
            lastFrame = now;
            float topTarget = getPaddingTop() > 0 && canScrollVertically(-1) ? 1 : 0;
            float bottomTarget = getPaddingBottom() > 0 && canScrollVertically(1) ? 1 : 0;
            float nextTop = approach(topOpacity, topTarget, step);
            float nextBottom = approach(bottomOpacity, bottomTarget, step);
            if (nextTop != topOpacity || nextBottom != bottomOpacity) {
                topOpacity = nextTop; bottomOpacity = nextBottom;
                updateMasks(); invalidate();
            }
            if (topOpacity != topTarget || bottomOpacity != bottomTarget) postInvalidateOnAnimation();
        }
        @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
            int y = getScrollY();
            if (topOpacity == 0f && bottomOpacity == 0f) {
                super.dispatchDraw(canvas);
                return;
            }
            int layer = canvas.saveLayer(0, y, getWidth(), y + getHeight(), null);
            super.dispatchDraw(canvas);
            canvas.save(); canvas.translate(0, y);
            if (topMask != null) {
                mask.setShader(topMask); canvas.drawRect(0, 0, getWidth(), topEdge, mask);
                canvas.translate(0, getHeight() - bottomEdge);
                mask.setShader(bottomMask); canvas.drawRect(0, 0, getWidth(), bottomEdge, mask);
            }
            canvas.restore(); canvas.restoreToCount(layer);
        }
    }

    /** A reusable, quarter-resolution snapshot of the content ONLY, never of the overlays.
     * RenderEffect lives on the snapshot child; the parent supplies the soft alpha edge.
     * The observer runs only on actual draws, and doesn't invalidate an unchanged source.
     */
    private final class EdgeGlass extends FrameLayout implements android.view.ViewTreeObserver.OnPreDrawListener {
        private final ScrollView source;
        private final View content;
        private final boolean top;
        private final android.graphics.Paint mask = new android.graphics.Paint();
        private final android.graphics.Paint bitmapPaint = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Rect bitmapBounds = new android.graphics.Rect();
        private final android.graphics.RectF targetBounds = new android.graphics.RectF();
        private final View snapshot;
        private android.graphics.Bitmap bitmap;
        private android.graphics.Canvas bitmapCanvas;
        private android.graphics.Shader edgeMask;
        private int lastScroll = Integer.MIN_VALUE, lastContentHeight, lastSourceHeight;
        private boolean refresh = true, capturing;
        private long lastCapture;
        private android.view.ViewTreeObserver observer;
        EdgeGlass(ScrollView source, View content, boolean top) {
            super(RecordingsView.this.getContext());
            this.source = source; this.content = content; this.top = top;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            setClickable(false); setFocusable(false);
            mask.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
            snapshot = new View(getContext()) {
                @Override protected void onDraw(android.graphics.Canvas canvas) {
                    if (bitmap != null) canvas.drawBitmap(bitmap, bitmapBounds, targetBounds, bitmapPaint);
                }
            };
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                snapshot.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                        dp(14), dp(14), android.graphics.Shader.TileMode.CLAMP));
            }
            addView(snapshot, new FrameLayout.LayoutParams(-1, -1));
        }
        void setBandHeight(int height) {
            if (getLayoutParams().height == height) return;
            getLayoutParams().height = height; requestLayout(); refresh = true;
        }
        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            edgeMask = new android.graphics.LinearGradient(0, 0, 0, Math.max(1, h),
                    top ? new int[]{0xFFFFFFFF, 0xB0FFFFFF, 0x00FFFFFF}
                            : new int[]{0x00FFFFFF, 0xB0FFFFFF, 0xFFFFFFFF},
                    new float[]{0, .5f, 1}, android.graphics.Shader.TileMode.CLAMP);
            targetBounds.set(0, 0, w, h); refresh = true;
        }
        @Override public boolean onPreDraw() {
            EdgeScrollView edgeSource = (EdgeScrollView) source;
            if (top) edgeSource.updateFade();
            float opacity = top ? edgeSource.topOpacity : edgeSource.bottomOpacity;
            if (getAlpha() != opacity) setAlpha(opacity);
            if (opacity == 0) { refresh = true; return true; }
            if (capturing || android.os.Build.VERSION.SDK_INT < 31 || !isShown()
                    || getWidth() == 0 || getHeight() == 0) return true;
            refresh |= content.isDirty() || source.getScrollY() != lastScroll
                    || content.getHeight() != lastContentHeight || source.getHeight() != lastSourceHeight;
            if (!refresh) return true;
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastCapture < 32) {
                // One final scheduled draw also captures the end of a fling/append animation.
                postInvalidateDelayed(32 - (now - lastCapture)); return true;
            }
            int w = Math.max(1, (getWidth() + 3) / 4), h = Math.max(1, (getHeight() + 3) / 4);
            if (bitmap == null || bitmap.getWidth() != w || bitmap.getHeight() != h) {
                // Do not recycle a bitmap still referenced by a RenderNode's previous display list.
                bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
                bitmapCanvas = new android.graphics.Canvas(bitmap); bitmapBounds.set(0, 0, w, h);
            }
            capturing = true;
            bitmap.eraseColor(android.graphics.Color.TRANSPARENT);
            bitmapCanvas.save();
            try {
                bitmapCanvas.scale(w / (float) getWidth(), h / (float) getHeight());
                int bandY = top ? 0 : source.getHeight() - getHeight();
                bitmapCanvas.translate(content.getLeft(), content.getTop() - source.getScrollY() - bandY);
                content.draw(bitmapCanvas);
            } finally {
                bitmapCanvas.restore(); capturing = false;
            }
            lastScroll = source.getScrollY(); lastContentHeight = content.getHeight();
            lastSourceHeight = source.getHeight(); lastCapture = now; refresh = false;
            snapshot.invalidate(); return true;
        }
        @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
            int layer = canvas.saveLayer(0, 0, getWidth(), getHeight(), null);
            super.dispatchDraw(canvas);
            if (edgeMask != null) {
                mask.setShader(edgeMask); canvas.drawRect(0, 0, getWidth(), getHeight(), mask);
            }
            canvas.restoreToCount(layer);
        }
        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow(); refresh = true;
            observer = getViewTreeObserver(); observer.addOnPreDrawListener(this);
        }
        @Override protected void onDetachedFromWindow() {
            if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
            observer = null; bitmapCanvas = null; bitmap = null;
            super.onDetachedFromWindow();
        }
    }
    private static final class WorkspaceBackground extends android.graphics.drawable.Drawable {
        private final boolean chat;
        private final int gradientHeight;
        private final android.graphics.Paint paint = new android.graphics.Paint();
        WorkspaceBackground(boolean chat, int gradientHeight) { this.chat = chat; this.gradientHeight = gradientHeight; }
        @Override protected void onBoundsChange(android.graphics.Rect bounds) {
            paint.setShader(chat ? new android.graphics.LinearGradient(0, bounds.top, 0,
                    bounds.top + gradientHeight,
                    ACCENT, BG, android.graphics.Shader.TileMode.CLAMP) : null);
            paint.setColor(BG);
        }
        @Override public void draw(android.graphics.Canvas canvas) { canvas.drawRect(getBounds(), paint); }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
    }
    private LinearLayout column() { LinearLayout v = new LinearLayout(getContext()); v.setOrientation(VERTICAL); return v; }
    private LinearLayout row() { LinearLayout v = new LinearLayout(getContext()); v.setGravity(Gravity.CENTER_VERTICAL); return v; }
    private void gap(LinearLayout parent, int height) { parent.addView(new View(getContext()), new LayoutParams(1, dp(height))); }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private static String time(long ms) { return String.format(Locale.ROOT, "%02d:%02d", Math.max(0, ms) / 60000, Math.max(0, ms) / 1000 % 60); }
}
