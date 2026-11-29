package com.voicespace.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.ColorStateList;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Keeps a user-started recording alive outside the app. The activity still owns the recorder. */
public final class RecordingService extends Service {
    interface Host {
        boolean recording();
        long elapsedMs();
        void stop();
    }
    private static final String STOP = "com.voicespace.app.STOP_RECORDING", CHANNEL = "recording";
    private static final int ID = 1;
    static volatile boolean running, appVisible;
    private static Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wake;
    private WindowManager windows;
    private WindowManager.LayoutParams place;
    private LinearLayout bubble;
    private TextView clock;
    private boolean draining;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Host owner = host;
            boolean active = owner != null && owner.recording();
            if (!active && !draining) {
                draining = true;
                getSystemService(NotificationManager.class).notify(ID, notification(true));
            }
            boolean show = active && !appVisible && overlay(RecordingService.this);
            if (show && bubble == null) showBubble(); else if (!show && bubble != null) hideBubble();
            if (bubble != null) clock.setText(time(owner.elapsedMs()));
            handler.postDelayed(this, 500);
        }
    };

    private static SharedPreferences store(Context context) {
        return context.getSharedPreferences("background", Context.MODE_PRIVATE);
    }
    static boolean enabled(Context context) { return store(context).getBoolean("record", false); }
    static void setEnabled(Context context, boolean value) { store(context).edit().putBoolean("record", value).apply(); }
    static boolean overlay(Context context) {
        return store(context).getBoolean("overlay", false) && Settings.canDrawOverlays(context);
    }
    static void setOverlay(Context context, boolean value) { store(context).edit().putBoolean("overlay", value).apply(); }

    static void start(Context context, Host owner) {
        host = owner;
        try { context.startForegroundService(new Intent(context, RecordingService.class)); }
        catch (RuntimeException denied) { host = null; }
    }
    static void stop(Context context) {
        host = null;
        // A service that has not reached startForeground yet stops itself in onStartCommand.
        if (running) { running = false; context.stopService(new Intent(context, RecordingService.class)); }
    }

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(AppLanguage.wrap(base)); }
    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            if (host != null) host.stop(); else stopSelf();
            return START_NOT_STICKY;
        }
        AppTheme.load(this);
        draining = false;
        if (Build.VERSION.SDK_INT >= 30) startForeground(ID, notification(false), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(ID, notification(false));
        if (host == null) { stopSelf(); return START_NOT_STICKY; }
        running = true;
        if (wake == null) {
            wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "voicespace:recording");
            wake.acquire(90 * 60 * 1000L);
        }
        handler.removeCallbacks(tick); handler.post(tick);
        return START_NOT_STICKY;
    }
    @Override public void onTaskRemoved(Intent rootIntent) {
        Host owner = host;
        if (owner != null) owner.stop();
        host = null; stopSelf();
    }
    @Override public void onDestroy() {
        handler.removeCallbacks(tick); hideBubble();
        if (wake != null && wake.isHeld()) wake.release();
        running = false;
        super.onDestroy();
    }

    private Notification notification(boolean finishing) {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, getString(R.string.op_bg_channel), NotificationManager.IMPORTANCE_LOW));
        Notification.Builder builder = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_lucide_mic)
                .setContentTitle(getString(finishing ? R.string.op_finishing_transcription : R.string.op_bg_recording))
                .setContentIntent(PendingIntent.getActivity(this, 0, getPackageManager().getLaunchIntentForPackage(getPackageName()),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .setColor(AppTheme.ACCENT).setOngoing(true).setOnlyAlertOnce(true);
        if (!finishing) {
            Host owner = host;
            builder.setContentText(getString(R.string.op_bg_recording_detail)).setUsesChronometer(true)
                    .setWhen(System.currentTimeMillis() - (owner == null ? 0 : owner.elapsedMs()))
                    .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_dock_stop),
                            getString(R.string.op_bg_stop), PendingIntent.getService(this, 1,
                            new Intent(this, RecordingService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build());
        }
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return builder.build();
    }

    private void showBubble() {
        windows = getSystemService(WindowManager.class);
        LinearLayout pill = new LinearLayout(this); pill.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable shape = new GradientDrawable(); shape.setColor(AppTheme.SURFACE);
        shape.setCornerRadius(dp(24)); shape.setStroke(dp(1), AppTheme.STROKE);
        pill.setBackground(shape); pill.setPadding(dp(16), dp(5), dp(5), dp(5));
        clock = new TextView(this); clock.setTextColor(AppTheme.INK); clock.setTextSize(15);
        clock.setTypeface(getResources().getFont(R.font.matter_semibold));
        clock.setGravity(Gravity.CENTER_VERTICAL);
        clock.setContentDescription(getString(R.string.op_bg_open));
        ImageView stop = new ImageView(this); stop.setImageResource(R.drawable.ic_dock_stop);
        stop.setImageTintList(ColorStateList.valueOf(AppTheme.ON));
        GradientDrawable circle = new GradientDrawable(); circle.setColor(AppTheme.ACCENT); circle.setCornerRadius(dp(19));
        stop.setBackground(circle); stop.setContentDescription(getString(R.string.op_bg_stop));
        pill.addView(clock, new LinearLayout.LayoutParams(-2, dp(38)));
        LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(dp(38), dp(38)); stopParams.leftMargin = dp(12);
        pill.addView(stop, stopParams);
        drag(clock, () -> startActivity(getPackageManager().getLaunchIntentForPackage(getPackageName())));
        drag(stop, () -> { Host owner = host; if (owner != null) owner.stop(); });
        place = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        place.gravity = Gravity.TOP | Gravity.END;
        place.x = store(this).getInt("x", dp(12)); place.y = store(this).getInt("y", dp(120));
        try { windows.addView(pill, place); bubble = pill; }
        catch (RuntimeException denied) { clock = null; }
    }
    private void hideBubble() {
        if (bubble == null) return;
        try { windows.removeView(bubble); } catch (RuntimeException ignored) { }
        bubble = null; clock = null;
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void drag(View target, Runnable tap) {
        float[] down = new float[2]; int[] origin = new int[2]; boolean[] moved = {false};
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        target.setOnClickListener(v -> tap.run());
        target.setOnTouchListener((v, event) -> {
            if (bubble == null) return true;
            float dx = event.getRawX() - down[0], dy = event.getRawY() - down[1];
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = event.getRawX(); down[1] = event.getRawY();
                    origin[0] = place.x; origin[1] = place.y; moved[0] = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!moved[0] && Math.hypot(dx, dy) < slop) break;
                    moved[0] = true;
                    place.x = Math.max(0, origin[0] - Math.round(dx)); place.y = Math.max(0, origin[1] + Math.round(dy));
                    windows.updateViewLayout(bubble, place);
                    break;
                case MotionEvent.ACTION_UP:
                    if (moved[0]) store(this).edit().putInt("x", place.x).putInt("y", place.y).apply();
                    else v.performClick();
                    break;
            }
            return true;
        });
    }
    private static String time(long ms) {
        long seconds = ms / 1000;
        return String.format(java.util.Locale.US, "%02d:%02d", seconds / 60, seconds % 60);
    }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
