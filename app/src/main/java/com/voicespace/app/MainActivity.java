package com.voicespace.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Direct, accessible provider choice. No account is created until auth is configured. */
public final class MainActivity extends Activity {
    private ConceptBackgroundView background;
    private AuthClient authClient;
    private AuthController auth;
    private boolean accountVisible;
    private boolean selectedGoogle;
    private boolean providerSelected;
    private boolean returnToWorkspace;
    private boolean signedOutFlow;
    private Button start;
    private LinearLayout statusBox;
    private TextView statusTitle, statusMessage;
    private Button statusAction;
    private android.widget.ProgressBar statusProgress;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLanguage.wrap(base));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        selectedGoogle = state != null && state.getBoolean("selected_google", false);
        providerSelected = state != null && state.getBoolean("provider_selected", false);
        if (!getSharedPreferences("onboarding", MODE_PRIVATE).getBoolean("complete", false)) {
            startActivity(new android.content.Intent(this, OnboardingActivity.class));
            finish();
            return;
        }
        authClient = new AuthClient(this);
        org.json.JSONObject localState = AuthController.loadLocal(authClient);
        returnToWorkspace = getIntent().getBooleanExtra("show_login", false);
        signedOutFlow = getIntent().getBooleanExtra("signed_out", false)
                || (getSharedPreferences("onboarding", MODE_PRIVATE).getBoolean("signed_out", false)
                && !AuthController.hasToken(localState));
        boolean fromOnboarding = getIntent().getBooleanExtra("from_onboarding", false);
        boolean authReturn = android.content.Intent.ACTION_VIEW.equals(getIntent().getAction());
        boolean pendingAuth = AuthController.hasPendingAuth(localState);
        if (!returnToWorkspace && !signedOutFlow && !fromOnboarding && !authReturn && !pendingAuth) {
            showAccount("");
            return;
        }
        auth = new AuthController(authClient, new AuthController.Listener() {
            @Override public void openBrowser(String url) {
                try {
                    android.net.Uri target = android.net.Uri.parse(url);
                    if (!"https".equals(target.getScheme()) || !("accounts.google.com".equals(target.getHost())
                            || "oauth.telegram.org".equals(target.getHost()))) throw new IllegalArgumentException();
                    startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, target)
                            .addCategory(android.content.Intent.CATEGORY_BROWSABLE));
                } catch (Exception error) { auth.cancel(); error("browser_unavailable"); }
            }
            @Override public void busy(boolean busy) {
                if (start != null) { start.setEnabled(!busy); start.setAlpha(busy ? .65f : 1f); }
                for (int id : new int[]{R.id.google_sign_in, R.id.telegram_sign_in}) {
                    View button = findViewById(id);
                    if (button != null) { button.setEnabled(!busy); button.setAlpha(busy ? .65f : 1f); }
                }
            }
            @Override public void waiting() {
                if (isFinishing() || isDestroyed()) return;
                showWaitingStatus();
            }
            @Override public void signedIn(org.json.JSONObject user) {
                clearStatus();
                auth.prepareHandoff();
                if (!accountVisible) showAccount(user.optString("name", getString(R.string.app_name)));
            }
            @Override public void signedOut() {
                clearStatus();
                if (accountVisible) recreate();
                else showLogin();
            }
            @Override public void error(String code) {
                if (accountVisible && "unauthorized".equals(code)) { recreate(); return; }
                showLogin();
                if ("provider_not_configured".equals(code)) {
                    showErrorStatus(getString(R.string.auth_unavailable_title),
                            getString(selectedGoogle ? R.string.google_unavailable : R.string.telegram_unavailable), false);
                    return;
                }
                int message;
                switch (code) {
                    case "cancelled": message = R.string.entry_error_cancelled; break;
                    case "expired": case "invalid_request": message = R.string.entry_error_expired; break;
                    case "unauthorized": message = R.string.entry_error_unauthorized; break;
                    case "provider_failed": message = R.string.entry_error_provider; break;
                    case "browser_unavailable": message = R.string.entry_error_browser; break;
                    case "storage_error": message = R.string.entry_error_storage; break;
                    default: message = R.string.entry_error_connection;
                }
                showErrorStatus(getString(R.string.entry_sign_in_failed), getString(message), true);
            }
        });
        configureSystemBars();
        showLogin();
        if (!BuildConfig.AUTH_BASE_URL.isEmpty() && (authReturn || pendingAuth)) showWaitingStatus();
    }

    private void showLogin() {
        if (start != null || isFinishing()) return;
        FrameLayout root = new EntryNavigation.SwipeRoot(this, this::backToQuestions);
        background = new ConceptBackgroundView(this);
        root.addView(background, new FrameLayout.LayoutParams(-1, -1));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = column();
        page.setPadding(dp(28), dp(24), dp(28), dp(24));
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        View top = new View(this);
        page.addView(top, new LinearLayout.LayoutParams(1, dp(180)));
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int height = Math.max(dp(16), Math.round(root.getHeight() * 290f / 874f)
                    - scroll.getPaddingTop() - page.getPaddingTop());
            if (top.getLayoutParams().height != height) {
                top.setLayoutParams(new LinearLayout.LayoutParams(1, height));
            }
        });
        LinearLayout brand = new LinearLayout(this);
        brand.setGravity(Gravity.CENTER);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.figma_voice_mark);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        brand.addView(mark, new LinearLayout.LayoutParams(dp(19), dp(20.25f)));
        TextView name = new TextView(this);
        name.setId(R.id.brand_name);
        name.setText(R.string.app_name);
        FigmaEntryTypography.apply(name, 15, 400, .94f);
        name.setPadding(dp(7), 0, 0, 0);
        name.setTextColor(0xFFF3F3F3);
        name.setLetterSpacing(0);
        name.setGravity(Gravity.CENTER);
        name.setIncludeFontPadding(false);
        if (Build.VERSION.SDK_INT >= 28) name.setAccessibilityHeading(true);
        brand.addView(name, new LinearLayout.LayoutParams(-2, -2));
        page.addView(brand, new LinearLayout.LayoutParams(-1, -2));

        space(page, 20);
        TextView title = new TextView(this);
        title.setText(R.string.entry_registration);
        title.setTextColor(0xFFFFFFFF);
        FigmaEntryTypography.apply(title, 38, 600, 1.07f);
        title.setLetterSpacing(0);
        title.setGravity(Gravity.CENTER);
        title.setIncludeFontPadding(false);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        page.addView(title, new LinearLayout.LayoutParams(-1, -2));
        space(page, 24);
        LinearLayout actions = column();
        actions.setId(R.id.provider_actions);
        actions.addView(provider(true), new LinearLayout.LayoutParams(-1, -2));
        space(actions, 7);
        actions.addView(provider(false), new LinearLayout.LayoutParams(-1, -2));
        statusBox = column();
        statusBox.setGravity(Gravity.CENTER_HORIZONTAL);
        statusBox.setPadding(0, dp(18), 0, 0);
        statusBox.setVisibility(View.GONE);
        LinearLayout statusHeader = new LinearLayout(this);
        statusHeader.setGravity(Gravity.CENTER);
        statusProgress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        statusProgress.setIndeterminateTintList(ColorStateList.valueOf(0xFF3AA8FD));
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(dp(16), dp(16));
        progressParams.rightMargin = dp(8);
        statusHeader.addView(statusProgress, progressParams);
        statusTitle = new TextView(this);
        FigmaEntryTypography.apply(statusTitle, 16, 600, 1.15f);
        statusTitle.setGravity(Gravity.CENTER);
        statusTitle.setIncludeFontPadding(false);
        statusHeader.addView(statusTitle, new LinearLayout.LayoutParams(-2, -2));
        statusBox.addView(statusHeader, new LinearLayout.LayoutParams(-1, -2));
        statusMessage = new TextView(this);
        FigmaEntryTypography.apply(statusMessage, 14, 400, 1.25f);
        statusMessage.setTextColor(0xFFB5B5BC);
        statusMessage.setGravity(Gravity.CENTER);
        statusMessage.setIncludeFontPadding(false);
        statusMessage.setPadding(dp(8), 0, dp(8), 0);
        LinearLayout.LayoutParams messageParams = new LinearLayout.LayoutParams(-1, -2);
        messageParams.topMargin = dp(6);
        statusBox.addView(statusMessage, messageParams);
        statusAction = new Button(this);
        statusAction.setAllCaps(false);
        statusAction.setTextColor(0xFFF2F2F2);
        FigmaEntryTypography.apply(statusAction, 16, 600, 0);
        statusAction.setGravity(Gravity.CENTER);
        statusAction.setIncludeFontPadding(false);
        statusAction.setMinHeight(dp(52));
        statusAction.setMinimumHeight(dp(52));
        statusAction.setMinWidth(0);
        statusAction.setStateListAnimator(null);
        statusAction.setElevation(0);
        statusAction.setPadding(dp(20), dp(12), dp(20), dp(12));
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, -2);
        actionParams.topMargin = dp(14);
        statusBox.addView(statusAction, actionParams);
        actions.addView(statusBox, new LinearLayout.LayoutParams(-1, -2));
        page.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        page.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int width = Math.min(dp(343), Math.max(0, r - l - page.getPaddingLeft() - page.getPaddingRight()));
            if (actions.getLayoutParams().width != width) {
                actions.setLayoutParams(new LinearLayout.LayoutParams(width, -2));
            }
        });
        flexibleSpace(page, 1.5f);
        if (!signedOutFlow) {
            LinearLayout dots = new LinearLayout(this);
            dots.setGravity(Gravity.CENTER);
            dots.setBackground(shape(0xFF292A2B, 0, 0));
            EntryNavigation.dots(dots, 2, this::editQuestion);
            page.addView(dots, new LinearLayout.LayoutParams(-2, -2));
            space(page, 8);
        }
        start = new Button(this);
        start.setText(R.string.entry_start);
        start.setAllCaps(false);
        start.setTextColor(0xFFFFFFFF);
        FigmaEntryTypography.apply(start, 21, 600, 0);
        start.setMinHeight(dp(70));
        start.setMinimumHeight(dp(70));
        start.setStateListAnimator(null);
        start.setPadding(dp(20), dp(16), dp(20), dp(16));
        start.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape(0xFF292A2B, 0, 0), null));
        start.setOnClickListener(v -> {
            clearStatus();
            if (providerSelected) auth.begin(selectedGoogle ? "google" : "telegram");
            else showAccount("");
        });
        page.addView(start, new LinearLayout.LayoutParams(-1, -2));
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::backToQuestions);
        }

        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                scroll.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        } else {
            root.setFitsSystemWindows(true);
        }
        setContentView(root);
    }

    private Button provider(boolean google) {
        Button button = new Button(this);
        button.setId(google ? R.id.google_sign_in : R.id.telegram_sign_in);
        button.setText(google ? R.string.entry_google : R.string.entry_telegram);
        button.setTextColor(google ? 0xFF1F1F1F : 0xFFF2F2F2);
        FigmaEntryTypography.apply(button, 20, 600, 0);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setMinHeight(dp(60));
        button.setMinimumHeight(dp(60));
        button.setMinWidth(0);
        button.setPadding(dp(20), dp(12), dp(20), dp(12));
        button.setStateListAnimator(null);
        button.setElevation(0);
        Drawable logo = getDrawable(google ? R.drawable.figma_google : R.drawable.figma_telegram);
        int width = dp(22);
        int height = google ? dp(22) : dp(18.23f);
        logo.setBounds(0, 0, width, height);
        button.setCompoundDrawablesRelative(logo, null, null, null);
        button.setCompoundDrawablePadding(dp(10));
        button.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int groupWidth = width + dp(10) + (int) Math.ceil(button.getPaint().measureText(button.getText().toString()));
            int padding = Math.max(dp(16), (r - l - groupWidth) / 2);
            if (button.getPaddingLeft() != padding) button.setPadding(padding, dp(12), padding, dp(12));
        });
        StateListDrawable surfaces = new StateListDrawable();
        surfaces.addState(new int[]{android.R.attr.state_focused}, shape(
                google ? 0xFFFFFFFF : 0xFF3AA8FD, 0xFF8FC9F8, 2));
        surfaces.addState(new int[]{}, shape(google ? 0xFFFFFFFF : 0xFF3AA8FD, 0, 0));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(google ? 0x22808080 : 0x33FFFFFF),
                surfaces, shape(0xFFFFFFFF, 0, 0)));
        button.setOnClickListener(v -> {
            clearStatus();
            selectedGoogle = google;
            providerSelected = true;
            auth.begin(google ? "google" : "telegram");
        });
        return button;
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override protected void onResume() {
        super.onResume();
        if (auth != null && (android.content.Intent.ACTION_VIEW.equals(getIntent().getAction())
                || AuthController.hasPendingAuth(AuthController.loadLocal(authClient)))) auth.resume();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("selected_google", selectedGoogle);
        out.putBoolean("provider_selected", providerSelected);
        super.onSaveInstanceState(out);
    }
    @Override protected void onPause() {
        if (auth != null) auth.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (auth != null) auth.destroy();
        super.onDestroy();
    }

    private void showWaitingStatus() {
        if (statusBox == null) return;
        statusProgress.setVisibility(View.VISIBLE);
        statusTitle.setTextColor(0xFFFFFFFF);
        statusTitle.setText(R.string.entry_auth_confirmation);
        statusMessage.setText(R.string.entry_auth_browser_message);
        statusAction.setText(R.string.entry_cancel);
        statusAction.setTextColor(0xFFF2F2F2);
        statusAction.setBackground(new RippleDrawable(ColorStateList.valueOf(0x28FFFFFF),
                shape(0xFF292A2B, 0xFF424347, 1), shape(0xFFFFFFFF, 0, 0)));
        statusAction.setVisibility(View.VISIBLE);
        statusAction.setOnClickListener(v -> auth.cancel());
        statusBox.setVisibility(View.VISIBLE);
    }

    private void showErrorStatus(String title, String message, boolean retryable) {
        if (statusBox == null) return;
        statusProgress.setVisibility(View.GONE);
        statusTitle.setTextColor(0xFFFF6B6B);
        statusTitle.setText(title);
        statusMessage.setText(message);
        if (retryable) {
            statusAction.setText(R.string.entry_retry);
            statusAction.setTextColor(0xFFFFFFFF);
            statusAction.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                    shape(0xFF3AA8FD, 0, 0), shape(0xFFFFFFFF, 0, 0)));
            statusAction.setVisibility(View.VISIBLE);
            statusAction.setOnClickListener(v -> {
                clearStatus();
                auth.retry(selectedGoogle ? "google" : "telegram");
            });
        } else {
            statusAction.setVisibility(View.GONE);
        }
        statusBox.setVisibility(View.VISIBLE);
    }

    private void clearStatus() {
        if (statusBox != null) statusBox.setVisibility(View.GONE);
    }

    private void showAccount(String displayName) {
        accountVisible = true;
        getSharedPreferences("onboarding", MODE_PRIVATE).edit().putBoolean("signed_out", false).apply();
        startActivity(new android.content.Intent(this, RecordingsActivity.class));
        finish();
    }

    private void backToQuestions() {
        if (signedOutFlow) { finish(); return; }
        if (returnToWorkspace) { showAccount(""); return; }
        editQuestion(1);
    }

    private void editQuestion(int page) {
        if (page == 2 || isFinishing() || accountVisible || start == null || !start.isEnabled()) return;
        startActivity(new android.content.Intent(this, OnboardingActivity.class)
                .putExtra("edit_answers", true).putExtra("question_page", page));
        finish();
    }

    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (start != null && !accountVisible) backToQuestions();
        else super.onBackPressed();
    }

    @SuppressWarnings("deprecation")
    private void configureSystemBars() {
        getWindow().getDecorView();
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) controller.setSystemBarsAppearance(0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private GradientDrawable shape(int color, int stroke, int width) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(100));
        if (stroke != 0) drawable.setStroke(dp(width), stroke);
        return drawable;
    }
    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }
    private void flexibleSpace(LinearLayout parent, float weight) {
        View space = new View(this);
        space.setMinimumHeight(dp(28));
        parent.addView(space, new LinearLayout.LayoutParams(1, 0, weight));
    }
    private void space(LinearLayout parent, int height) {
        parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(height)));
    }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
