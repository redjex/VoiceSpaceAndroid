package com.voicespace.app;

import android.app.Activity;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Three short, skippable pages. Benefits planned but not shipped are explicitly labelled. */
public final class OnboardingActivity extends Activity {
    private static final int[] ART = {R.drawable.onboarding_lock_dark, R.drawable.onboarding_gift_dark, R.drawable.onboarding_computer_dark};
    private static final String[] TITLES = {"Приватность", "Бесплатно", "На всех устройствах"};
    private static final String[] COPY = {
            "Обработка голоса на устройстве — в разработке. Подключение к серверу нужно для входа в аккаунт.",
            "Создайте аккаунт без оплаты. Банковская карта не нужна.",
            "Сейчас VoiceSpace работает на Android. Версии для iOS, компьютера и браузера — в планах."
    };
    private int page;
    private GlowBackgroundView glow;
    private LinearLayout content, dots;
    private ImageView art;
    private TextView title, description;
    private Button back, next;
    private float downX, downY;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        page = state == null ? 0 : state.getInt("page", 0);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    () -> { if (page > 0) show(page - 1, true); else finish(); });
        }
        getWindow().setStatusBarColor(0xFF1D1D1D);
        getWindow().setNavigationBarColor(0xFF1D1D1D);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF1D1D1D);
        glow = new GlowBackgroundView(this);
        glow.setAlpha(.16f);
        root.addView(glow, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout shell = column();
        shell.setPadding(dp(28), dp(12), dp(28), dp(20));
        root.addView(shell, new FrameLayout.LayoutParams(-1, -1));
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                shell.setPadding(dp(28) + safe.left, dp(12) + safe.top, dp(28) + safe.right, dp(20) + safe.bottom);
                return insets;
            });
        } else root.setFitsSystemWindows(true);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        boolean largeText = getResources().getConfiguration().fontScale > 1.3f;
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.voice_mark);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(dp(40), dp(40));
        markParams.setMarginEnd(dp(10));
        if (!largeText) header.addView(mark, markParams);
        if (largeText) {
            ImageView brand = new ImageView(this);
            brand.setImageResource(R.drawable.voice_mark);
            brand.setContentDescription("VoiceSpace");
            brand.setScaleType(ImageView.ScaleType.FIT_START);
            header.addView(brand, new LinearLayout.LayoutParams(0, dp(32), 1));
        } else {
            TextView brand = text("VoiceSpace", 18, 0xFFF3F3F3);
            brand.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        }
        Button skip = button("Пропустить");
        skip.setId(R.id.onboarding_skip);
        skip.setOnClickListener(v -> finishIntro());
        header.addView(skip, new LinearLayout.LayoutParams(-2, -2));
        shell.addView(header, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        content = column();
        content.setGravity(Gravity.BOTTOM);
        content.setPadding(0, dp(20), 0, dp(12));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        FrameLayout stage = new FrameLayout(this);
        stage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        art = new ImageView(this);
        art.setId(R.id.onboarding_art);
        art.setScaleType(ImageView.ScaleType.FIT_CENTER);
        art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ColorMatrix monochrome = new ColorMatrix();
        monochrome.setSaturation(0);
        art.setColorFilter(new ColorMatrixColorFilter(monochrome));
        FrameLayout.LayoutParams artParams = new FrameLayout.LayoutParams(dp(largeText ? 144 : 264), dp(largeText ? 144 : 264), Gravity.CENTER);
        stage.addView(art, artParams);
        LinearLayout.LayoutParams stageParams = new LinearLayout.LayoutParams(-1, dp(largeText ? 160 : 280), 1);
        stageParams.bottomMargin = dp(24);
        content.addView(stage, stageParams);
        title = text("", 28, 0xFFF3F3F3);
        title.setGravity(Gravity.START);
        title.setId(R.id.onboarding_title);
        title.setLetterSpacing(-.035f);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        add(title, 16);
        description = text("", 15, 0xFFB9BDC5);
        description.setGravity(Gravity.START);
        description.setTypeface(getResources().getFont(R.font.matter_regular));
        description.setId(R.id.onboarding_description);
        description.setLineSpacing(dp(5), 1f);
        description.setMinHeight(dp(64));
        add(description, 0);

        // Swipe is supplementary: every action is also a labelled native button.
        View.OnTouchListener swipe = (view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downX = event.getX(); downY = event.getY(); return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float dx = event.getX() - downX;
                if (Math.abs(dx) > dp(56) && Math.abs(dx) > Math.abs(event.getY() - downY)) {
                    show(Math.max(0, Math.min(2, page + (dx < 0 ? 1 : -1))), true);
                } else view.performClick();
                return true;
            }
            return true;
        };
        stage.setOnTouchListener(swipe);
        stage.setOnClickListener(v -> {});
        dots = new LinearLayout(this);
        dots.setGravity(Gravity.CENTER);
        dots.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout navigation = new LinearLayout(this);
        navigation.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams navigationParams = new LinearLayout.LayoutParams(-1, -2);
        navigationParams.topMargin = dp(8);
        shell.addView(navigation, navigationParams);
        back = button("Назад");
        back.setId(R.id.onboarding_back);
        back.setOnClickListener(v -> show(page - 1, true));
        navigation.addView(back, new LinearLayout.LayoutParams(0, -2, 1));
        navigation.addView(dots, new LinearLayout.LayoutParams(0, dp(40), 1));
        next = button("Далее");
        next.setTextColor(0xFFF2F2F2);
        next.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        next.setPadding(0, dp(14), 0, dp(14));
        back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        back.setPadding(0, dp(14), 0, dp(14));
        next.setId(R.id.onboarding_next);
        next.setOnClickListener(v -> { if (page < 2) show(page + 1, true); else finishIntro(); });
        navigation.addView(next, new LinearLayout.LayoutParams(0, -2, 1));
        setContentView(root);
        show(page, false);
    }

    private void show(int index, boolean animate) {
        page = index;
        content.animate().cancel();
        content.setAlpha(1); content.setTranslationX(0);
        art.setImageResource(ART[page]);
        title.setText(TITLES[page]); description.setText(COPY[page]);
        next.setText(page == 2 ? "Начать" : "Далее");
        back.setVisibility(page == 0 ? View.INVISIBLE : View.VISIBLE);
        dots.removeAllViews();
        dots.setContentDescription("Страница " + (page + 1) + " из 3");
        next.setContentDescription((page == 2 ? "Начать" : "Далее") + ". Страница " + (page + 1) + " из 3");
        for (int i = 0; i < 3; i++) {
            View dot = new View(this);
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(i == page ? 0xFFE0E4E8 : 0xFF45484C); shape.setCornerRadius(dp(1)); dot.setBackground(shape);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(14), dp(2));
            params.setMargins(dp(3), 0, dp(3), 0); dots.addView(dot, params);
        }
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            content.setAlpha(.2f); content.setTranslationX(dp(14));
            content.animate().alpha(1).translationX(0).setDuration(240).start();
        }
    }
    private void finishIntro() {
        getSharedPreferences("onboarding", MODE_PRIVATE).edit().putBoolean("complete", true).apply();
        startActivity(new Intent(this, MainActivity.class)); finish();
    }
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { if (page > 0) show(page - 1, true); else super.onBackPressed(); }
    @Override protected void onSaveInstanceState(Bundle out) { out.putInt("page", page); super.onSaveInstanceState(out); }
    @Override protected void onResume() { super.onResume(); if (glow != null) glow.setHostResumed(true); }
    @Override protected void onPause() { if (glow != null) glow.setHostResumed(false); super.onPause(); }
    private LinearLayout column() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private TextView text(String value, int size, int color) {
        TextView v = new TextView(this); v.setText(value); v.setTextSize(size); v.setTextColor(color);
        v.setTypeface(getResources().getFont(R.font.matter_medium)); v.setGravity(Gravity.CENTER); v.setIncludeFontPadding(false); return v;
    }
    private void add(View view, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.bottomMargin = dp(bottom); content.addView(view, p);
    }
    private Button button(String label) {
        Button v = new Button(this); v.setText(label); v.setTextSize(14); v.setAllCaps(false);
        v.setTypeface(getResources().getFont(R.font.matter_medium)); v.setTextColor(0xFFCBCED4);
        v.setMinHeight(dp(52)); v.setMinimumHeight(dp(52)); v.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable shape = new GradientDrawable(); shape.setColor(0x001D1D1D); shape.setCornerRadius(dp(4));
        v.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x3380BFF0), shape, null));
        v.setStateListAnimator(null); return v;
    }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
