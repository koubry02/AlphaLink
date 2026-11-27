package com.instanttransfer.phone;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Design tokens and small building blocks from the AlphaLink design proposal. */
public final class Ui {
    private Ui() {}

    // Colour
    public static final int BLACK = 0xFF000000;
    public static final int SURFACE = 0xFF1B1C1E;
    public static final int SURFACE_2 = 0xFF2B2C2F;
    public static final int LINE = 0xFF3A3B3E;
    public static final int TEXT = 0xFFF1F1F1;
    public static final int SECONDARY = 0xFF9AA0A6;
    public static final int MARKER = 0xFFF0AD1C;
    public static final int ON_MARKER = 0xFF1A1300;
    public static final int ALERT = 0xFFFF6A5C;
    public static final int OK = 0xFF4FD16A;

    public static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static TextView text(Context c, float sp, int color, boolean medium) {
        TextView t = new TextView(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(medium ? MEDIUM : REGULAR);
        t.setFontFeatureSettings("tnum"); // tabular figures: counters don't jitter
        t.setIncludeFontPadding(false);
        return t;
    }

    public static TextView title(Context c, String s) {
        TextView t = text(c, 30, TEXT, true);
        t.setText(s);
        t.setLineSpacing(0, 1.1f);
        return t;
    }

    public static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    public static GradientDrawable outline(int fill, int stroke, int strokePx, float radiusPx) {
        GradientDrawable d = round(fill, radiusPx);
        d.setStroke(strokePx, stroke);
        return d;
    }

    private static void press(View v, android.graphics.drawable.Drawable bg, int rippleColor) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), bg, null));
    }

    /** The one primary action: marker yellow pill, 52 dp tall. */
    public static TextView primary(Context c, String label) {
        TextView b = text(c, 16, ON_MARKER, true);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 52));
        b.setPadding(dp(c, 22), 0, dp(c, 22), 0);
        press(b, round(MARKER, dp(c, 26)), 0x33000000);
        b.setClickable(true);
        return b;
    }

    public static void setPrimaryEnabled(TextView b, boolean on) {
        Context c = b.getContext();
        b.setEnabled(on);
        b.setTextColor(on ? ON_MARKER : SECONDARY);
        press(b, round(on ? MARKER : SURFACE, dp(c, 26)), on ? 0x33000000 : 0x22FFFFFF);
    }

    /** Secondary full-width button on a dark surface. */
    public static TextView ghost(Context c, String label) {
        TextView b = text(c, 16, TEXT, true);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 52));
        b.setPadding(dp(c, 22), 0, dp(c, 22), 0);
        press(b, round(SURFACE, dp(c, 26)), 0x22FFFFFF);
        b.setClickable(true);
        return b;
    }

    /** Outlined chip, used for the format switch next to the primary action. */
    public static TextView chip(Context c, String label) {
        TextView b = text(c, 14, TEXT, true);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 52));
        b.setPadding(dp(c, 18), 0, dp(c, 18), 0);
        press(b, outline(SURFACE, LINE, dp(c, 1), dp(c, 26)), 0x22FFFFFF);
        b.setClickable(true);
        return b;
    }

    /** Text-only action (Cancel, Select all new, Open settings). At least 48 dp tall. */
    public static TextView link(Context c, String label, int color) {
        TextView b = text(c, 14, color, true);
        b.setText(label);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setMinHeight(dp(c, 48));
        press(b, round(0x00000000, dp(c, 8)), 0x22FFFFFF);
        b.setClickable(true);
        return b;
    }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    public static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    public static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    /** Small round status dot. */
    public static class Dot extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        public Dot(Context c, int color) {
            super(c);
            p.setColor(color);
        }

        public void setColor(int color) {
            p.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float r = Math.min(getWidth(), getHeight()) / 2f;
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, r, p);
        }
    }

    /** Thin progress bar. progress < 0 means indeterminate (animated). */
    public static class Bar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float progress = -1;
        private long start = System.currentTimeMillis();

        public Bar(Context c) {
            super(c);
            track.setColor(SURFACE_2);
            fill.setColor(MARKER);
        }

        public void setProgress(float p) {
            progress = p;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            c.drawRoundRect(0, 0, w, h, r, r, track);
            if (progress >= 0) {
                c.drawRoundRect(0, 0, Math.max(h, w * Math.min(1, progress)), h, r, r, fill);
            } else {
                float t = ((System.currentTimeMillis() - start) % 1400) / 1400f;
                float seg = w * 0.34f;
                float x = -seg + (w + seg) * t;
                c.drawRoundRect(Math.max(0, x), 0, Math.min(w, x + seg), h, r, r, fill);
                postInvalidateOnAnimation();
            }
        }
    }

    /** One UI-style switch drawn in the AlphaLink palette. */
    public static class Switch extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean on;

        public Switch(Context c, boolean on) {
            super(c);
            this.on = on;
        }

        public boolean isOn() {
            return on;
        }

        public void setOn(boolean v) {
            on = v;
            invalidate();
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(dp(getContext(), 44), dp(getContext(), 26));
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            p.setColor(on ? MARKER : LINE);
            c.drawRoundRect(0, 0, w, h, r, r, p);
            p.setColor(on ? ON_MARKER : SECONDARY);
            float knob = r - dp(getContext(), 4);
            c.drawCircle(on ? w - r : r, r, knob, p);
        }
    }

    public static int alpha(int color, float a) {
        return Color.argb(Math.round(255 * a), Color.red(color), Color.green(color), Color.blue(color));
    }
}
