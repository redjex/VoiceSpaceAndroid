package com.voicespace.app;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

final class EntryNavigation {
    interface Navigate { void to(int step); }

    static void dots(LinearLayout row, int current, Navigate navigate) {
        Context context = row.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int size = Math.round(8 * density), margin = Math.round(3.5f * density);
        int edge = Math.round(12.5f * density), vertical = Math.round(8.5f * density);
        row.removeAllViews();
        for (int i = 0; i < 3; i++) {
            final int step = i;
            FrameLayout target = new FrameLayout(context);
            int left = margin + (i == 0 ? edge : 0), right = margin + (i == 2 ? edge : 0);
            target.setPadding(left, vertical, right, vertical);
            View dot = new View(context);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(i == current ? 0xFFFFFFFF : 0xFF969797);
            dot.setBackground(circle);
            target.addView(dot, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
            target.setContentDescription(context.getString(R.string.entry_step, i + 1, 3));
            target.setSelected(i == current);
            target.setFocusable(true);
            target.setOnClickListener(v -> navigate.to(step));
            row.addView(target, new LinearLayout.LayoutParams(-2, -2));
        }
    }

    static final class SwipeRoot extends FrameLayout {
        private final Runnable back;
        private final int slop, distance;
        private float x, y;
        private boolean tracking;

        SwipeRoot(Context context, Runnable back) {
            super(context);
            this.back = back;
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
            distance = Math.round(72 * context.getResources().getDisplayMetrics().density);
        }

        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            float dx = e.getX() - x, dy = Math.abs(e.getY() - y);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x = e.getX(); y = e.getY(); tracking = true;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if ((dy > slop && dy > Math.abs(dx)) || dx < -slop) tracking = false;
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                    tracking = false;
                    break;
                case MotionEvent.ACTION_UP:
                    if (tracking && dx >= distance && dx > 2 * dy) {
                        tracking = false;
                        MotionEvent cancel = MotionEvent.obtain(e);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                        back.run();
                        return true;
                    }
                    tracking = false;
                    break;
            }
            return super.dispatchTouchEvent(e);
        }
    }
}
