package com.voicespace.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;

/** Figma artwork occupies (0, 188, 402, 686) in the 402 x 874 frame. */
public final class ConceptBackgroundView extends View {
    private static final long WAVE_PERIOD_MS = 16000L;
    private static final long WAVE_START_MS = SystemClock.uptimeMillis();
    private final BitmapDrawable artwork;
    private static final int COLUMNS = 24, ROWS = 8;
    private final float[] vertices = new float[2 * (COLUMNS + 1) * (ROWS + 1)];
    private boolean animate;
    private boolean observing;
    private final ContentObserver motionSettings = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) { updateMotion(); }
    };

    public ConceptBackgroundView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        artwork = (BitmapDrawable) context.getDrawable(R.drawable.figma_device_background);
    }

    private void updateMotion() {
        boolean visible = isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE;
        if (visible != observing) {
            if (visible) getContext().getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, motionSettings);
            else getContext().getContentResolver().unregisterContentObserver(motionSettings);
            observing = visible;
        }
        animate = visible && ValueAnimator.areAnimatorsEnabled();
        invalidate();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        updateMotion();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateMotion();
    }

    @Override protected void onDetachedFromWindow() {
        if (observing) getContext().getContentResolver().unregisterContentObserver(motionSettings);
        observing = false;
        animate = false;
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(0xFF1D1D1D);
        // Keep the exported frame's vertical placement, including the system-bar area.
        // The decorative image alone adapts to the viewport; text remains scalable sp.
        int top = Math.round(getHeight() * 188f / 874f);
        if (animate) {
            long elapsed = SystemClock.uptimeMillis() - WAVE_START_MS;
            updateVertices(top, (elapsed % WAVE_PERIOD_MS) / (double) WAVE_PERIOD_MS);
            canvas.drawBitmapMesh(artwork.getBitmap(), COLUMNS, ROWS, vertices, 0, null, 0, artwork.getPaint());
            postInvalidateOnAnimation();
        } else {
            artwork.setBounds(0, top, getWidth(), getHeight());
            artwork.draw(canvas);
        }
    }

    private void updateVertices(int top, double phase) {
        // Shared vertices keep the texture continuous. Only interior y coordinates move.
        int height = getHeight() - top;
        double t = phase * 2.0 * Math.PI;
        for (int x = 0; x <= COLUMNS; x++) {
            double p = x * 0.61;
            double displacement = height * 0.026 * (Math.sin(2*t + p) - Math.sin(p)
                    + 0.4 * (Math.sin(3*t - p*1.7) + Math.sin(p*1.7)));
            for (int y = 0; y <= ROWS; y++) {
                float v = (float) y / ROWS;
                int i = 2 * (y * (COLUMNS + 1) + x);
                vertices[i] = getWidth() * x / (float) COLUMNS;
                vertices[i+1] = top + height * v + (float) (displacement * 4 * v * (1-v));
            }
        }
    }
}
