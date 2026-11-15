package com.voicespace.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ColorDrawable;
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
    private GlowBackgroundView background;
    private AuthController auth;
    private AlertDialog waitingDialog;
    private boolean accountVisible;
    private boolean selectedGoogle;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // Server-independent default. This does not restore or impersonate an account.
        if (!getIntent().getBooleanExtra("show_login", false)) {
            startActivity(new android.content.Intent(this, RecordingsActivity.class)
                    .putExtra("local_mode", true));
            finish();
            return;
        }
        if (!getSharedPreferences("onboarding", MODE_PRIVATE).getBoolean("complete", false)) {
            startActivity(new android.content.Intent(this, OnboardingActivity.class));
            finish();
            return;
        }
        auth = new AuthController(new AuthClient(this), new AuthController.Listener() {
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
                for (int id : new int[]{R.id.google_sign_in, R.id.telegram_sign_in}) {
                    View button = findViewById(id);
                    if (button != null) { button.setEnabled(!busy); button.setAlpha(busy ? .65f : 1f); }
                }
            }
            @Override public void waiting() {
                if (isFinishing() || isDestroyed() || waitingDialog != null) return;
                waitingDialog = new AlertDialog.Builder(MainActivity.this).setTitle("Подтверждение входа")
                        .setMessage("Завершите вход в браузере и вернитесь в VoiceSpace.")
                        .setNegativeButton("Отменить", (dialog, which) -> auth.cancel())
                        .setCancelable(false).create();
                waitingDialog.show();
            }
            @Override public void signedIn(org.json.JSONObject user) {
                dismissWaiting();
                if (!accountVisible) showAccount(user.optString("name", "VoiceSpace"));
            }
            @Override public void signedOut() {
                dismissWaiting();
                if (accountVisible) recreate();
            }
            @Override public void error(String code) {
                dismissWaiting();
                if (accountVisible && "unauthorized".equals(code)) { recreate(); return; }
                if ("provider_not_configured".equals(code)) {
                    new AlertDialog.Builder(MainActivity.this).setTitle(R.string.auth_unavailable_title)
                            .setMessage(selectedGoogle ? R.string.google_unavailable : R.string.telegram_unavailable)
                            .setPositiveButton(R.string.ok, null).show();
                    return;
                }
                String message;
                switch (code) {
                    case "cancelled": message = "Вход отменён. Можно попробовать снова."; break;
                    case "expired": case "invalid_request": message = "Время входа истекло. Начните заново."; break;
                    case "unauthorized": message = "Сессия истекла. Войдите снова."; break;
                    case "provider_failed": message = "Провайдер не подтвердил вход. Попробуйте ещё раз."; break;
                    case "browser_unavailable": message = "Не удалось открыть браузер."; break;
                    case "storage_error": message = "Не удалось безопасно сохранить вход на устройстве."; break;
                    default: message = "Не удалось связаться с сервером. Проверьте подключение и повторите попытку.";
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("Вход не выполнен").setMessage(message)
                        .setPositiveButton("Повторить", (dialog, which) -> {
                            if (accountVisible) auth.logout();
                            else auth.begin(selectedGoogle ? "google" : "telegram");
                        })
                        .setNegativeButton("Закрыть", null).show();
            }
        });
        configureSystemBars();
        FrameLayout root = new FrameLayout(this);
        background = new GlowBackgroundView(this);
        root.addView(background, new FrameLayout.LayoutParams(-1, -1));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = column();
        page.setPadding(dp(28), dp(24), dp(28), dp(24));
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        flexibleSpace(page, 1.15f);
        LinearLayout brand = column();
        brand.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.voice_mark);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        brand.addView(mark, new LinearLayout.LayoutParams(dp(72), dp(72)));
        space(brand, 20);
        TextView name = new TextView(this);
        name.setId(R.id.brand_name);
        name.setText(R.string.app_name);
        name.setTextSize(28);
        name.setTextColor(0xFFF3F3F3);
        name.setTypeface(getResources().getFont(R.font.matter_medium));
        name.setLetterSpacing(-.025f);
        name.setGravity(Gravity.CENTER);
        name.setIncludeFontPadding(false);
        if (Build.VERSION.SDK_INT >= 28) name.setAccessibilityHeading(true);
        brand.addView(name, new LinearLayout.LayoutParams(-1, -2));
        page.addView(brand, new LinearLayout.LayoutParams(-1, -2));

        flexibleSpace(page, .85f);
        LinearLayout actions = column();
        actions.setId(R.id.provider_actions);
        actions.addView(provider(true), new LinearLayout.LayoutParams(-1, -2));
        space(actions, 12);
        actions.addView(provider(false), new LinearLayout.LayoutParams(-1, -2));
        space(actions, 12);
        Button local = new Button(this);
        local.setText("Продолжить без аккаунта");
        local.setAllCaps(false);
        local.setMinHeight(dp(48));
        local.setOnClickListener(v -> {
            startActivity(new android.content.Intent(this, RecordingsActivity.class).putExtra("local_mode", true));
            finish();
        });
        actions.addView(local, new LinearLayout.LayoutParams(-1, -2));
        page.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        page.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int width = Math.min(dp(360), Math.max(0, r - l - page.getPaddingLeft() - page.getPaddingRight()));
            if (actions.getLayoutParams().width != width) {
                actions.setLayoutParams(new LinearLayout.LayoutParams(width, -2));
            }
        });
        flexibleSpace(page, .45f);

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
        button.setText(google ? R.string.google_sign_in : R.string.telegram_sign_in);
        button.setTextColor(google ? 0xFF1F1F1F : 0xFFF2F2F2);
        button.setTextSize(15);
        button.setTypeface(getResources().getFont(R.font.matter_medium));
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setMinHeight(dp(56));
        button.setMinimumHeight(dp(56));
        button.setMinWidth(0);
        button.setPadding(dp(20), dp(17), dp(20), dp(17));
        button.setStateListAnimator(null);
        button.setElevation(0);
        Drawable logo = getDrawable(google ? R.drawable.google_logo : R.drawable.telegram_logo);
        int height = dp(20);
        int width = Math.round(height * logo.getIntrinsicWidth() / (float) logo.getIntrinsicHeight());
        logo.setBounds(0, 0, width, height);
        // Balance the start icon so the label stays on the button's true center axis.
        Drawable balance = new ColorDrawable(android.graphics.Color.TRANSPARENT);
        balance.setBounds(0, 0, width, height);
        button.setCompoundDrawablesRelative(logo, null, balance, null);
        button.setCompoundDrawablePadding(dp(12));
        StateListDrawable surfaces = new StateListDrawable();
        surfaces.addState(new int[]{android.R.attr.state_focused}, shape(
                google ? 0xFFF2F2F2 : 0xFF303236, 0xFF8FC9F8, 2));
        surfaces.addState(new int[]{}, shape(google ? 0xFFF2F2F2 : 0xFF292A2D,
                google ? 0 : 0xFF505258, 1));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(google ? 0x22808080 : 0x33FFFFFF),
                surfaces, shape(0xFFFFFFFF, 0, 0)));
        button.setOnClickListener(v -> {
            selectedGoogle = google;
            auth.begin(google ? "google" : "telegram");
        });
        return button;
    }

    @Override protected void onResume() {
        super.onResume();
        if (background != null) background.setHostResumed(true);
        if (auth != null) auth.resume();
    }
    @Override protected void onPause() {
        if (background != null) background.setHostResumed(false);
        if (auth != null) auth.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        dismissWaiting();
        if (auth != null) auth.destroy();
        super.onDestroy();
    }

    private void dismissWaiting() {
        if (waitingDialog != null) { waitingDialog.dismiss(); waitingDialog = null; }
    }

    private void showAccount(String displayName) {
        accountVisible = true;
        startActivity(new android.content.Intent(this, RecordingsActivity.class));
        finish();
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
        drawable.setCornerRadius(dp(14));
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
