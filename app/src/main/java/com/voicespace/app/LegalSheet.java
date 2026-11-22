package com.voicespace.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.widget.NestedScrollView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Bottom sheet with the app notice, data handling and bundled licence texts. */
final class LegalSheet {
    private static final String[] FILES = {"gigaam-MIT.txt", "nemotron-OpenMDW-1.1.txt", "onnxruntime-MIT.txt",
            "Apache-2.0.txt", "lucide.txt", "3dicons-CC0.txt", "fluent-emoji.txt"};
    private final RecordingsView view;
    private final Context context;
    private final float density;
    private LinearLayout body;

    private LegalSheet(RecordingsView view) {
        this.view = view; context = view.getContext();
        density = context.getResources().getDisplayMetrics().density;
    }

    static void show(RecordingsView view) { new LegalSheet(view).open(); }

    private void open() {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        LinearLayout sheet = new LinearLayout(context); sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable shape = new GradientDrawable(); shape.setColor(AppTheme.BG);
        float radius = dp(32);
        shape.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        sheet.setBackground(shape); sheet.setClipToOutline(true);
        View handle = new View(context); handle.setBackground(fill(AppTheme.STROKE, 2));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(40), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL; handleParams.topMargin = dp(10);
        sheet.addView(handle, handleParams);
        TextView title = view.pageText(context.getString(R.string.set_legal_title), 22, AppTheme.INK, true);
        title.setPadding(dp(24), dp(14), dp(24), dp(12));
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        sheet.addView(title, new LinearLayout.LayoutParams(-1, -2));
        NestedScrollView scroll = new NestedScrollView(context); scroll.setVerticalScrollBarEnabled(false);
        body = new LinearLayout(context); body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(17), dp(2), dp(17), dp(40));
        card(R.string.set_legal_app_title, context.getString(R.string.set_legal_app_1, BuildConfig.VERSION_NAME),
                s(R.string.set_legal_app_2), s(R.string.set_legal_app_3));
        card(R.string.set_legal_data_title, s(R.string.set_legal_data_1), s(R.string.set_legal_data_2),
                s(R.string.set_legal_data_3), s(R.string.set_legal_data_4), s(R.string.set_legal_data_5),
                s(R.string.set_legal_data_6));
        card(R.string.set_legal_models_title, s(R.string.set_legal_models_1), s(R.string.set_legal_models_2),
                s(R.string.set_legal_models_3), s(R.string.set_legal_models_4));
        card(R.string.set_legal_parts_title, s(R.string.set_legal_parts_1));
        StringBuilder texts = new StringBuilder();
        for (String name : FILES) {
            try (InputStream input = context.getAssets().open("licenses/" + name)) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096]; int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                if (texts.length() > 0) texts.append("\n\n———\n\n");
                texts.append(new String(output.toByteArray(), StandardCharsets.UTF_8).trim());
            } catch (Exception ignored) { }
        }
        if (texts.length() > 0) {
            TextView full = card(R.string.set_legal_texts_title, texts.toString());
            full.setTextSize(12); full.setTextIsSelectable(true);
        }
        scroll.addView(body, new ViewGroup.LayoutParams(-1, -2));
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        int height = Math.round(context.getResources().getDisplayMetrics().heightPixels * .78f);
        dialog.setContentView(sheet, new ViewGroup.LayoutParams(-1, height));
        ((View) sheet.getParent()).setBackgroundColor(Color.TRANSPARENT);
        BottomSheetBehavior<?> behavior = dialog.getBehavior();
        behavior.setPeekHeight(height); behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        dialog.show();
    }

    private TextView card(int title, String... paragraphs) {
        LinearLayout card = new LinearLayout(context); card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(fill(AppTheme.SURFACE, 28)); card.setPadding(dp(18), dp(16), dp(18), dp(18));
        TextView head = view.pageText(s(title), 17, AppTheme.INK, true);
        if (android.os.Build.VERSION.SDK_INT >= 28) head.setAccessibilityHeading(true);
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));
        TextView last = head;
        for (String paragraph : paragraphs) {
            last = view.pageText(paragraph, 15, AppTheme.MUTED, false); last.setLineSpacing(0, 1.18f);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2); params.topMargin = dp(8);
            card.addView(last, params);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2); params.bottomMargin = dp(10);
        body.addView(card, params);
        return last;
    }

    private GradientDrawable fill(int color, int radius) {
        GradientDrawable background = new GradientDrawable(); background.setColor(color);
        background.setCornerRadius(dp(radius)); return background;
    }
    private String s(int resource) { return context.getString(resource); }
    private int dp(float value) { return Math.round(value * density); }
}
