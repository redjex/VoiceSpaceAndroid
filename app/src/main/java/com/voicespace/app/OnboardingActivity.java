package com.voicespace.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Two locally persisted questions followed by the real provider sign-in screen. */
public final class OnboardingActivity extends Activity {
    private int page;
    private SharedPreferences preferences;
    private ConceptBackgroundView background;
    private LinearLayout questions, dots;
    private ScrollView scroll;
    private EditText other;
    // Keep persisted answers compatible regardless of the display language.
    private static final String[][] ANSWERS = {
            {"Студент", "Школьник", "Преподаватель", "Свой вариант"},
            {"Да", "Не знаю", "Нет", "Другой ответ"}
    };
    private static final int[][] ANSWER_LABELS = {
            {R.string.entry_student, R.string.entry_school_student, R.string.entry_teacher, R.string.entry_custom_option},
            {R.string.entry_yes, R.string.entry_unsure, R.string.entry_no, R.string.entry_other_answer}
    };

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLanguage.wrap(base));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences("onboarding", MODE_PRIVATE);
        if (preferences.getBoolean("complete", false) && !getIntent().getBooleanExtra("edit_answers", false)) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        page = Math.max(0, Math.min(1, state != null ? state.getInt("page")
                : getIntent().getBooleanExtra("edit_answers", false) ? getIntent().getIntExtra("question_page", 1)
                : preferences.getInt("page", 0)));
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        }
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        getWindow().getDecorView().setSystemUiVisibility(0);
        FrameLayout root = new EntryNavigation.SwipeRoot(this, () -> { if (page > 0) back(); });
        background = new ConceptBackgroundView(this);
        root.addView(background, new FrameLayout.LayoutParams(-1, -1));
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout content = column();
        content.setPadding(dp(28), dp(24), dp(28), dp(20));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        View top = new View(this);
        content.addView(top, new LinearLayout.LayoutParams(1, dp(80)));
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int height = Math.max(dp(16), Math.round(root.getHeight() * 148f / 874f)
                    - scroll.getPaddingTop() - content.getPaddingTop());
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
        TextView name = text(getString(R.string.app_name), 15);
        FigmaEntryTypography.apply(name, 15, 400, .94f);
        name.setPadding(dp(7), 0, 0, 0);
        brand.addView(name);
        content.addView(brand, new LinearLayout.LayoutParams(-1, -2));
        TextView title = text(getString(R.string.entry_onboarding_title), 42);
        title.setId(R.id.onboarding_title);
        FigmaEntryTypography.apply(title, 42, 600, 1.07f);
        title.setLetterSpacing(0);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        title.setPadding(dp(10), dp(20), dp(10), dp(21));
        content.addView(title, new LinearLayout.LayoutParams(-1, -2));
        questions = column();
        questions.setPadding(dp(10), 0, dp(10), 0);
        content.addView(questions, new LinearLayout.LayoutParams(-1, -2));
        View gap = new View(this);
        content.addView(gap, new LinearLayout.LayoutParams(1, dp(36), 2f));
        dots = new LinearLayout(this);
        dots.setGravity(Gravity.CENTER);
        dots.setBackground(shape(0xFF292A2B, 30));
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(-2, -2);
        dotParams.gravity = Gravity.CENTER_HORIZONTAL;
        dotParams.bottomMargin = dp(8);
        content.addView(dots, dotParams);
        Button next = new Button(this);
        next.setId(R.id.onboarding_next);
        next.setText(R.string.entry_next);
        next.setAllCaps(false);
        next.setTextColor(0xFFFFFFFF);
        FigmaEntryTypography.apply(next, 21, 600, 0);
        next.setMinHeight(dp(70));
        next.setMinimumHeight(dp(70));
        next.setStateListAnimator(null);
        next.setPadding(dp(20), dp(16), dp(20), dp(16));
        next.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), shape(0xFF292A2B, 40), null));
        next.setOnClickListener(v -> navigate(page + 1));
        content.addView(next, new LinearLayout.LayoutParams(-1, -2));
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                scroll.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
            android.view.WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) controller.setSystemBarsAppearance(0,
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } else root.setFitsSystemWindows(true);
        setContentView(root);
        show();
    }

    private String key() { return page == 0 ? "role" : "device_power"; }

    private void show() {
        preferences.edit().putInt("page", page).putBoolean("complete", false).apply();
        questions.removeAllViews();
        TextView question = text(getString(page == 0 ? R.string.entry_role_question : R.string.entry_device_question), 20);
        question.setId(R.id.onboarding_description);
        question.setPadding(0, 0, 0, dp(8));
        questions.addView(question);
        RadioGroup choices = new RadioGroup(this);
        String key = key();
        int selected = preferences.getInt(key + "_choice", -1);
        for (int i = 0; i < ANSWERS[page].length; i++) {
            RadioButton choice = new RadioButton(this);
            choice.setId(View.generateViewId());
            choice.setTag(i);
            choice.setText(ANSWER_LABELS[page][i]);
            choice.setTextColor(0xFFFFFFFF);
            FigmaEntryTypography.apply(choice, 20, 400, 1.07f);
            choice.setGravity(Gravity.CENTER_VERTICAL);
            choice.setMinHeight(dp(39));
            choice.setPadding(0, dp(5), 0, dp(5));
            android.graphics.drawable.StateListDrawable indicator = new android.graphics.drawable.StateListDrawable();
            GradientDrawable checked = shape(0xFF36A4F5, 5);
            checked.setSize(dp(29), dp(29));
            checked.setStroke(dp(3), 0xFFB9E2FF);
            GradientDrawable empty = shape(0xFF1D1D1D, 5);
            empty.setSize(dp(29), dp(29));
            empty.setStroke(dp(3), 0xFF343434);
            indicator.addState(new int[]{android.R.attr.state_checked}, checked);
            indicator.addState(new int[]{}, empty);
            choice.setButtonDrawable(new android.graphics.drawable.InsetDrawable(indicator, 0, 0, dp(16), 0));
            choice.setButtonTintList(null);
            choices.addView(choice, new RadioGroup.LayoutParams(-1, -2));
            choice.setChecked(i == selected);
        }
        questions.addView(choices, new LinearLayout.LayoutParams(-1, -2));
        other = new EditText(this);
        other.setTextColor(0xFFFFFFFF);
        other.setHintTextColor(0xFFBDBDBD);
        FigmaEntryTypography.apply(other, 18, 400, 0);
        other.setMinHeight(dp(48));
        other.setHint(page == 0 ? R.string.entry_custom_option_hint : R.string.entry_other_answer_hint);
        other.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        other.setPadding(dp(16), dp(12), dp(16), dp(12));
        other.setBackground(shape(0xFF303030, 16));
        other.setText(preferences.getString(key + "_other", ""));
        other.setVisibility(selected == 3 ? View.VISIBLE : View.GONE);
        other.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                preferences.edit().putString(key + "_other", s.toString()).apply();
            }
            public void afterTextChanged(Editable value) {}
        });
        questions.addView(other, new LinearLayout.LayoutParams(-1, -2));
        choices.setOnCheckedChangeListener((group, id) -> {
            RadioButton choice = group.findViewById(id);
            if (choice == null) return;
            int index = (Integer) choice.getTag();
            preferences.edit().putInt(key + "_choice", index).putString(key, ANSWERS[page][index]).apply();
            other.setVisibility(index == 3 ? View.VISIBLE : View.GONE);
        });
        EntryNavigation.dots(dots, page, this::navigate);
    }

    private boolean validAnswer() {
        int selection = preferences.getInt(key() + "_choice", -1);
        if (selection < 0) {
            Toast.makeText(this, R.string.entry_choose_answer, Toast.LENGTH_SHORT).show();
            return false;
        }
        if (selection == 3 && other.getText().toString().trim().isEmpty()) {
            other.setError(getString(R.string.entry_enter_answer));
            other.requestFocus();
            return false;
        }
        return true;
    }

    private void navigate(int target) {
        if (isFinishing() || page == target) return;
        if (target > page && !validAnswer()) return;
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(other.getWindowToken(), 0);
        if (target < 2 || page == 0) {
            page = Math.min(target, 1);
            show();
            scroll.smoothScrollTo(0, 0);
            if (target == 2 && !validAnswer()) return;
        }
        if (target == 2) {
            preferences.edit().putBoolean("complete", true).apply();
            startActivity(new Intent(this, MainActivity.class).putExtra("from_onboarding", true));
            finish();
        }
    }

    private void back() { if (page > 0) navigate(page - 1); else finish(); }
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { back(); }
    @Override protected void onSaveInstanceState(Bundle out) { out.putInt("page", page); super.onSaveInstanceState(out); }
    private LinearLayout column() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private TextView text(String value, int size) {
        TextView v = new TextView(this); v.setText(value); v.setTextSize(size); v.setTextColor(0xFFFFFFFF);
        FigmaEntryTypography.apply(v, size, 400, 1.07f); return v;
    }
    private GradientDrawable shape(int color, int radius) {
        GradientDrawable v = new GradientDrawable(); v.setColor(color); v.setCornerRadius(dp(radius)); return v;
    }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
