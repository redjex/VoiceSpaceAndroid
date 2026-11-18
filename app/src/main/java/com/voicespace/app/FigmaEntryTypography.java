package com.voicespace.app;

import android.graphics.Typeface;
import android.os.Build;
import android.widget.TextView;

/** Shared typography for the entry screens; bundled Matter includes Cyrillic glyphs. */
final class FigmaEntryTypography {
    private FigmaEntryTypography() {}

    static void apply(TextView view, float size, int weight, float lineHeight) {
        Typeface base = view.getResources().getFont(weight >= 600 ? R.font.matter_semibold
                : weight >= 500 ? R.font.matter_medium : R.font.matter_regular);
        view.setTypeface(Build.VERSION.SDK_INT >= 28 ? Typeface.create(base, weight, false)
                : base);
        view.setTextSize(size);
        view.setIncludeFontPadding(false);
        if (lineHeight > 0) {
            android.graphics.Paint.FontMetricsInt metrics = view.getPaint().getFontMetricsInt();
            view.setLineSpacing(view.getTextSize() * lineHeight - (metrics.descent - metrics.ascent), 1f);
        }
    }
}
