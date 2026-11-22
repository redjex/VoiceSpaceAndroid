package com.voicespace.app;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;

/** Explicit workspace appearance: palette, accent, text size and motion. Dark unless the user picks otherwise. */
final class AppTheme {
    interface Listener { void onAppThemeChanged(); }
    static final int ON = 0xFFFFFFFF;
    static final int[] ACCENTS = {0xFF3AA8FD, 0xFF7C6CFF, 0xFF22A862, 0xFFF08A00, 0xFFFF5C8A, 0xFF0FA3B5};
    static final float[] TEXT = {.88f, 1f, 1.15f, 1.3f};
    private static final int[][] DARK = {{0xFF1D1D1D, 0xFF2C2C2E}, {0xFF000000, 0xFF1C1C1E}, {0xFF10141F, 0xFF1D2433}};
    private static final int[][] LIGHT = {{0xFFF2F2F7, 0xFFFFFFFF}, {0xFFF6F1EA, 0xFFFFFDF9}, {0xFFE9F0F7, 0xFFFFFFFF}};
    static boolean light, animations = true;
    static int accent, tone, text = 1;
    static int ACCENT, BG, SURFACE, INK, MUTED, LINE, PRESSED, OFF, DOCK, STROKE, SELECTED, RIPPLE;
    static { apply(); }
    private AppTheme() { }

    private static SharedPreferences store(Context context) {
        return context.getSharedPreferences("interface", Context.MODE_PRIVATE);
    }

    static void load(Context context) {
        SharedPreferences saved = store(context);
        light = saved.getBoolean("light", false);
        animations = saved.getBoolean("animations", true);
        accent = clamp(saved.getInt("accent", 0), ACCENTS.length);
        tone = clamp(saved.getInt("tone", 0), DARK.length);
        text = clamp(saved.getInt("text", 1), TEXT.length);
        apply();
    }

    static void set(Context context, boolean value) {
        if (light == value) return;
        light = value; store(context).edit().putBoolean("light", value).apply(); changed(context);
    }
    static void setAccent(Context context, int value) {
        if (accent == value) return;
        accent = clamp(value, ACCENTS.length); store(context).edit().putInt("accent", accent).apply(); changed(context);
    }
    static void setTone(Context context, int value) {
        if (tone == value) return;
        tone = clamp(value, DARK.length); store(context).edit().putInt("tone", tone).apply(); changed(context);
    }
    static void setText(Context context, int value) {
        if (text == value) return;
        text = clamp(value, TEXT.length); store(context).edit().putInt("text", text).apply(); changed(context);
    }
    static void setAnimations(Context context, boolean value) {
        if (animations == value) return;
        animations = value; store(context).edit().putBoolean("animations", value).apply(); changed(context);
    }

    static boolean motion() { return animations && android.animation.ValueAnimator.areAnimatorsEnabled(); }
    static int style() { return light ? R.style.Theme_VoiceSpace_Workspace_Light : R.style.Theme_VoiceSpace_Workspace; }
    static int background(boolean lightTheme, int index) { return (lightTheme ? LIGHT : DARK)[index][0]; }
    static int tones() { return DARK.length; }

    static Context wrap(Context base) {
        load(base);
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.fontScale = Resources.getSystem().getConfiguration().fontScale * TEXT[text];
        return base.createConfigurationContext(configuration);
    }

    @SuppressWarnings("deprecation")
    static void font(Context context) {
        Configuration configuration = new Configuration(context.getResources().getConfiguration());
        configuration.fontScale = Resources.getSystem().getConfiguration().fontScale * TEXT[text];
        context.getResources().updateConfiguration(configuration, context.getResources().getDisplayMetrics());
    }

    private static void changed(Context context) {
        apply();
        Context owner = context;
        while (owner instanceof ContextWrapper && !(owner instanceof Activity))
            owner = ((ContextWrapper) owner).getBaseContext();
        font(context);
        if (owner != context) font(owner);
        if (owner instanceof Listener) ((Listener) owner).onAppThemeChanged();
    }

    private static int clamp(int value, int size) { return value < 0 || value >= size ? 0 : value; }

    static int mix(int from, int to, float amount) {
        int result = 0xFF000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int a = from >> shift & 255, b = to >> shift & 255;
            result |= Math.round(a + (b - a) * amount) << shift;
        }
        return result;
    }

    private static void apply() {
        ACCENT = ACCENTS[accent];
        int[] base = (light ? LIGHT : DARK)[tone];
        BG = base[0]; SURFACE = base[1];
        INK = light ? 0xFF1C1C1E : 0xFFFFFFFF;
        MUTED = light ? 0xFF6E6E73 : 0xFF99989E;
        RIPPLE = light ? 0x1F000000 : 0x28FFFFFF;
        if (tone == 0) {
            LINE = light ? 0xFFE3E3E8 : 0xFF414146;
            PRESSED = light ? 0xFFE5E5EA : 0xFF414146;
            OFF = light ? 0xFFE5E5EA : 0xFF3A3A3C;
            DOCK = light ? 0xFFFFFFFF : 0xFF252527;
            STROKE = light ? 0xFFDCDCE1 : 0xFF414143;
            SELECTED = light ? 0xFFE9E9EE : 0xFF2C2C2E;
        } else {
            LINE = mix(SURFACE, INK, light ? .11f : .12f);
            PRESSED = mix(SURFACE, INK, .11f);
            OFF = mix(SURFACE, INK, light ? .10f : .08f);
            DOCK = light ? SURFACE : mix(BG, SURFACE, .5f);
            STROKE = mix(DOCK, INK, light ? .14f : .12f);
            SELECTED = light ? mix(SURFACE, INK, .09f) : SURFACE;
        }
    }
}
