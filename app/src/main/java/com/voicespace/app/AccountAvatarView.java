package com.voicespace.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import androidx.appcompat.widget.AppCompatImageView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Small, anonymous HTTPS image requests, independent of authentication and audio workers. */
public final class AccountAvatarView extends AppCompatImageView {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // Memory only: account photos are never persisted to shared storage.
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    private static final ThreadPoolExecutor LOADER = new ThreadPoolExecutor(2, 2, 30,
            TimeUnit.SECONDS, new ArrayBlockingQueue<>(24));
    static { LOADER.allowCoreThreadTimeOut(true); }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path circle = new Path();
    private String initials = "VS", avatarUrl;
    private int generation;
    private Future<?> request;

    public AccountAvatarView(Context context) {
        super(context);
        setScaleType(ScaleType.CENTER_CROP);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextAlign(Paint.Align.CENTER);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Call on the UI thread. Missing or invalid photos always show the account initials. */
    public void setAccount(String name, String url) {
        initials = initials(name);
        String normalized = null;
        try { normalized = checkedUrl(url).toExternalForm(); }
        catch (Exception ignored) { }
        if (java.util.Objects.equals(avatarUrl, normalized)) { invalidate(); return; }
        cancelRequest();
        avatarUrl = normalized;
        setImageDrawable(null);
        if (isAttachedToWindow()) load();
        invalidate();
    }

    private static String initials(String name) {
        if (name == null || name.trim().isEmpty()) return "VS";
        String[] words = name.trim().split("\\s+");
        String first = new String(Character.toChars(words[0].codePointAt(0)));
        String last = words.length > 1
                ? new String(Character.toChars(words[words.length - 1].codePointAt(0))) : "";
        return (first + last).toUpperCase(Locale.ROOT);
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); load(); }
    @Override protected void onDetachedFromWindow() { cancelRequest(); super.onDetachedFromWindow(); }

    private void cancelRequest() {
        generation++;
        if (request != null) { request.cancel(true); request = null; LOADER.purge(); }
    }

    private void load() {
        if (avatarUrl == null || request != null) return;
        Bitmap cached = CACHE.get(avatarUrl);
        if (cached != null) { setImageBitmap(cached); return; }
        final String url = avatarUrl;
        final int version = generation;
        final WeakReference<AccountAvatarView> target = new WeakReference<>(this);
        try {
            request = LOADER.submit(() -> {
                Bitmap image = null;
                try {
                    image = download(url);
                    if (image != null && !Thread.currentThread().isInterrupted()) CACHE.put(url, image);
                } catch (Exception | OutOfMemoryError ignored) { /* Keep the initials. */ }
                final Bitmap result = image;
                MAIN.post(() -> {
                    AccountAvatarView view = target.get();
                    if (view == null || view.generation != version || !view.isAttachedToWindow()) return;
                    view.request = null;
                    if (result != null) view.setImageBitmap(result);
                });
            });
        } catch (RejectedExecutionException ignored) { /* Bounded queue: keep fallback. */ }
    }

    private static URL checkedUrl(String value) throws IOException {
        if (value == null || value.length() > 4096) throw new IOException("Invalid image URL");
        URL url = new URL(value);
        if (!"https".equalsIgnoreCase(url.getProtocol()) || url.getHost().isEmpty()
                || url.getUserInfo() != null || (url.getPort() != -1 && url.getPort() != 443)) {
            throw new IOException("HTTPS image required");
        }
        return url;
    }

    private static Bitmap download(String address) throws IOException {
        URL url = checkedUrl(address);
        long deadline = SystemClock.elapsedRealtime() + 15000;
        for (int redirect = 0; redirect <= 3; redirect++) {
            if (Thread.currentThread().isInterrupted() || SystemClock.elapsedRealtime() > deadline) return null;
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "image/*");
            try {
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) return null;
                    url = checkedUrl(new URL(url, location).toExternalForm());
                    continue;
                }
                if (status != 200 || connection.getContentLengthLong() > MAX_BYTES) return null;
                String type = connection.getContentType();
                if (type == null || !type.toLowerCase(Locale.ROOT).startsWith("image/")) return null;
                byte[] bytes;
                try (InputStream input = connection.getInputStream();
                     ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (Thread.currentThread().isInterrupted() || SystemClock.elapsedRealtime() > deadline
                                || output.size() + count > MAX_BYTES) return null;
                        output.write(buffer, 0, count);
                    }
                    bytes = output.toByteArray();
                }
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                if (options.outWidth <= 0 || options.outHeight <= 0 || options.outWidth > 8192
                        || options.outHeight > 8192 || (long) options.outWidth * options.outHeight > 32000000) return null;
                options.inSampleSize = 1;
                while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 256) {
                    options.inSampleSize *= 2;
                }
                options.inJustDecodeBounds = false;
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            } finally { connection.disconnect(); }
        }
        return null;
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        circle.reset();
        circle.addCircle(width / 2f, height / 2f, Math.min(width, height) / 2f, Path.Direction.CW);
    }

    @Override protected void onDraw(Canvas canvas) {
        int saved = canvas.save();
        canvas.clipPath(circle);
        if (getDrawable() == null) {
            canvas.drawColor(0xFF393940);
            paint.setColor(0xFFF2F2F7);
            paint.setTextSize(Math.min(getWidth(), getHeight()) * 0.36f);
            canvas.drawText(initials, getWidth() / 2f,
                    getHeight() / 2f - (paint.ascent() + paint.descent()) / 2f, paint);
        } else super.onDraw(canvas);
        canvas.restoreToCount(saved);
    }
}
