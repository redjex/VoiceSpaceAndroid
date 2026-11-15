package com.voicespace.app;

import android.content.Context;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.RuntimeShader;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;

/** Overlapping, heavily diffused blue orbs, with an untouched charcoal upper half. */
public final class GlowBackgroundView extends View {
    private static final int BACKGROUND = 0xFF1D1D1D;
    private final Paint[] glows = new Paint[5];
    private final Matrix[] transforms = new Matrix[5];
    private final float[] centresX = {.50f, .08f, .47f, .94f, .73f};
    private final float[] centresY = {1.08f, 1.02f, 1.05f, 1.04f, 1.15f};
    private final float[] radiiX = {1.15f, .69f, .76f, .68f, .56f};
    private final float[] radiiY = {.57f, .39f, .45f, .40f, .34f};
    private final ValueAnimator motion;
    private final ValueAnimator lift;
    private float phase;
    private float liftProgress;
    private boolean liftStarted;
    private Aurora aurora;
    private boolean hostResumed;
    private long lastFrame;

    public GlowBackgroundView(Context context) {
        super(context);
        setBackgroundColor(BACKGROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        for (int i = 0; i < transforms.length; i++) transforms[i] = new Matrix();
        if (Build.VERSION.SDK_INT >= 33) aurora = new Aurora();
        motion = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
        motion.setDuration(60_000L);
        motion.setRepeatCount(ValueAnimator.INFINITE);
        motion.setInterpolator(new LinearInterpolator());
        motion.addUpdateListener(animation -> {
            phase = (float) animation.getAnimatedValue();
            long now = SystemClock.uptimeMillis();
            if (now - lastFrame >= 32) {
                lastFrame = now;
                invalidate();
            }
        });
        lift = ValueAnimator.ofFloat(0f, 1f);
        lift.setDuration(2800L);
        lift.setInterpolator(new PathInterpolator(.16f, 1f, .3f, 1f));
        lift.addUpdateListener(animation -> {
            liftProgress = (float) animation.getAnimatedValue();
            invalidate();
        });
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        // Centres sit near or beyond the bottom edge: only their soft light is visible.
        // Elliptical radial shaders provide a blur-like falloff without bitmap allocations.
        glows[0] = orb(0x246DB9, 100);
        glows[1] = orb(0x3AA8FD, 65);
        glows[2] = orb(0x2167CA, 104);
        glows[3] = orb(0x62BCFF, 58);
        glows[4] = orb(0x3AA8FD, 36);
    }

    private Paint orb(int rgb, int alpha) {
        int red = Color.red(rgb), green = Color.green(rgb), blue = Color.blue(rgb);
        int[] colors = {
                Color.argb(alpha, red, green, blue),
                Color.argb(Math.round(alpha * .85f), red, green, blue),
                Color.argb(Math.round(alpha * .43f), red, green, blue),
                Color.argb(Math.round(alpha * .10f), red, green, blue),
                Color.argb(0, red, green, blue)
        };
        RadialGradient gradient = new RadialGradient(0, 0, 1, colors,
                new float[]{0, .23f, .52f, .79f, 1}, Shader.TileMode.CLAMP);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        paint.setShader(gradient);
        return paint;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (Build.VERSION.SDK_INT >= 33 && aurora != null) {
            aurora.draw(canvas, getWidth(), getHeight(), phase, liftProgress);
            return;
        }
        for (int i = 0; i < glows.length; i++) {
            Paint glow = glows[i];
            if (glow == null) continue;
            // All frequencies are integers: the one-minute loop has no visible seam.
            float offset = i * 1.37f;
            float x = centresX[i] + .18f * (float) Math.sin(phase * (3 + i % 3) + offset);
            float y = centresY[i] - .04f + .05f * (float) Math.sin(phase * (2 + i % 2) + offset);
            // Individual launch offsets make the light rise in soft, overlapping waves.
            float launch = Math.max(0f, Math.min(1f, (liftProgress - i * .035f) / (1f - i * .035f)));
            y += .62f * (1f - launch);
            float breath = 1f + .11f * (float) Math.sin(phase * (2 + i % 3) + offset);
            Matrix transform = transforms[i];
            transform.setScale(getWidth() * radiiX[i] * breath, getHeight() * radiiY[i] * 1.12f * breath);
            transform.postTranslate(getWidth() * x, getHeight() * y);
            glow.getShader().setLocalMatrix(transform);
            glow.setAlpha(Math.round(.88f * launch * (235 + 20 * (float) Math.sin(phase * (3 + i % 2) + offset))));
            canvas.drawRect(0, 0, getWidth(), getHeight(), glow);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateMotion();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateMotion();
    }

    @Override
    public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        updateMotion();
    }

    public void setHostResumed(boolean resumed) {
        hostResumed = resumed;
        updateMotion();
    }

    private void updateMotion() {
        if (motion == null || lift == null) return;
        // Respect disabled system animations and do no animation work off-screen.
        if (!ValueAnimator.areAnimatorsEnabled()) {
            motion.cancel();
            lift.cancel();
            liftProgress = 1f;
            liftStarted = true;
            phase = 0;
            invalidate();
        } else if (hostResumed && isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE) {
            if (!motion.isStarted()) motion.start();
            else if (motion.isPaused()) motion.resume();
            if (!liftStarted) {
                liftStarted = true;
                lift.start();
            } else if (lift.isPaused()) lift.resume();
        } else if (motion.isStarted()) {
            motion.pause();
            if (lift.isStarted()) lift.pause();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        motion.cancel();
        lift.cancel();
        liftStarted = false;
        liftProgress = 0;
        super.onDetachedFromWindow();
    }

    /** Soft, domain-warped light curtains; rendered directly on the GPU on Android 13+. */
    @android.annotation.TargetApi(33)
    private static final class Aurora {
        private static final String SOURCE =
                "uniform float2 resolution;\n" +
                "uniform float time;\n" +
                "uniform float reveal;\n" +
                "float ribbon(float distance, float width) {\n" +
                "  float q = distance / width;\n" +
                "  float q2 = q * q;\n" +
                "  return 1.0 / (1.0 + q2 * (1.0 + 0.48 * q2));\n" +
                "}\n" +
                "half4 main(float2 position) {\n" +
                "  float2 uv = position / resolution;\n" +
                "  float x = uv.x;\n" +
                "  float y = uv.y - (1.0 - reveal) * 0.66;\n" +
                "  float t = time;\n" +
                "  float lift = smoothstep(0.48, 1.03, y);\n" +
                "  float bend = x + 0.19 * sin(y * 4.0 + t * 2.0);\n" +
                "  float w = sin(bend * 3.8 + t);\n" +
                "  float v = sin(bend * 7.1 - t * 2.0);\n" +
                "  float ridge1 = 0.85 + 0.11 * w + 0.045 * v;\n" +
                "  float ridge2 = 1.00 - 0.11 * w + 0.055 * v;\n" +
                "  float ridge3 = 0.77 + 0.085 * v;\n" +
                // Broad, feathered ribbons, not sharp lines or solid circles.
                "  float a = ribbon(y - ridge1, 0.19);\n" +
                "  float b = ribbon(y - ridge2, 0.26);\n" +
                "  float c = ribbon(y - ridge3, 0.14);\n" +
                // Folds within the curtains drift at different rates and disappear upwards.
                "  float fold = 0.64 + 0.36 * sin(bend * 11.0 + w * 1.6 - t * 3.0);\n" +
                "  float side = 0.7 + 0.3 * w;\n" +
                "  float haze = smoothstep(0.48, 1.2, y);\n" +
                "  float3 light = float3(0.035, 0.17, 0.37) * haze * 0.65;\n" +
                "  light += float3(0.055, 0.26, 0.48) * a * fold * 0.58;\n" +
                "  light += float3(0.025, 0.10, 0.40) * b * (1.0 - fold * 0.4) * 0.66;\n" +
                "  light += float3(0.15, 0.38, 0.49) * c * side * fold * 0.40;\n" +
                "  float3 base = float3(29.0 / 255.0);\n" +
                "  float3 color = base + light * lift * reveal * 0.90;\n" +
                // Sub-pixel dither avoids visible bands in the large, dark gradients.
                "  float3 hash = fract(position.xyx * 0.1031);\n" +
                "  hash += dot(hash, hash.yzx + 33.33);\n" +
                "  float grain = fract((hash.x + hash.y) * hash.z);\n" +
                "  color += (grain - 0.5) / 255.0 * smoothstep(0.48, 0.85, y) * reveal;\n" +
                "  return half4(color, 1.0);\n" +
                "}\n";
        private final RuntimeShader shader = new RuntimeShader(SOURCE);
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

        Aurora() { paint.setShader(shader); }

        void draw(Canvas canvas, int width, int height, float time, float reveal) {
            shader.setFloatUniform("resolution", Math.max(1, width), Math.max(1, height));
            shader.setFloatUniform("time", time);
            shader.setFloatUniform("reveal", reveal);
            canvas.drawRect(0, height * .48f, width, height, paint);
        }
    }
}
