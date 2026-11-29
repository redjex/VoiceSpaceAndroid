package com.voicespace.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** In-app pages behind the Settings and Home menu rows, built from the workspace components. */
final class SettingsPages {
    static final int COSTS = 1, SUPPORT = 2, APPEARANCE = 3, PRIVACY = 4, FAQ = 5, BACKGROUND = 6;
    private final int ACCENT = AppTheme.ACCENT, SURFACE = AppTheme.SURFACE, OFF = AppTheme.OFF, INK = AppTheme.INK, MUTED = AppTheme.MUTED;
    private final RecordingsView view;
    private final Context context;
    private LinearLayout page;

    SettingsPages(RecordingsView view) { this.view = view; context = view.getContext(); }

    View header(int which) {
        LinearLayout header = new LinearLayout(context); header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(17), dp(10), dp(17), dp(12));
        ImageView back = image(R.drawable.settings_ic_back); back.setImageTintList(ColorStateList.valueOf(INK));
        back.setPadding(dp(10), dp(11), dp(12), dp(11));
        back.setBackground(new RippleDrawable(ColorStateList.valueOf(AppTheme.RIPPLE), surface(SURFACE, 23), surface(INK, 23)));
        back.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        back.setContentDescription(context.getString(R.string.set_back));
        back.setFocusable(true); back.setOnClickListener(v -> view.closePage());
        header.addView(back, new LinearLayout.LayoutParams(dp(46), dp(46)));
        TextView title = view.pageText(context.getString(which == COSTS ? R.string.ws_api_costs
                : which == SUPPORT ? R.string.ws_support : which == APPEARANCE ? R.string.ws_appearance
                : which == PRIVACY ? R.string.ws_privacy : which == BACKGROUND ? R.string.ws_background
                : R.string.ws_faq_title), 22, INK, true);
        title.setPadding(dp(14), 0, 0, 0); heading(title);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        return header;
    }

    void fill(LinearLayout target, int which) {
        page = target;
        if (which == COSTS) costs(); else if (which == SUPPORT) support();
        else if (which == APPEARANCE) appearance(); else if (which == PRIVACY) privacy();
        else if (which == BACKGROUND) background(); else faq();
    }

    private void background() {
        note(R.string.set_bg_note_title, R.string.set_bg_note_body);
        section(R.string.set_bg_section);
        card(toggle(icon(R.drawable.ic_lucide_mic, 13, true), R.string.set_bg_record, R.string.set_bg_record_sub,
                        RecordingService.enabled(context), () -> view.toggleBackground(false)),
                toggle(icon(R.drawable.settings_ic_device, 13, true), R.string.set_bg_overlay, R.string.set_bg_overlay_sub,
                        RecordingService.overlay(context), () -> view.toggleBackground(true)));
    }

    private LinearLayout toggle(View badge, int title, int subtitle, boolean on, Runnable action) {
        LinearLayout row = item(badge, s(title), s(subtitle), true, null);
        FrameLayout toggle = new FrameLayout(context); toggle.setBackground(surface(on ? ACCENT : OFF, 15));
        View thumb = new View(context); thumb.setBackground(surface(AppTheme.ON, 12));
        FrameLayout.LayoutParams thumbParams = new FrameLayout.LayoutParams(dp(24), dp(24),
                Gravity.CENTER_VERTICAL | (on ? Gravity.END : Gravity.START));
        thumbParams.setMargins(dp(3), 0, dp(3), 0); toggle.addView(thumb, thumbParams);
        row.addView(toggle, new LinearLayout.LayoutParams(dp(50), dp(30)));
        row.setBackground(view.rowSurface()); row.setFocusable(true);
        row.setContentDescription(context.getString(R.string.set_row_description, s(title), s(on ? R.string.set_on : R.string.set_off)));
        row.setOnClickListener(v -> action.run());
        return row;
    }

    private void costs() {
        note(R.string.set_costs_note_title, R.string.set_costs_note_body);
        section(R.string.set_costs_now);
        card(item(icon(R.drawable.settings_ic_device, 13, true), s(R.string.set_on_device),
                        s(R.string.set_costs_on_device_sub), true, null),
                modelsRow());
        section(R.string.set_costs_later);
        card(item(icon(R.drawable.settings_ic_card, 13, false), s(R.string.set_costs_paid_api), null, false, null),
                item(icon(R.drawable.settings_ic_chart, 13, false), s(R.string.set_costs_tracking), null, false, null));
    }

    private void support() {
        section(R.string.set_support_help);
        card(item(icon(R.drawable.settings_ic_download, 13, true), s(R.string.set_support_models),
                        context.getString(R.string.set_models_download_sub, s(R.string.ws_models)), true, view::openModels),
                item(icon(R.drawable.settings_ic_cancel, 13, true), s(R.string.set_support_cancel),
                        context.getString(R.string.set_support_cancel_sub, s(R.string.ws_cancel_processing)), true, null),
                item(icon(R.drawable.figma_crown, 6, true), s(R.string.ws_faq_title),
                        s(R.string.set_support_guide_sub), true, () -> view.openPage(FAQ)));
        section(R.string.set_support_contact);
        card(item(icon(R.drawable.figma_support, 10, false), s(R.string.set_support_request), null, false, null));
        section(R.string.set_about);
        card(item(icon(R.drawable.settings_ic_file, 13, true), s(R.string.op_licenses),
                        s(R.string.set_legal_sub), true, () -> LegalSheet.show(view)),
                item(icon(R.drawable.settings_ic_info, 13, true), s(R.string.set_version), BuildConfig.VERSION_NAME, true, null));
    }

    private void appearance() {
        section(R.string.set_theme);
        card(theme(R.drawable.settings_theme_moon, R.string.set_theme_dark, false),
                theme(R.drawable.settings_theme_sun, R.string.set_theme_light, true));
        section(R.string.set_colors);
        int[] accentNames = {R.string.set_color_blue, R.string.set_color_violet, R.string.set_color_green,
                R.string.set_color_orange, R.string.set_color_pink, R.string.set_color_teal};
        View[] accents = new View[AppTheme.ACCENTS.length];
        for (int i = 0; i < accents.length; i++) {
            final int index = i;
            accents[i] = swatch(AppTheme.ACCENTS[i], AppTheme.accent == i, s(accentNames[i]), () -> AppTheme.setAccent(context, index));
        }
        int[] toneNames = AppTheme.light
                ? new int[]{R.string.set_tone_standard, R.string.set_tone_warm, R.string.set_tone_cool}
                : new int[]{R.string.set_tone_standard, R.string.set_tone_black, R.string.set_tone_navy};
        View[] tones = new View[AppTheme.tones()];
        for (int i = 0; i < tones.length; i++) {
            final int index = i;
            tones[i] = swatch(AppTheme.background(AppTheme.light, i), AppTheme.tone == i, s(toneNames[i]), () -> AppTheme.setTone(context, index));
        }
        card(choice(R.string.set_accent, accents, false), choice(R.string.set_background, tones, false));
        section(R.string.set_text_motion);
        int[] sizeNames = {R.string.set_size_small, R.string.set_size_normal, R.string.set_size_large, R.string.set_size_xlarge};
        View[] sizes = new View[AppTheme.TEXT.length];
        for (int i = 0; i < sizes.length; i++) {
            final int index = i; boolean current = AppTheme.text == i;
            TextView letter = view.pageText("A", 16, current ? AppTheme.ON : INK, true);
            letter.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13 + i * 3); letter.setGravity(Gravity.CENTER);
            letter.setBackground(surface(current ? ACCENT : 0, 20));
            pick(letter, s(sizeNames[i]), current, () -> AppTheme.setText(context, index));
            sizes[i] = letter;
        }
        boolean on = AppTheme.animations;
        card(choice(R.string.set_text_size, sizes, true), toggle(icon(R.drawable.settings_ic_sparkle, 13, true),
                R.string.set_animations, R.string.set_animations_sub, on, () -> AppTheme.setAnimations(context, !on)));
    }

    private void pick(View option, String name, boolean current, Runnable action) {
        option.setContentDescription(current ? context.getString(R.string.ws_selected_destination, name) : name);
        option.setSelected(current); option.setFocusable(true);
        option.setOnClickListener(v -> action.run());
    }

    private View swatch(int color, boolean current, String name, Runnable action) {
        ImageView dot = image(R.drawable.settings_ic_check);
        GradientDrawable fill = surface(color, 18); fill.setStroke(dp(1), AppTheme.STROKE);
        dot.setBackground(fill); dot.setPadding(dp(9), dp(9), dp(9), dp(9));
        int luminance = ((color >> 16 & 255) * 3 + (color >> 8 & 255) * 6 + (color & 255)) / 10;
        dot.setImageTintList(ColorStateList.valueOf(luminance > 170 ? 0xFF1C1C1E : AppTheme.ON));
        dot.setImageAlpha(current ? 255 : 0);
        pick(dot, name, current, action);
        return dot;
    }

    private LinearLayout choice(int title, View[] options, boolean segmented) {
        LinearLayout block = column(); block.setPadding(dp(20), dp(12), dp(14), dp(12));
        TextView label = view.pageText(s(title), 17, INK, true); heading(label);
        block.addView(label, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout line = new LinearLayout(context); line.setGravity(Gravity.CENTER_VERTICAL);
        if (segmented) { line.setBackground(surface(OFF, 22)); line.setPadding(dp(2), dp(2), dp(2), dp(2)); }
        for (int i = 0; i < options.length; i++) {
            LinearLayout.LayoutParams params = segmented ? new LinearLayout.LayoutParams(0, dp(40), 1)
                    : new LinearLayout.LayoutParams(dp(36), dp(36));
            if (!segmented && i > 0) params.leftMargin = dp(10);
            line.addView(options[i], params);
        }
        LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(-1, -2); lineParams.topMargin = dp(10);
        block.addView(line, lineParams);
        return block;
    }

    private LinearLayout theme(int resource, int title, boolean light) {
        boolean current = AppTheme.light == light;
        LinearLayout row = item(icon(resource, 11, true), s(title), null, true, null);
        if (current) row.setContentDescription(context.getString(R.string.ws_selected_destination, s(title)));
        ImageView check = image(R.drawable.ic_nav_done); check.setImageTintList(ColorStateList.valueOf(ACCENT));
        check.setVisibility(current ? View.VISIBLE : View.INVISIBLE);
        row.addView(check, new LinearLayout.LayoutParams(dp(24), dp(24)));
        row.setBackground(view.rowSurface()); row.setFocusable(true); row.setSelected(current);
        row.setOnClickListener(v -> AppTheme.set(context, light));
        return row;
    }

    private void privacy() {
        note(R.string.set_privacy_note_title, R.string.set_privacy_note_body);
        section(R.string.set_privacy_how);
        card(item(icon(R.drawable.settings_ic_device, 13, true), s(R.string.set_on_device),
                        s(R.string.set_privacy_local_sub), true, null),
                item(icon(R.drawable.settings_ic_download, 13, true), s(R.string.set_privacy_network),
                        s(R.string.set_privacy_network_sub), true, null));
        section(R.string.set_privacy_remember);
        card(item(icon(R.drawable.settings_ic_trash, 13, true), s(R.string.set_privacy_delete),
                        s(R.string.set_privacy_delete_sub), true, null),
                item(icon(R.drawable.settings_ic_lock, 13, true), s(R.string.set_privacy_access),
                        s(R.string.set_privacy_access_sub), true, null));
    }

    private void faq() {
        section(R.string.set_faq_steps);
        card(step(1, s(R.string.set_faq_step1),
                        context.getString(R.string.set_models_download_sub, s(R.string.ws_models)), view::openModels),
                step(2, s(R.string.set_faq_step2),
                        context.getString(R.string.set_faq_step2_sub, s(R.string.ws_try), s(R.string.ws_live_chat)), null),
                step(3, s(R.string.set_faq_step3),
                        context.getString(R.string.set_faq_step3_sub, s(R.string.ws_library)), null));
        section(R.string.set_faq_more);
        card(item(icon(R.drawable.ic_lucide_upload, 13, true), context.getString(R.string.set_faq_library, s(R.string.ws_library)),
                        s(R.string.set_faq_library_sub), true, null),
                item(icon(R.drawable.figma_members, 6, true), s(R.string.set_faq_speakers),
                        s(R.string.set_faq_speakers_sub), true, null),
                item(icon(R.drawable.settings_ic_cancel, 13, true), s(R.string.set_faq_cancel),
                        s(R.string.set_faq_cancel_sub), true, null));
    }

    private View modelsRow() {
        return item(icon(R.drawable.settings_ic_download, 13, true), s(R.string.set_models_row),
                context.getString(R.string.set_models_row_sub, s(R.string.ws_models)), true, view::openModels);
    }

    private void note(int title, int body) {
        LinearLayout card = column(); card.setBackground(surface(SURFACE, 40));
        card.setPadding(dp(20), dp(18), dp(20), dp(20));
        TextView head = view.pageText(s(title), 20, INK, true); heading(head);
        TextView copy = view.pageText(s(body), 15, MUTED, false); copy.setPadding(0, dp(4), 0, 0);
        card.addView(head); card.addView(copy);
        page.addView(card, new LinearLayout.LayoutParams(-1, -2)); gap(10);
    }

    private void section(int title) {
        TextView label = view.pageText(s(title), 15, MUTED, true);
        label.setPadding(dp(20), dp(page.getChildCount() == 0 ? 4 : 12), dp(20), dp(8)); heading(label);
        page.addView(label, new LinearLayout.LayoutParams(-1, -2));
    }

    private void card(View... rows) {
        LinearLayout card = view.settingsCard();
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) view.settingsDivider(card);
            card.addView(rows[i], new LinearLayout.LayoutParams(-1, -2));
        }
        view.cardEdges(card);
        page.addView(card, new LinearLayout.LayoutParams(-1, -2)); gap(10);
    }

    private LinearLayout step(int number, String title, String subtitle, Runnable action) {
        TextView badge = view.pageText(String.valueOf(number), 22, AppTheme.ON, true);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24); badge.setGravity(Gravity.CENTER);
        badge.setBackground(surface(ACCENT, 25));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout row = item(badge, title, subtitle, true, action);
        row.setContentDescription(context.getString(R.string.set_row_description,
                context.getString(R.string.set_step, number), row.getContentDescription()));
        return row;
    }

    private LinearLayout item(View badge, String title, String subtitle, boolean available, Runnable action) {
        LinearLayout row = new LinearLayout(context); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(20), dp(7), dp(14), dp(7)); row.setMinimumHeight(dp(74));
        row.addView(badge, new LinearLayout.LayoutParams(dp(50), dp(50)));
        LinearLayout labels = column(); labels.setPadding(dp(22), 0, dp(4), 0);
        labels.addView(view.pageText(title, 17, available ? INK : MUTED, true));
        if (subtitle != null) labels.addView(view.pageText(subtitle, 15, MUTED, false));
        String detail = subtitle;
        if (!available) {
            detail = s(R.string.set_unavailable);
            TextView tag = view.pageText(detail, 12, MUTED, true);
            tag.setPadding(dp(9), dp(4), dp(9), dp(4)); tag.setBackground(surface(OFF, 12));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2); params.topMargin = dp(5);
            labels.addView(tag, params);
        }
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        row.setContentDescription(detail == null ? title : context.getString(R.string.set_row_description, title, detail));
        if (action != null) {
            row.setBackground(view.rowSurface());
            row.addView(image(R.drawable.figma_chevron), new LinearLayout.LayoutParams(dp(20), dp(20)));
            row.setOnClickListener(v -> action.run()); row.setFocusable(true);
        } else if (Build.VERSION.SDK_INT >= 28) row.setScreenReaderFocusable(true);
        return row;
    }

    private View icon(int resource, int inset, boolean available) {
        ImageView icon = image(resource); icon.setPadding(dp(inset), dp(inset), dp(inset), dp(inset));
        icon.setBackground(surface(available ? ACCENT : OFF, 25));
        if (!available) { icon.setImageAlpha(115); if (AppTheme.light) icon.setImageTintList(ColorStateList.valueOf(MUTED)); }
        return icon;
    }

    private ImageView image(int resource) {
        ImageView image = new ImageView(context); image.setImageResource(resource);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private void heading(TextView label) { if (Build.VERSION.SDK_INT >= 28) label.setAccessibilityHeading(true); }
    private String s(int resource) { return context.getString(resource); }
    private LinearLayout column() { LinearLayout v = new LinearLayout(context); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private void gap(int height) { page.addView(new View(context), new LinearLayout.LayoutParams(1, dp(height))); }
    private GradientDrawable surface(int color, int radius) {
        GradientDrawable background = new GradientDrawable(); background.setColor(color);
        background.setCornerRadius(dp(radius)); return background;
    }
    private int dp(float value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }
}
