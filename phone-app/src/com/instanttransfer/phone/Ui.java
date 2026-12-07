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

    // Colour. Everything follows the theme (dark or light, set by init). The photo viewer and the
    // editor use Ui.D: a quieter canvas around the photo and frosted controls floating over it.
    public static boolean light;
    public static int BLACK = 0xFF000000;      // the page background: black, or white in light
    public static int SURFACE = 0xFF1B1C1E;
    public static int SURFACE_2 = 0xFF2B2C2F;
    public static int LINE = 0xFF3A3B3E;
    public static int TEXT = 0xFFF1F1F1;
    public static int SECONDARY = 0xFF9AA0A6;
    public static int MARKER = 0xFFF0AD1C;     // yellow for text, icons and marks: darker amber in light
    public static int ALERT = 0xFFFF6A5C;
    public static int ON_ALERT = 0xFF1A0503;
    public static int OK = 0xFF4FD16A;
    public static int SHEET = 0xFF141517;      // bottom sheets
    public static int FLOAT = 0xFF141517;      // floating bars and cards over the library
    public static int HANDLE = 0xFF4A4C50;
    public static int HINT = 0xFF6B7075;
    public static int DIVIDER = 0xFF2A2B2E;
    public static int RIPPLE = 0x22FFFFFF;
    public static int INVERSE = 0xFFE9EAEC, ON_INVERSE = 0xFF1A1B1D, INVERSE_ACCENT = 0xFF8A5A00; // the snack
    /** The yellow of filled buttons, switches and marks on photos: the same in both themes. */
    public static final int MARKER_FILL = 0xFFF0AD1C;
    public static final int ON_MARKER = 0xFF1A1300;

    /** Store value for the theme: null follows the phone, else "dark" or "light". */
    public static boolean wantsLight(Context c, String setting) {
        if ("light".equals(setting)) return true;
        if ("dark".equals(setting)) return false;
        return (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_NO;
    }

    public static void init(boolean useLight) {
        light = useLight;
        D.init(useLight);
        if (useLight) {
            BLACK = 0xFFFFFFFF; SURFACE = 0xFFF0F2F4; SURFACE_2 = 0xFFE2E5E9; LINE = 0xFFC6CACF;
            TEXT = 0xFF1B1C1E; SECONDARY = 0xFF5F6368; MARKER = 0xFF8A5A00;
            ALERT = 0xFFC5221F; ON_ALERT = 0xFFFFFFFF; OK = 0xFF188038;
            SHEET = 0xFFFFFFFF; FLOAT = 0xFFE9ECEF; HANDLE = 0xFFC6CACF; HINT = 0xFF80868B; DIVIDER = 0xFFE2E5E9;
            RIPPLE = 0x1F000000; INVERSE = 0xFF2F3033; ON_INVERSE = 0xFFF1F1F1; INVERSE_ACCENT = MARKER_FILL;
        } else {
            BLACK = 0xFF000000; SURFACE = 0xFF1B1C1E; SURFACE_2 = 0xFF2B2C2F; LINE = 0xFF3A3B3E;
            TEXT = 0xFFF1F1F1; SECONDARY = 0xFF9AA0A6; MARKER = 0xFFF0AD1C;
            ALERT = 0xFFFF6A5C; ON_ALERT = 0xFF1A0503; OK = 0xFF4FD16A;
            SHEET = 0xFF141517; FLOAT = 0xFF141517; HANDLE = 0xFF4A4C50; HINT = 0xFF6B7075; DIVIDER = 0xFF2A2B2E;
            RIPPLE = 0x22FFFFFF; INVERSE = 0xFFE9EAEC; ON_INVERSE = 0xFF1A1B1D; INVERSE_ACCENT = 0xFF8A5A00;
        }
    }

    /** One colour for the dark theme, another for light. */
    public static int dl(int dark, int light) {
        return Ui.light ? light : dark;
    }

    /** Status and navigation bar icons: dark on the light theme, light on the dark. */
    public static void bars(android.view.Window w, boolean lightBars) {
        try {
            android.view.WindowInsetsController ic = w.getInsetsController();
            int both = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (ic != null) ic.setSystemBarsAppearance(lightBars ? both : 0, both);
        } catch (Throwable ignored) {}
    }

    /**
     * The photo viewer and editor. A canvas a step off the page colour so the photo's own edges
     * show, frosted controls floating over it (GLASS), and a deck for the editor's tools (PANEL).
     * Set by init with the rest; the viewer drops to black when its bars are hidden.
     */
    public static final class D {
        private D() {}
        public static int BLACK = 0xFF000000;     // the canvas around the photo
        public static int SURFACE = 0xFF1F2023;
        public static int SURFACE_2 = 0xFF2B2C30;
        public static int LINE = 0xFF3A3B3F;
        public static int TEXT = 0xFFF1F1F1;
        public static int SECONDARY = 0xFF9AA0A6;
        public static int MARKER = 0xFFF0AD1C;    // text and icons; fills use MARKER_FILL
        public static final int ON_MARKER = 0xFF1A1300;
        public static final int ERASE_STROKE = 0x66FF4A3A; // what Erase is painted over, until it's filled in
        public static int ALERT = 0xFFFF6A5C;
        public static int OK = 0xFF4FD16A;
        public static int GLASS = 0xD91C1D20;     // floating controls over the photo
        public static int GLASS_LINE = 0x1FFFFFFF;
        public static int PANEL = 0xFF121315;     // the editor's tool deck
        public static int TRACK = 0xFF34363A;     // slider tracks

        static void init(boolean light) {
            if (light) {
                BLACK = 0xFFEEF0F3; SURFACE = 0xFFFFFFFF; SURFACE_2 = 0xFFE6E8EC; LINE = 0xFFD3D6DB;
                TEXT = 0xFF17181A; SECONDARY = 0xFF5F6368; MARKER = 0xFF8A5A00; ALERT = 0xFFC5221F; OK = 0xFF188038;
                GLASS = 0xE6FFFFFF; GLASS_LINE = 0x14000000; PANEL = 0xFFFFFFFF; TRACK = 0xFFDDE0E4;
            } else {
                BLACK = 0xFF000000; SURFACE = 0xFF1F2023; SURFACE_2 = 0xFF2B2C30; LINE = 0xFF3A3B3F;
                TEXT = 0xFFF1F1F1; SECONDARY = 0xFF9AA0A6; MARKER = 0xFFF0AD1C; ALERT = 0xFFFF6A5C; OK = 0xFF4FD16A;
                GLASS = 0xD91C1D20; GLASS_LINE = 0x1FFFFFFF; PANEL = 0xFF121315; TRACK = 0xFF34363A;
            }
        }

        public static TextView ghost(Context c, String label) {
            TextView b = Ui.ghost(c, label);
            b.setTextColor(TEXT);
            press(b, round(SURFACE_2, dp(c, 26)), alpha(TEXT, 0.12f));
            return b;
        }

        public static TextView chip(Context c, String label) {
            TextView b = Ui.chip(c, label);
            b.setTextColor(TEXT);
            press(b, round(SURFACE_2, dp(c, 26)), alpha(TEXT, 0.12f));
            return b;
        }

        /** A pill chip lit in yellow when on (aspect ratios, groups, choices). */
        public static TextView pill(Context c, String label, boolean on) {
            TextView b = text(c, 13.5f, on ? ON_MARKER : TEXT, true);
            b.setText(label);
            b.setGravity(Gravity.CENTER);
            b.setMaxLines(1);
            b.setMinHeight(dp(c, 40));
            b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
            b.setSelected(on);
            press(b, round(on ? MARKER_FILL : SURFACE_2, dp(c, 20)), on ? 0x33000000 : alpha(TEXT, 0.12f));
            b.setClickable(true);
            return b;
        }

        /** Frosted, rounded and lifted: controls that float over the photo. */
        public static GradientDrawable glass(Context c, float radiusPx) {
            GradientDrawable g = round(GLASS, radiusPx);
            g.setStroke(Math.max(1, dp(c, 0.75f)), GLASS_LINE);
            return g;
        }

        /** Gives a floating control its glass and a soft shadow. */
        public static void floating(View v, float radiusPx) {
            Context c = v.getContext();
            v.setBackground(glass(c, radiusPx));
            v.setElevation(dp(c, light ? 6 : 2));
            v.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        }

        /** An icon button in its own frosted circle, for over the photo. */
        public static View roundButton(Context c, String icon, String desc) {
            android.widget.FrameLayout f = new android.widget.FrameLayout(c);
            floating(f, dp(c, 22));
            View b = iconButton(c, icon, TEXT, desc);
            f.addView(b, new android.widget.FrameLayout.LayoutParams(MATCH, MATCH));
            f.setContentDescription(null);
            return f;
        }
    }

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
        haptic(v);
    }

    private static final View.OnTouchListener TAP = new View.OnTouchListener() {
        public boolean onTouch(View v, android.view.MotionEvent e) {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP && v.isPressed() && v.isEnabled() && v.hasOnClickListeners())
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            return false; // the click still happens as usual
        }
    };

    /** A short tap of the phone's vibration when this is pressed, like the system's own buttons. */
    public static void haptic(View v) {
        v.setOnTouchListener(TAP);
    }

    /** The one primary action: marker yellow pill, 52 dp tall. */
    public static TextView primary(Context c, String label) {
        TextView b = text(c, 16, ON_MARKER, true);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 52));
        b.setPadding(dp(c, 22), 0, dp(c, 22), 0);
        press(b, round(MARKER_FILL, dp(c, 26)), 0x33000000);
        b.setClickable(true);
        return b;
    }

    public static void setPrimaryEnabled(TextView b, boolean on) {
        Context c = b.getContext();
        b.setEnabled(on);
        b.setTextColor(on ? ON_MARKER : SECONDARY);
        press(b, round(on ? MARKER_FILL : SURFACE, dp(c, 26)), on ? 0x33000000 : RIPPLE);
    }

    /** Secondary full-width button on a dark surface. */
    public static TextView ghost(Context c, String label) {
        TextView b = text(c, 16, TEXT, true);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 52));
        b.setPadding(dp(c, 22), 0, dp(c, 22), 0);
        press(b, round(SURFACE, dp(c, 26)), RIPPLE);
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
        press(b, outline(SURFACE, LINE, dp(c, 1), dp(c, 26)), RIPPLE);
        b.setClickable(true);
        return b;
    }

    /** Text-only action (Cancel, Select all new, Open settings). At least 48 dp tall. */
    public static TextView link(Context c, String label, int color) {
        TextView b = text(c, 14, color, true);
        b.setText(label);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setMinHeight(dp(c, 48));
        press(b, round(0x00000000, dp(c, 8)), alpha(color, 0.14f));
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
            fill.setColor(MARKER_FILL);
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
            p.setColor(on ? MARKER_FILL : LINE);
            c.drawRoundRect(0, 0, w, h, r, r, p);
            p.setColor(on ? ON_MARKER : SECONDARY);
            float knob = r - dp(getContext(), 4);
            c.drawCircle(on ? w - r : r, r, knob, p);
        }
    }

    // ---------------------------------------------------------------- redesign building blocks

    /** A round 48 dp button holding one icon; desc is read out by TalkBack and shown on S Pen hover. */
    public static View iconButton(Context c, String icon, int color, String desc) {
        View v = new View(c);
        Icon ic = new Icon(icon, color);
        int pad = dp(c, 13);
        android.graphics.drawable.InsetDrawable in = new android.graphics.drawable.InsetDrawable(ic, pad);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(alpha(color, 0.14f)), in, round(0xFFFFFFFF, dp(c, 24))));
        v.setContentDescription(desc);
        v.setTooltipText(desc);
        haptic(v);
        v.setClickable(true);
        v.setFocusable(true);
        v.setMinimumWidth(dp(c, 48));
        v.setMinimumHeight(dp(c, 48));
        return v;
    }

    /** A row holding a Switch: TalkBack reads it as a switch, on or off. */
    public static void switchRow(View row, final Switch sw) {
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Switch");
                info.setCheckable(true);
                info.setChecked(sw.isOn());
            }
        });
    }

    /** A filter chip, 40 dp tall: white when on, outlined when off. */
    public static TextView toggleChip(Context c, String label, boolean on) {
        TextView b = text(c, 14, on ? BLACK : TEXT, on);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setMinHeight(dp(c, 40));
        b.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        setChipOn(b, on);
        b.setClickable(true);
        return b;
    }

    public static void setChipOn(TextView b, boolean on) {
        Context c = b.getContext();
        b.setTextColor(on ? BLACK : TEXT);
        b.setTypeface(on ? MEDIUM : REGULAR);
        b.setSelected(on); // read out as selected
        press(b, on ? round(TEXT, dp(c, 18)) : outline(0x00000000, LINE, dp(c, 1), dp(c, 18)), on ? alpha(BLACK, 0.2f) : RIPPLE);
    }

    /** An icon over a short label, for bottom bars (48 dp wide at least). */
    public static LinearLayout barAction(Context c, String icon, String label, int color) {
        LinearLayout l = column(c);
        l.setGravity(Gravity.CENTER);
        l.setMinimumWidth(dp(c, 56));
        l.setMinimumHeight(dp(c, 56));
        l.setPadding(dp(c, 6), dp(c, 6), dp(c, 6), dp(c, 6));
        View i = new View(c);
        i.setBackground(new Icon(icon, color));
        l.addView(i, new LinearLayout.LayoutParams(dp(c, 24), dp(c, 24)));
        TextView t = text(c, 12, color, true);
        t.setText(label);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER_HORIZONTAL); // the label spans the width: centre it under the icon
        t.setPadding(0, dp(c, 5), 0, 0);
        l.addView(t);
        press(l, round(0x00000000, dp(c, 16)), alpha(color, 0.14f));
        l.setClickable(true);
        l.setContentDescription(label);
        return l;
    }

    /** Lays children out left to right and wraps to new lines: chips. */
    public static class Flow extends ViewGroup {
        private final int gap;

        public Flow(Context c, float gapDp) {
            super(c);
            gap = dp(c, gapDp);
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            int max = MeasureSpec.getSize(ws) - getPaddingLeft() - getPaddingRight();
            int x = 0, y = 0, line = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                v.measure(MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                if (x > 0 && x + v.getMeasuredWidth() > max) { x = 0; y += line + gap; line = 0; }
                x += v.getMeasuredWidth() + gap;
                line = Math.max(line, v.getMeasuredHeight());
            }
            setMeasuredDimension(MeasureSpec.getSize(ws), y + line + getPaddingTop() + getPaddingBottom());
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int max = r - l - getPaddingLeft() - getPaddingRight();
            int x = 0, y = 0, line = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                if (x > 0 && x + v.getMeasuredWidth() > max) { x = 0; y += line + gap; line = 0; }
                v.layout(getPaddingLeft() + x, getPaddingTop() + y, getPaddingLeft() + x + v.getMeasuredWidth(), getPaddingTop() + y + v.getMeasuredHeight());
                x += v.getMeasuredWidth() + gap;
                line = Math.max(line, v.getMeasuredHeight());
            }
        }
    }

    /** Segmented control: one of a few, the chosen one filled. */
    public interface Picked { void picked(int which); }

    public static LinearLayout segments(final Context c, final String[] labels, int chosen, final Picked p) {
        final LinearLayout seg = row(c);
        seg.setBackground(round(SURFACE_2, dp(c, 22)));
        seg.setPadding(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        for (int i = 0; i < labels.length; i++) {
            final int k = i;
            final TextView t = text(c, 13.5f, i == chosen ? TEXT : SECONDARY, i == chosen);
            t.setText(labels[i]);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setMinHeight(dp(c, 40));
            t.setBackground(i == chosen ? round(LINE, dp(c, 20)) : null);
            t.setSelected(i == chosen);
            haptic(t);
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    for (int j = 0; j < seg.getChildCount(); j++) {
                        TextView o = (TextView) seg.getChildAt(j);
                        o.setBackground(j == k ? round(LINE, dp(c, 20)) : null);
                        o.setTextColor(j == k ? TEXT : SECONDARY);
                        o.setTypeface(j == k ? MEDIUM : REGULAR);
                        o.setSelected(j == k);
                    }
                    p.picked(k);
                }
            });
            seg.addView(t, weight(1));
        }
        return seg;
    }

    public static int alpha(int color, float a) {
        return Color.argb(Math.round(255 * a), Color.red(color), Color.green(color), Color.blue(color));
    }

    /**
     * Chips that wrap onto as many lines as they need, never scrolling: each full line is
     * stretched to the width, so the chips are even and easy to hit. A short last line keeps
     * its chips' own widths unless they'd only grow a little.
     */
    static final class Chips extends android.view.ViewGroup {
        private final int gap;
        private int[] xs = new int[0], ys = new int[0], ws = new int[0], hs = new int[0];

        Chips(android.content.Context c, int gap) { super(c); this.gap = gap; }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int width = MeasureSpec.getSize(wSpec) - getPaddingLeft() - getPaddingRight();
            int n = getChildCount();
            xs = new int[n]; ys = new int[n]; ws = new int[n]; hs = new int[n];
            int y = getPaddingTop(), i = 0;
            while (i < n) {
                // one line: as many as fit
                int start = i, used = 0, lineH = 0;
                while (i < n) {
                    View v = getChildAt(i);
                    if (v.getVisibility() == GONE) { i++; continue; }
                    v.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                    int w = Math.min(width, v.getMeasuredWidth());
                    if (i > start && used + gap + w > width) break;
                    used += (i > start ? gap : 0) + w;
                    lineH = Math.max(lineH, v.getMeasuredHeight());
                    i++;
                }
                int count = 0;
                for (int k = start; k < i; k++) if (getChildAt(k).getVisibility() != GONE) count++;
                int extra = width - used;
                boolean last = i >= n;
                int add = count == 0 ? 0 : extra / count;
                if (last && count > 0 && !(start > 0 && count >= 2)) { // a lone short line only grows a little; a wrapped last line fills like the rest
                    int natural = (used - gap * (count - 1)) / count;
                    if (add > natural * 0.6f) add = 0;
                }
                int x = getPaddingLeft();
                for (int k = start; k < i; k++) {
                    View v = getChildAt(k);
                    if (v.getVisibility() == GONE) continue;
                    int w = Math.min(width, v.getMeasuredWidth()) + add;
                    v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(lineH, MeasureSpec.EXACTLY));
                    xs[k] = x; ys[k] = y; ws[k] = w; hs[k] = lineH;
                    x += w + gap;
                }
                y += lineH + (i < n ? gap : 0);
            }
            setMeasuredDimension(MeasureSpec.getSize(wSpec), y + getPaddingBottom());
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            for (int k = 0; k < getChildCount() && k < xs.length; k++) {
                View v = getChildAt(k);
                if (v.getVisibility() == GONE) continue;
                v.layout(xs[k], ys[k], xs[k] + ws[k], ys[k] + hs[k]);
            }
        }
    }
}
