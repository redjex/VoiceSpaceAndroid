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
        void openRecording(String id);
        void playRecording(String id, long positionMs);
        void transcribe(String id);
        default void startModelDownload(String recordingId) { }
        default void cancelModelDownload() { }
        default void shareChat(String title, String text) { }
        default void saveChatToFile(String title, String text) { }
        default void confirmSignOut() { }
        default void openLoginScreen() { }
        default void leaveTranscript() { }
        default void cancelTranscription() { }
        default void backgroundAccess(boolean overlay) { }
    }
    private static final int ON = AppTheme.ON;
    private static int ACCENT = AppTheme.ACCENT;
    private static int BG = AppTheme.BG, SURFACE = AppTheme.SURFACE, SELECTED = AppTheme.SELECTED,
            INK = AppTheme.INK, MUTED = AppTheme.MUTED;
    private final Actions actions;
    private String userName;
    private boolean fallbackUserName, localMode;
    private final Typeface regular, medium;
    private int settingsReturnTab;
    private int settingsReturnScroll;
    private boolean settingsReturnBottom;
    private List<RecordingStore.Entry> entries = Collections.emptyList();
    private RecordingStore.Entry transcript;
    private boolean recording, busy, modelsReady, playback;
    private int tab;
    private int subPage, subParent, subReturnScroll;
    private int insetTop, insetBottom;
    private long elapsed;
    private String modelStatus = "", liveStatus = "", listKey = "";
    private LinearLayout page, messages;
    private ScrollView scroll;
    private TextView clock, state, modelCopy;
    private View processingDots;
    private View liveArtwork;
    private MaterialButton recordButton, importButton;
    private int shownSegments;
    private final List<String> shownContent = new ArrayList<>();
    private float navigationPosition;
    private String accountAvatarUrl;
    private AccountAvatarView headerAvatar, profileAvatar;
    private LinearLayout footer;
    private View topBarView;
    private float touchX, touchY;
    private boolean pageDrag;
    private android.view.VelocityTracker velocity;
    private FrameLayout workspace;
    private MaterialButton circularRecord;
    private float recordReveal;
    private android.animation.ValueAnimator recordMotion, glowMotion;
    private boolean entrance;
    private float glow;
    private int shownSubPage;
    private boolean modelDownloading, modelCancelling, modelPartial, modelNoticeError;
    private int modelDownloadPercent;
    private String modelDownloadDetail = "", modelNotice = "", modelTotalText = "", modelRemainingText = "";
    private String pendingRecordingId;
    private View modelFill, modelRest;
    private TextView modelProgressLabel;
    private MaterialButton modelCancelButton;
    private String exportTitle = "", exportBody = "", exportStatus = "";
    private boolean exportStatusError;
    private String accountStatus = "";
    private boolean accountStatusError;
    private String bannerTitle = "", bannerMessage = "";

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
    public void setAccount(String displayName, String url, boolean local) {
        localMode = local;
        fallbackUserName = displayName == null || displayName.trim().isEmpty();
        userName = fallbackUserName ? getContext().getString(R.string.ws_account) : displayName.trim();
        accountAvatarUrl = url;
        if (headerAvatar != null) headerAvatar.setAccount(userName, url);
        if (profileAvatar != null) profileAvatar.setAccount(userName, url);
        if (tab == 3 && subPage == 0) rebuildKeepingScroll();
    }
    public void setLocalMode(boolean value) {
        if (localMode == value) return;
        localMode = value;
        if (tab == 3 && subPage == 0) rebuildKeepingScroll();
    }
    public void refreshTheme() { rebuildKeepingScroll(); systemBars(); }
    public void setSystemInsets(int top, int bottom) {
        if (insetTop == top && insetBottom == bottom) return;
        insetTop = top; insetBottom = bottom;
        rebuildKeepingScroll();
    }
    public void refreshLanguage() {
        if (localMode) userName = getContext().getString(R.string.op_local_account);
        else if (fallbackUserName) userName = getContext().getString(R.string.ws_account);
        rebuildKeepingScroll();
    }
    public void setModelsReady(boolean value) { modelsReady = value; updateControls(); }
    public void setModelStatus(String value) { modelStatus = value == null ? "" : value; updateControls(); }
    public void setModelSizes(String totalText, String remainingText, boolean partial) {
        modelTotalText = totalText == null ? "" : totalText;
        modelRemainingText = remainingText == null ? "" : remainingText;
        modelPartial = partial;
        updateControls();
    }
    public void openModelsPage(String recordingId) {
        pendingRecordingId = recordingId;
        if (!modelDownloading) modelNotice = "";
        if (subPage == SettingsPages.MODELS) rebuildKeepingScroll();
        else openPage(SettingsPages.MODELS);
    }
    public void setModelDownload(boolean downloading, boolean cancelling, int percent, String detail) {
        boolean layoutChanged = modelDownloading != downloading || modelCancelling != cancelling;
        modelDownloading = downloading;
        modelCancelling = cancelling;
        modelDownloadPercent = Math.max(0, Math.min(100, percent));
        modelDownloadDetail = detail == null ? "" : detail;
        if (downloading) modelNotice = "";
        if (subPage == SettingsPages.MODELS && !layoutChanged && modelFill != null && modelRest != null && modelProgressLabel != null) {
            ((LayoutParams) modelFill.getLayoutParams()).weight = modelDownloadPercent;
            ((LayoutParams) modelRest.getLayoutParams()).weight = 100 - modelDownloadPercent;
            modelFill.requestLayout();
            modelProgressLabel.setText(cancelling ? getContext().getString(R.string.op_cancelling) : modelDownloadDetail);
            if (modelCancelButton != null) {
                modelCancelButton.setEnabled(!cancelling);
                modelCancelButton.setAlpha(cancelling ? .45f : 1f);
            }
        } else if (subPage == SettingsPages.MODELS) {
            rebuildKeepingScroll();
        }
        updateControls();
    }
    public void finishModelDownload(boolean ready, String storageSummary, String totalText, String remainingText,
            boolean partial, String notice, boolean error) {
        modelsReady = ready;
        modelDownloading = false;
        modelCancelling = false;
        modelDownloadPercent = ready ? 100 : 0;
        modelDownloadDetail = "";
        modelStatus = storageSummary == null ? "" : storageSummary;
        modelTotalText = totalText == null ? "" : totalText;
        modelRemainingText = remainingText == null ? "" : remainingText;
        modelPartial = partial;
        modelNotice = notice == null ? "" : notice;
        modelNoticeError = error;
        if (ready) pendingRecordingId = null;
        if (subPage == SettingsPages.MODELS) rebuildKeepingScroll();
        else updateControls();
    }
    public void setExportStatus(String status, boolean error) {
        exportStatus = status == null ? "" : status;
        exportStatusError = error;
        if (subPage == SettingsPages.EXPORT) rebuildKeepingScroll();
    }
    public void setAccountStatus(String status, boolean error) {
        accountStatus = status == null ? "" : status;
        accountStatusError = error;
        if (subPage == SettingsPages.ACCOUNT) rebuildKeepingScroll();
    }
    public void showBanner(String title, String message) {
        bannerTitle = title == null ? "" : title;
        bannerMessage = message == null ? "" : message;
        rebuildKeepingScroll();
    }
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
        playback = value; updateControls();
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        systemBars();
    }
    private void systemBars() {
        Context context = getContext();
        while (context instanceof android.content.ContextWrapper && !(context instanceof android.app.Activity))
            context = ((android.content.ContextWrapper) context).getBaseContext();
        if (context instanceof android.app.Activity) {
            android.view.Window window = ((android.app.Activity) context).getWindow();
            BG = AppTheme.BG;
            window.setStatusBarColor(android.os.Build.VERSION.SDK_INT >= 30 ? android.graphics.Color.TRANSPARENT : BG);
            window.setNavigationBarColor(android.os.Build.VERSION.SDK_INT >= 30 ? android.graphics.Color.TRANSPARENT : BG);
            if (android.os.Build.VERSION.SDK_INT >= 29) window.setNavigationBarContrastEnforced(false);
            window.getDecorView().setSystemUiVisibility(window.getDecorView().getSystemUiVisibility()
                    & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                    | (AppTheme.light ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
            if (android.os.Build.VERSION.SDK_INT >= 30 && window.getInsetsController() != null)
                window.getInsetsController().setSystemBarsAppearance(
                        AppTheme.light ? android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0,
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        }
    }
    // Vertical drags that start on the dock or header, or on a page too short to scroll, belong to the page, not to a button.
    @Override public boolean onInterceptTouchEvent(android.view.MotionEvent event) {
        if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            touchX = event.getX(); touchY = event.getY(); pageDrag = false;
            return false;
        }
        if (event.getActionMasked() != android.view.MotionEvent.ACTION_MOVE || scroll == null || event.getPointerCount() > 1) return false;
        float dy = event.getY() - touchY;
        if (Math.abs(dy) <= android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop()
                || Math.abs(dy) < Math.abs(event.getX() - touchX)) return false;
        boolean overlay = touchY >= workspace.getTop() + footer.getTop()
                || topBarView != null && topBarView.getParent() != null && touchY < workspace.getTop() + topBarView.getBottom();
        if (!overlay && (scroll.canScrollVertically(1) || scroll.canScrollVertically(-1))) return false;
        pageDrag = true; touchY = event.getY();
        velocity = android.view.VelocityTracker.obtain(); velocity.addMovement(event);
        return true;
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(android.view.MotionEvent event) {
        if (!pageDrag) return super.onTouchEvent(event);
        velocity.addMovement(event);
        int action = event.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_MOVE) {
            scroll.scrollBy(0, Math.round(touchY - event.getY())); touchY = event.getY();
        } else if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
            if (action == android.view.MotionEvent.ACTION_UP) {
                velocity.computeCurrentVelocity(1000);
                scroll.fling(-Math.round(velocity.getYVelocity()));
            }
            velocity.recycle(); velocity = null; pageDrag = false;
        }
        return true;
    }
    public boolean navigateBack() {
        if (subPage != 0) { closePage(); return true; }
        if (tab == 3) { select(settingsReturnTab); return true; }
        if (tab == 0) return false;
        select(0); return true;
    }
    @Override protected void onDetachedFromWindow() {
        if (recordMotion != null) { recordMotion.cancel(); recordMotion = null; }
        if (glowMotion != null) { glowMotion.cancel(); glowMotion = null; }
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
        if (different) { tab = 1; entrance = true; build(); }
        else if (tab == 1) { appendMessages(); updateControls(); }
    }
    public void showTranscript(RecordingStore.Entry entry) {
        actions.leaveTranscript(); playback = false;
        boolean same = tab == 1 && transcript != null && transcript.id.equals(entry.id);
        transcript = entry; liveStatus = ""; tab = 1;
        if (same) rebuildKeepingScroll(); else { entrance = true; build(); }
    }
    private void select(int index) {
        if (tab == index) { if (subPage != 0) { subParent = 0; closePage(); } return; }
        boolean returning = tab == 3 && index == settingsReturnTab;
        if (index == 3) {
            settingsReturnTab = tab;
            settingsReturnScroll = scroll == null ? 0 : scroll.getScrollY();
            settingsReturnBottom = scroll != null && !scroll.canScrollVertically(1);
        }
        actions.leaveTranscript(); playback = false;
        tab = index; subPage = subParent = 0; entrance = true; build();
        if (returning) {
            ScrollView target = scroll;
            target.post(() -> {
                if (index == 1 && settingsReturnBottom) target.fullScroll(FOCUS_DOWN);
                else target.scrollTo(0, settingsReturnScroll);
            });
        }
    }
    private void build() {
        BG = AppTheme.BG; SURFACE = AppTheme.SURFACE; SELECTED = AppTheme.SELECTED; INK = AppTheme.INK; MUTED = AppTheme.MUTED;
        ACCENT = AppTheme.ACCENT;
        if (recordMotion != null) { recordMotion.cancel(); recordMotion = null; }
        SettingsPages pages = subPage == 0 ? null : new SettingsPages(this);
        removeAllViews();
        circularRecord = null;
        recordButton = importButton = null;
        modelFill = modelRest = null; modelProgressLabel = null; modelCancelButton = null;
        clock = state = modelCopy = null; messages = null; shownSegments = 0; shownContent.clear();
        processingDots = null;
        liveArtwork = null;
        headerAvatar = profileAvatar = null;
        if (glowMotion != null) { glowMotion.cancel(); glowMotion = null; }
        WorkspaceBackground backdrop = new WorkspaceBackground(dp(457));
        float glowTarget = tab == 1 ? 1f : 0f;
        boolean motion = AppTheme.motion();
        if (motion && glow != glowTarget) {
            glowMotion = android.animation.ValueAnimator.ofFloat(glow, glowTarget);
            glowMotion.setDuration(420);
            glowMotion.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
            glowMotion.addUpdateListener(animation -> { glow = (float) animation.getAnimatedValue(); backdrop.setGlow(glow); });
            glowMotion.start();
        } else glow = glowTarget;
        backdrop.setGlow(glow);
        setBackground(backdrop);
        workspace = new FrameLayout(getContext());
        addView(workspace, new LayoutParams(-1, 0, 1f));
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
        MaterialButton models = button(getContext().getString(tab == 1 ? R.string.ws_new_chat : R.string.ws_models), true); models.setTextSize(17);
        models.setPadding(dp(22), 0, dp(22), 0);
        if (tab == 1) {
            models.setIconResource(R.drawable.ic_dock_plus); models.setIconPadding(dp(6)); models.setIconSize(dp(18));
            models.setPadding(dp(16), 0, dp(20), 0);
            models.setEnabled(transcript != null && !recording && !busy);
            models.setTextColor(ON); models.setIconTint(ColorStateList.valueOf(ON));
            models.setAlpha(models.isEnabled() ? 1f : .45f);
            models.setOnClickListener(v -> newChat());
        } else models.setOnClickListener(v -> openModelsPage(null));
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
        page = column(); page.setPadding(dp(17), dp(subPage != 0 ? 8 : tab == 3 ? 11 : tab == 1 ? 25 : 16), dp(17), dp(20));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        workspace.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        footer = column();
        if (!bannerTitle.isEmpty() || !bannerMessage.isEmpty()) addBanner();
        if (pages != null) pages.fill(page, subPage); else if (tab == 0) home(); else if (tab == 1) conversation(); else if (tab == 2) library(); else settings();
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
        final View topBar = pages != null ? pages.header(subPage) : header;
        topBarView = topBar;
        topBar.setPadding(topBar.getPaddingLeft(), topBar.getPaddingTop() + insetTop, topBar.getPaddingRight(), topBar.getPaddingBottom());
        footer.setPadding(0, 0, 0, insetBottom);
        if (pages != null || tab != 3) workspace.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        workspace.addView(footer, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        final boolean settingsPage = tab == 3 && pages == null;
        View.OnLayoutChangeListener resize = (v, l, t, r, b, ol, ot, or, ob) -> {
            int top = settingsPage ? insetTop : topBar.getHeight();
            int bottom = footer.getHeight();
            if (contentScroll.getPaddingTop() != top || contentScroll.getPaddingBottom() != bottom) {
                contentScroll.setPadding(0, top, 0, bottom);
                contentScroll.setEdges(top + dp(22), bottom + dp(22));
            }
            topGlass.setBandHeight(top + dp(22));
            bottomGlass.setBandHeight(bottom + dp(22));
        };
        topBar.addOnLayoutChangeListener(resize); footer.addOnLayoutChangeListener(resize);
        if (entrance && motion) {
            LinearLayout list = tab == 1 && subPage == 0 && messages != null ? messages : page;
            int order = 0;
            for (int i = 0; i < list.getChildCount() && order < 10; i++) {
                View child = list.getChildAt(i);
                if (child.getClass() == View.class || child.getVisibility() != VISIBLE) continue;
                child.setAlpha(0f); child.setTranslationY(dp(14));
                child.animate().alpha(1f).translationY(0f).setStartDelay(order++ * 32L).setDuration(260)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f)).start();
            }
            if (liveArtwork != null) { liveArtwork.setAlpha(0f); liveArtwork.animate().alpha(.4f).setDuration(320).start(); }
            if (subPage != shownSubPage) {
                topBar.setAlpha(0f); topBar.setTranslationY(-dp(6));
                topBar.animate().alpha(1f).translationY(0f).setDuration(220).start();
            }
        }
        entrance = false; shownSubPage = subPage;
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
        recordButton.setOnClickListener(v -> {
            if (!modelsReady) openModelsPage(null);
            else actions.record();
        });
        recordButton.setMinHeight(dp(60));
        copy.addView(recordButton, new LayoutParams(-1, -2)); hero.addView(copy);
        page.addView(hero, new LayoutParams(-1, -2)); gap(page, 20);
        LinearLayout help = settingsCard();
        help.addView(helpRow(getContext().getString(R.string.ws_privacy), getContext().getString(R.string.ws_privacy_subtitle), 4, () -> openPage(SettingsPages.PRIVACY)));
        View divider = new View(getContext()); divider.setBackgroundColor(AppTheme.LINE);
        LayoutParams line = new LayoutParams(-1, dp(1)); line.leftMargin = dp(100); line.rightMargin = dp(14); help.addView(divider, line);
        help.addView(helpRow(getContext().getString(R.string.ws_faq), getContext().getString(R.string.ws_faq_subtitle), 5, () -> openPage(SettingsPages.FAQ)));
        cardEdges(help); page.addView(help, new LayoutParams(-1, -2));
    }
    private void addImport(LinearLayout parent, boolean compact) {
        importButton = button(getContext().getString(R.string.ws_import), true);
        importButton.setTextSize(compact ? 17 : 20); importButton.setMinHeight(dp(60));
        importButton.setBackgroundTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}}, new int[]{AppTheme.OFF, ACCENT}));
        importButton.setIconResource(R.drawable.ic_lucide_upload);
        importButton.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        importButton.setIconPadding(dp(10));
        importButton.setOnClickListener(v -> actions.importAudio());
        parent.addView(importButton, new LayoutParams(-1, -2));
    }
    private View helpRow(String title, String subtitle, int icon, Runnable action) {
        LinearLayout row = row(); row.setPadding(dp(20), dp(7), dp(14), dp(7)); row.setMinimumHeight(dp(74));
        row.setBackground(rowSurface());
        android.widget.ImageView image = new android.widget.ImageView(getContext());
        image.setImageResource(icon == 4 ? R.drawable.figma_members : R.drawable.figma_crown);
        image.setPadding(dp(6), dp(6), dp(6), dp(6));
        image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        image.setBackground(surface(ACCENT, 25)); row.addView(image, new LayoutParams(dp(50), dp(50)));
        LinearLayout labels = column(); labels.setPadding(dp(22), 0, dp(4), 0);
        labels.addView(text(title, 17, INK, true)); labels.addView(text(subtitle, 15, MUTED, false));
        row.addView(labels, new LayoutParams(0, -2, 1)); row.addView(image(R.drawable.figma_chevron), new LayoutParams(dp(20), dp(20)));
        row.setOnClickListener(v -> action.run()); row.setFocusable(true);
        return row;
    }
    void openPage(int value) {
        if (subPage == 0) subReturnScroll = scroll == null ? 0 : scroll.getScrollY();
        subParent = subPage; subPage = value; entrance = true; build();
    }
    void closePage() {
        subPage = subParent; subParent = 0; entrance = true; build();
        if (subPage != 0) return;
        ScrollView target = scroll;
        target.post(() -> target.scrollTo(0, subReturnScroll));
    }
    void openModels() { openModelsPage(null); }
    void openExportPage(String title, String body) {
        exportTitle = title == null || title.trim().isEmpty() ? getContext().getString(R.string.op_new_recording) : title.trim();
        exportBody = body == null ? "" : body;
        exportStatus = "";
        exportStatusError = false;
        openPage(SettingsPages.EXPORT);
    }
    void openAccountPage() {
        accountStatus = "";
        accountStatusError = false;
        openPage(SettingsPages.ACCOUNT);
    }
    public void refreshSettings() { rebuildKeepingScroll(); }
    MaterialButton pageButton(String label, boolean primary) { return button(label, primary); }
    boolean isModelsReady() { return modelsReady; }
    boolean isModelDownloading() { return modelDownloading; }
    boolean isModelCancelling() { return modelCancelling; }
    int modelDownloadPercent() { return modelDownloadPercent; }
    String modelDownloadDetail() { return modelDownloadDetail; }
    String modelNotice() { return modelNotice; }
    boolean modelNoticeError() { return modelNoticeError; }
    String modelRemainingText() { return modelRemainingText; }
    String modelTotalText() { return modelTotalText; }
    boolean hasPartialModelDownload() { return modelPartial; }
    String modelStorageSummary() { return modelStatus; }
    void triggerModelDownload() { actions.startModelDownload(pendingRecordingId); }
    void triggerModelCancel() { actions.cancelModelDownload(); }
    void bindModelProgressViews(View fill, View rest, TextView detail, MaterialButton cancel) {
        modelFill = fill; modelRest = rest; modelProgressLabel = detail; modelCancelButton = cancel;
    }
    String exportTitle() { return exportTitle; }
    String exportStatus() { return exportStatus; }
    boolean exportStatusError() { return exportStatusError; }
    void triggerExportShare() { actions.shareChat(exportTitle, exportBody); }
    void triggerExportFile() { actions.saveChatToFile(exportTitle, exportBody); }
    boolean isLocalMode() { return localMode; }
    String accountName() { return userName; }
    String accountAvatarUrl() { return accountAvatarUrl; }
    boolean isWorkspaceBusy() { return busy || recording; }
    String accountStatus() { return accountStatus; }
    boolean accountStatusError() { return accountStatusError; }
    void triggerAccountConfirm() {
        if (localMode) actions.openLoginScreen();
        else actions.confirmSignOut();
    }
    private void addBanner() {
        LinearLayout card = column(); card.setBackground(surface(SURFACE, 28));
        card.setPadding(dp(18), dp(14), dp(18), dp(14));
        if (!bannerTitle.isEmpty()) card.addView(text(bannerTitle, 16, INK, true));
        if (!bannerMessage.isEmpty()) {
            TextView body = text(bannerMessage, 14, MUTED, false);
            body.setLineSpacing(0, 1.18f);
            if (!bannerTitle.isEmpty()) body.setPadding(0, dp(4), 0, 0);
            card.addView(body);
        }
        MaterialButton ok = button(getContext().getString(R.string.op_ok), false);
        ok.setBackgroundTintList(ColorStateList.valueOf(AppTheme.OFF));
        ok.setMinHeight(dp(42)); ok.setTextSize(14);
        ok.setPadding(dp(18), dp(8), dp(18), dp(8));
        ok.setOnClickListener(v -> { bannerTitle = ""; bannerMessage = ""; rebuildKeepingScroll(); });
        LayoutParams okParams = new LayoutParams(-2, -2);
        okParams.topMargin = dp(10);
        okParams.gravity = Gravity.END;
        card.addView(ok, okParams);
        page.addView(card, new LayoutParams(-1, -2)); gap(page, 12);
    }
    void toggleBackground(boolean overlay) {
        boolean on = !(overlay ? RecordingService.overlay(getContext()) : RecordingService.enabled(getContext()));
        if (overlay) RecordingService.setOverlay(getContext(), on); else RecordingService.setEnabled(getContext(), on);
        if (on) actions.backgroundAccess(overlay);
        rebuildKeepingScroll();
    }
    TextView pageText(String value, int size, int color, boolean bold) { return text(value, size, color, bold); }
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
        models.setOnClickListener(v -> openModelsPage(null));
        profile.addView(models, new LayoutParams(-1, -2));
        page.addView(profile, new LayoutParams(-1, -2)); gap(page, 10);

        LinearLayout service = settingsCard();
        service.addView(settingsRow(getContext().getString(R.string.ws_api_costs), 0, () -> openPage(SettingsPages.COSTS)));
        settingsDivider(service);
        service.addView(settingsRow(getContext().getString(R.string.ws_support), R.drawable.figma_support, () -> openPage(SettingsPages.SUPPORT)));
        cardEdges(service); page.addView(service, new LayoutParams(-1, -2)); gap(page, 10);

        LinearLayout preferences = settingsCard();
        preferences.addView(settingsRow(getContext().getString(R.string.ws_appearance), R.drawable.figma_appearance, () -> openPage(SettingsPages.APPEARANCE)));
        settingsDivider(preferences);
        preferences.addView(settingsRow(getContext().getString(R.string.ws_background), R.drawable.ic_lucide_mic, () -> openPage(SettingsPages.BACKGROUND)));
        settingsDivider(preferences);
        preferences.addView(settingsRow(getContext().getString(R.string.ws_change_language), R.drawable.figma_language, () -> AppLanguage.toggle(getContext())));
        cardEdges(preferences); page.addView(preferences, new LayoutParams(-1, -2)); gap(page, 20);
        MaterialButton accountAction = button(getContext().getString(localMode ? R.string.op_sign_in_title : R.string.ws_sign_out), localMode);
        accountAction.setMinHeight(dp(60));
        accountAction.setTextSize(20);
        if (!localMode) { accountAction.setBackgroundTintList(ColorStateList.valueOf(0xFFFF453A)); accountAction.setTextColor(ON); }
        accountAction.setOnClickListener(v -> openAccountPage());
        page.addView(accountAction, new LayoutParams(-1, -2));
    }
    LinearLayout settingsCard() {
        LinearLayout card = column(); card.setBackground(surface(SURFACE, 40));
        card.setClipToOutline(true); return card;
    }
    void cardEdges(LinearLayout card) {
        View first = card.getChildAt(0), last = card.getChildAt(card.getChildCount() - 1);
        first.setPadding(first.getPaddingLeft(), first.getPaddingTop() + dp(8), first.getPaddingRight(), first.getPaddingBottom());
        first.setMinimumHeight(first.getMinimumHeight() + dp(8));
        last.setPadding(last.getPaddingLeft(), last.getPaddingTop(), last.getPaddingRight(), last.getPaddingBottom() + dp(8));
        last.setMinimumHeight(last.getMinimumHeight() + dp(8));
    }
    void settingsDivider(LinearLayout card) {
        View divider = new View(getContext()); divider.setBackgroundColor(AppTheme.LINE);
        LayoutParams params = new LayoutParams(-1, dp(1)); params.leftMargin = dp(100); params.rightMargin = dp(14);
        card.addView(divider, params);
    }
    android.graphics.drawable.StateListDrawable rowSurface() {
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, surface(AppTheme.PRESSED, 0));
        states.addState(new int[]{android.R.attr.state_focused}, surface(AppTheme.PRESSED, 0));
        states.addState(new int[]{}, surface(android.graphics.Color.TRANSPARENT, 0));
        if (AppTheme.motion()) { states.setEnterFadeDuration(100); states.setExitFadeDuration(160); }
        return states;
    }
    View settingsRow(String title, int resource, Runnable action) {
        LinearLayout row = row(); row.setPadding(dp(20), dp(7), dp(14), dp(7));
        row.setMinimumHeight(dp(74)); row.setBackground(rowSurface());
        View icon;
        if (resource == 0) {
            TextView dollar = text(getContext().getString(R.string.ws_currency_icon), 32, ON, true); dollar.setGravity(Gravity.CENTER); icon = dollar;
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
            languages.setBackground(surface(AppTheme.OFF, 24));
            TextView ru = text("RU", 13, english ? INK : ON, true);
            TextView en = text("EN", 13, english ? ON : INK, true);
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
        if (busy && !recording) {
            MaterialButton cancel = button(getContext().getString(R.string.ws_cancel_processing), false);
            cancel.setOnClickListener(v -> actions.cancelTranscription());
            page.addView(cancel, new LayoutParams(-1, -2)); gap(page, 16);
        }
        messages = column(); page.addView(messages, new LayoutParams(-1, -2)); appendMessages();
        RecordingStore.Entry shown = transcript;
        if (shown != null && !recording && !busy && !exportText(shown).isEmpty()) {
            MaterialButton export = button(getContext().getString(R.string.ws_export_chat), false);
            export.setIconResource(R.drawable.ic_lucide_upload); export.setIconPadding(dp(8));
            export.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
            export.setOnClickListener(v -> openExportPage(shown.title, exportHeader(shown) + exportText(shown)));
            gap(page, 5); page.addView(export, new LayoutParams(-1, -2));
        }
        LinearLayout indicator = row();
        indicator.setGravity(Gravity.CENTER);
        indicator.setBackground(surface(SURFACE, 20));
        indicator.setContentDescription(getContext().getString(R.string.ws_recognition_running));
        for (int color : AppTheme.light ? new int[]{0xFFC4C4C6, 0xFF99999F, INK} : new int[]{0xFF99999F, 0xFFC4C4C6, INK}) {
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
        boolean follow = (recording || busy) && !scroll.canScrollVertically(1);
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
            String speaker = speakerName(segment);
            LinearLayout bubble = column(); bubble.setPadding(dp(13), dp(11), dp(13), dp(12));
            bubble.setBackground(surface(right ? ACCENT : SURFACE, 25));
            bubble.addView(text(speaker, 10, right ? 0x8FFFFFFF : MUTED, true)); gap(bubble, 4);
            TextView body = text(segment.text.trim(), 20, right ? ON : INK, true); body.setTextIsSelectable(true); body.setLineSpacing(0, 1f);
            bubble.addView(body, new LayoutParams(-1, -2));
            int available = (getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels)
                    - getPaddingLeft() - getPaddingRight();
            int bubbleWidth = Math.min(available - dp(34), Math.round(available * (278f / 402f)));
            if (getResources().getConfiguration().fontScale > 1.3f) bubbleWidth = available - dp(34);
            wrapper.addView(bubble, new LayoutParams(Math.max(dp(1), bubbleWidth), -2));
            LayoutParams spacing = new LayoutParams(-1, -2); spacing.bottomMargin = dp(11);
            messages.addView(wrapper, spacing);
            if (recording && AppTheme.motion()) { wrapper.setAlpha(0); wrapper.animate().alpha(1).setDuration(180).start(); }
        }
        if (follow) { ScrollView target = scroll; target.post(() -> target.fullScroll(FOCUS_DOWN)); }
    }
    private String speakerName(RecordingStore.Segment segment) {
        String speaker = segment.speaker == null || segment.speaker.isEmpty() ? getContext().getString(R.string.ws_speech)
                : segment.speaker.matches("[0-9]+") ? getContext().getString(R.string.ws_speaker, segment.speaker) : segment.speaker;
        if (speaker.startsWith("Спикеры ")) speaker = getContext().getString(R.string.ws_speakers, speaker.substring(8));
        return speaker;
    }
    private String exportHeader(RecordingStore.Entry entry) {
        StringBuilder text = new StringBuilder(entry.title == null ? "" : entry.title.trim());
        if (entry.createdAt > 0) text.append(text.length() > 0 ? "\n" : "").append(java.text.DateFormat.getDateTimeInstance(
                java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT, getResources().getConfiguration().getLocales().get(0))
                .format(new java.util.Date(entry.createdAt)));
        return text.length() > 0 ? text.append("\n\n").toString() : "";
    }
    private String exportText(RecordingStore.Entry entry) {
        StringBuilder text = new StringBuilder();
        for (RecordingStore.Segment segment : entry.segments) {
            if (segment == null || segment.text == null || segment.text.trim().isEmpty()) continue;
            text.append('[').append(time(segment.startMs)).append("] ").append(speakerName(segment)).append(": ")
                    .append(segment.text.trim()).append('\n');
        }
        return text.toString();
    }
    private String segmentKey(RecordingStore.Segment segment) {
        return segment == null ? "" : segment.startMs + "|" + segment.speaker + "|" + segment.text;
    }
    private void library() {
        List<RecordingStore.Entry> items = LibraryPage.visible(entries);
        boolean compact = getResources().getConfiguration().fontScale > 1.3f
                || getResources().getConfiguration().screenWidthDp < 360;
        if (items.isEmpty()) { libraryEmpty(compact); return; }
        long total = 0;
        for (RecordingStore.Entry entry : items) total += Math.max(0, entry.durationMs);
        String count = getResources().getQuantityString(R.plurals.lib_count, items.size(), items.size());
        LinearLayout top = column(); top.setBackground(surface(SURFACE, 40));
        top.setPadding(dp(12), dp(18), dp(12), dp(14));
        LinearLayout identity = row(); identity.setPadding(dp(6), 0, dp(9), 0);
        identity.addView(libraryBadge(R.drawable.library_waveform, ACCENT), new LayoutParams(dp(50), dp(50)));
        LinearLayout labels = column(); labels.setPadding(dp(13), 0, 0, 0);
        labels.addView(text(getContext().getString(R.string.ws_library), 23, INK, true));
        labels.addView(text(total > 0 ? getContext().getString(R.string.lib_summary, count, LibraryPage.duration(total)) : count, 15, MUTED, false));
        identity.addView(labels, new LayoutParams(0, -2, 1));
        top.addView(identity, new LayoutParams(-1, -2)); gap(top, 15);
        addImport(top, compact);
        page.addView(top, new LayoutParams(-1, -2));
        long now = System.currentTimeMillis();
        java.util.TimeZone zone = java.util.TimeZone.getDefault();
        LinearLayout card = null; long shownDay = 0;
        for (RecordingStore.Entry entry : items) {
            long day = entry.createdAt > 0 ? LibraryPage.dayStart(entry.createdAt, zone) : 0;
            String dayLabel = libraryDay(entry.createdAt, now, zone);
            if (card == null || day != shownDay) {
                if (card != null) cardEdges(card);
                shownDay = day;
                if (dayLabel.isEmpty()) gap(page, 10);
                else {
                    TextView heading = text(dayLabel, 15, MUTED, true);
                    heading.setPadding(dp(20), dp(18), dp(20), dp(8));
                    if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
                    page.addView(heading, new LayoutParams(-1, -2));
                }
                card = settingsCard(); page.addView(card, new LayoutParams(-1, -2));
            } else {
                View divider = new View(getContext()); divider.setBackgroundColor(AppTheme.LINE);
                LayoutParams line = new LayoutParams(-1, dp(1)); line.leftMargin = dp(compact ? 84 : 100); line.rightMargin = dp(14);
                card.addView(divider, line);
            }
            card.addView(libraryRow(entry, dayLabel, compact));
        }
        cardEdges(card);
    }
    private void libraryEmpty(boolean compact) {
        LinearLayout hero = column(); hero.setBackground(surface(SURFACE, 40)); hero.setClipToOutline(true);
        android.widget.ImageView art = image(R.drawable.library_empty_art);
        art.setBackgroundColor(ACCENT);
        art.setPadding(0, dp(compact ? 30 : 42), 0, dp(compact ? 30 : 42));
        hero.addView(art, new LayoutParams(-1, dp(compact ? 124 : 160)));
        LinearLayout copy = column(); copy.setPadding(dp(12), dp(7), dp(12), dp(14));
        copy.addView(text(getContext().getString(R.string.lib_empty_title), 20, INK, true)); gap(copy, 3);
        copy.addView(text(getContext().getString(R.string.lib_empty_text), 13, MUTED, false));
        gap(copy, 15);
        addImport(copy, compact); hero.addView(copy);
        page.addView(hero, new LayoutParams(-1, -2));
    }
    private String libraryDay(long createdAt, long now, java.util.TimeZone zone) {
        if (createdAt <= 0) return "";
        long days = LibraryPage.daysAgo(createdAt, now, zone);
        if (days == 0) return getContext().getString(R.string.lib_today);
        if (days == 1) return getContext().getString(R.string.lib_yesterday);
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        return new java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale,
                LibraryPage.sameYear(createdAt, now, zone) ? "dMMMM" : "dMMMMy"), locale).format(new java.util.Date(createdAt));
    }
    private android.widget.ImageView libraryBadge(int resource, int color) {
        android.widget.ImageView badge = image(resource);
        badge.setPadding(dp(13), dp(13), dp(13), dp(13));
        badge.setBackground(surface(color, 25));
        if (color != ACCENT && AppTheme.light) badge.setImageTintList(ColorStateList.valueOf(MUTED));
        return badge;
    }
    private View libraryRow(RecordingStore.Entry entry, String day, boolean compact) {
        int kind = LibraryPage.state(entry);
        String title = entry.title == null || entry.title.trim().isEmpty()
                ? getContext().getString(R.string.ws_conversation) : entry.title.trim();
        String status = getContext().getString(kind == LibraryPage.TEXT ? R.string.ws_with_text
                : kind == LibraryPage.PROCESSING ? R.string.ws_processing
                : kind == LibraryPage.NO_SPEECH ? R.string.lib_state_no_speech
                : kind == LibraryPage.UNFINISHED ? R.string.lib_state_unfinished : R.string.ws_audio);
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        String clockTime = entry.createdAt <= 0 ? "" : new java.text.SimpleDateFormat(
                android.text.format.DateFormat.is24HourFormat(getContext()) ? "HH:mm" : "h:mm a", locale)
                .format(new java.util.Date(entry.createdAt));
        String length = entry.durationMs > 0 ? LibraryPage.duration(entry.durationMs) : "";
        String meta = status, spoken = title;
        if (!length.isEmpty()) meta = length + " · " + meta;
        if (!clockTime.isEmpty()) meta = clockTime + " · " + meta;
        if (!day.isEmpty()) spoken += ", " + day;
        spoken += ", " + meta.replace(" · ", ", ");
        LinearLayout row = row(); row.setPadding(dp(compact ? 14 : 20), dp(9), dp(14), dp(9));
        row.setMinimumHeight(dp(74)); row.setBackground(rowSurface());
        row.addView(libraryBadge(kind == LibraryPage.TEXT ? R.drawable.library_text
                : kind == LibraryPage.PROCESSING ? R.drawable.library_clock : R.drawable.library_waveform,
                kind == LibraryPage.TEXT ? ACCENT : AppTheme.OFF), new LayoutParams(dp(50), dp(50)));
        LinearLayout labels = column(); labels.setPadding(dp(compact ? 12 : 22), 0, dp(4), 0);
        TextView name = text(title, 17, INK, true);
        name.setMaxLines(2); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(name, new LayoutParams(-1, -2));
        android.text.SpannableString styled = new android.text.SpannableString(meta);
        if (kind == LibraryPage.TEXT || kind == LibraryPage.PROCESSING)
            styled.setSpan(new android.text.style.ForegroundColorSpan(ACCENT), meta.length() - status.length(),
                    meta.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView details = text("", 15, MUTED, false); details.setText(styled);
        LayoutParams detailsParams = new LayoutParams(-1, -2); detailsParams.topMargin = dp(2);
        labels.addView(details, detailsParams);
        row.addView(labels, new LayoutParams(0, -2, 1));
        row.addView(image(R.drawable.figma_chevron), new LayoutParams(dp(20), dp(20)));
        row.setContentDescription(spoken);
        row.setFocusable(true);
        row.setOnClickListener(v -> actions.openRecording(entry.id));
        boolean enabled = !recording && !busy;
        row.setEnabled(enabled); row.setAlpha(enabled ? 1f : .45f);
        return row;
    }
    private void newChat() {
        actions.leaveTranscript();
        transcript = null; playback = false; liveStatus = ""; entrance = true; build();
    }
    private void navigation() {
        LinearLayout outer = column();
        boolean fixedDock = tab == 1 || recordReveal > .001f;
        int side = fixedDock ? 3 : 42;
        outer.setPadding(dp(side), dp(8), dp(side), dp(16));
        outer.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout dock = new NavigationDock(); dock.setPadding(dp(4), dp(4), dp(4), dp(4));
        GradientDrawable outline = surface(AppTheme.DOCK, 48); outline.setStroke(dp(1), AppTheme.STROKE);
        dock.setBackground(outline);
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
        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        boolean wide = screenWidthDp > 500;
        int dockWidth = wide ? dp(340) : dp(Math.max(1, screenWidthDp - 84));
        int barWidth = dockWidth + dp(78);
        FrameLayout.LayoutParams dockParams = new FrameLayout.LayoutParams(
                fixedDock ? dockWidth : -1, -2,
                fixedDock ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
        MaterialButton record = button("", false);
        record.setPadding(0, 0, 0, 0);
        record.setMinHeight(0); record.setMinimumHeight(0);
        record.setIconPadding(0); record.setIconSize(dp(26));
        record.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        record.setCornerRadius(dp(35));
        record.setStrokeWidth(dp(1));
        record.setStrokeColor(ColorStateList.valueOf(AppTheme.STROKE));
        record.setIconTint(ColorStateList.valueOf(MUTED));
        record.setOnClickListener(v -> {
            if (transcript != null && !recording) actions.playRecording(transcript.id, 0); else actions.record();
        });
        circularRecord = record;
        FrameLayout.LayoutParams recordParams = new FrameLayout.LayoutParams(dp(70), dp(70), Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        // Keep the dock's slots fixed-width while it slides left for the record button.
        bar.addView(dock, dockParams);
        bar.addView(record, recordParams);
        outer.addView(bar, new LayoutParams(wide ? (fixedDock ? barWidth : dockWidth) : -1, -2));
        Runnable position = () -> {
            int diameter = dock.getHeight() > 0 ? dock.getHeight() : dp(70);
            float growth = Math.min(1f, recordReveal / .82f);
            growth = growth * growth * (3f - 2f * growth);
            float separation = Math.max(0f, (recordReveal - .72f) / .28f);
            separation = separation * separation * (3f - 2f * separation);
            int size = Math.max(1, Math.round(diameter * growth));
            int gap = Math.round(dp(8) * separation);
            recordParams.width = size; recordParams.height = size;
            record.setLayoutParams(recordParams);
            record.setCornerRadius(size / 2);
            record.setIconSize(Math.max(1, Math.round(dp(26) * growth)));
            if (fixedDock) {
                int availableShift = bar.getWidth() > 0
                        ? Math.max(0, bar.getWidth() - dock.getWidth()) : dp(78);
                dock.setTranslationX(-availableShift / 2f * Math.max(0f, Math.min(1f, recordReveal)));
                record.setTranslationX(0);
            } else {
                int overlap = Math.round(dp(3) * growth * (1f - separation));
                dockParams.rightMargin = Math.max(0, size + gap - overlap);
                dock.setLayoutParams(dockParams);
                dock.setTranslationX(0);
                record.setTranslationX(0);
            }
            record.setVisibility(recordReveal <= 0 ? INVISIBLE : VISIBLE);
            record.setEnabled(tab == 1 && (recording || !busy));
            record.setImportantForAccessibility(tab == 1 ? IMPORTANT_FOR_ACCESSIBILITY_YES : IMPORTANT_FOR_ACCESSIBILITY_NO);
        };
        dock.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> position.run());
        bar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> position.run());
        position.run();
        float target = tab == 1 ? 1f : 0f;
        if (AppTheme.motion() && Math.abs(recordReveal - target) > .001f) {
            recordMotion = android.animation.ValueAnimator.ofFloat(recordReveal, target);
            recordMotion.setDuration(320);
            recordMotion.setInterpolator(new android.view.animation.PathInterpolator(.4f, 0f, .2f, 1f));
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
            if (!AppTheme.motion() || Math.abs(navigationPosition - destination) < .001f) {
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
        boolean textless = transcript != null && transcript.segments.isEmpty();
        if (liveArtwork != null) {
            ((TextView) liveArtwork).setText(getContext().getString(textless ? R.string.ws_no_text_found : R.string.ws_live_empty_hint));
            liveArtwork.setVisibility(!recording && !busy && (transcript == null || textless) ? VISIBLE : GONE);
        }
        if (circularRecord != null) {
            boolean listen = transcript != null && !recording, lit = recording || listen && playback;
            circularRecord.setIconResource(lit ? R.drawable.ic_dock_stop : listen ? R.drawable.ic_dock_play : R.drawable.ic_lucide_mic);
            circularRecord.setBackgroundTintList(ColorStateList.valueOf(lit ? ACCENT : AppTheme.DOCK));
            circularRecord.setIconTint(ColorStateList.valueOf(lit ? ON : listen ? ACCENT : MUTED));
            circularRecord.setContentDescription(getContext().getString(recording ? R.string.ws_stop_recording
                    : listen ? (playback ? R.string.ws_stop : R.string.ws_listen) : R.string.ws_start_recording));
            circularRecord.setEnabled(tab == 1 && (recording || !busy));
        }
        if (processingDots != null) processingDots.setVisibility(
                (recording || busy) && !isRecognitionUnavailable() ? VISIBLE : GONE);
        if (recordButton != null) {
            boolean downloadAction = tab == 0 && !recording && !modelsReady;
            recordButton.setEnabled(downloadAction || recording || !busy);
            String label = recording ? getContext().getString(R.string.ws_stop_recording)
                    : downloadAction ? (modelDownloading ? getContext().getString(R.string.ws_downloading_progress, modelDownloadPercent)
                            : modelPartial ? getContext().getString(R.string.op_resume_download)
                            : getContext().getString(R.string.ws_download_models_action))
                    : getContext().getString(tab == 0 ? R.string.ws_try : R.string.ws_start_recording);
            recordButton.setText(label);
            recordButton.setContentDescription(downloadAction ? label
                    : getContext().getString(recording ? R.string.ws_save_recording : R.string.ws_start_recording));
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
                    : "";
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
        view.setElevation(0);
        android.animation.StateListAnimator press = new android.animation.StateListAnimator();
        for (int pressed = 1; pressed >= 0; pressed--) {
            android.animation.AnimatorSet scale = new android.animation.AnimatorSet();
            float size = pressed == 1 ? .96f : 1f;
            scale.playTogether(android.animation.ObjectAnimator.ofFloat(view, View.SCALE_X, size),
                    android.animation.ObjectAnimator.ofFloat(view, View.SCALE_Y, size));
            scale.setDuration(pressed == 1 ? 90 : 160);
            press.addState(pressed == 1 ? new int[]{android.R.attr.state_pressed, android.R.attr.state_enabled} : new int[]{}, scale);
        }
        view.setStateListAnimator(AppTheme.motion() ? press : null);
        view.setPadding(dp(18), dp(14), dp(18), dp(14));
        view.setBackgroundTintList(ColorStateList.valueOf(primary ? ACCENT : SURFACE));
        ColorStateList colors = new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{MUTED, primary ? ON : INK});
        view.setTextColor(colors); view.setIconTint(colors); view.setIconSize(dp(22));
        view.setStrokeWidth(0);
        view.setRippleColor(ColorStateList.valueOf(primary ? 0x28FFFFFF : AppTheme.RIPPLE));
        return view;
    }
    private android.graphics.drawable.Drawable lightRipple(int color, int radius) {
        return new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(AppTheme.RIPPLE),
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
        private final int gradientHeight;
        private final android.graphics.Paint paint = new android.graphics.Paint(), glowPaint = new android.graphics.Paint();
        private float glow;
        WorkspaceBackground(int gradientHeight) { this.gradientHeight = gradientHeight; paint.setColor(BG); }
        void setGlow(float value) { glow = value; invalidateSelf(); }
        @Override protected void onBoundsChange(android.graphics.Rect bounds) {
            glowPaint.setShader(new android.graphics.LinearGradient(0, bounds.top, 0,
                    bounds.top + gradientHeight,
                    ACCENT, ACCENT & 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP));
        }
        @Override public void draw(android.graphics.Canvas canvas) {
            canvas.drawRect(getBounds(), paint);
            if (glow <= 0f) return;
            glowPaint.setAlpha(Math.round(255 * glow));
            canvas.drawRect(getBounds().left, getBounds().top, getBounds().right, getBounds().top + gradientHeight, glowPaint);
        }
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
