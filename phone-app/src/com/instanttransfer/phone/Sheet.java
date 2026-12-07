package com.instanttransfer.phone;

import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * A bottom sheet over what you were doing: a handle, a title with an optional action on the
 * right, a scrolling body and an optional pinned button. Quick choices live here instead of on
 * full pages, and apply as you make them.
 */
class Sheet {
    static final int BG = 0xFF141517;

    final Context c;
    final Dialog d;
    final LinearLayout body;
    private final LinearLayout footer, card;
    private final ScrollView scroll;

    Sheet(Context c) {
        this.c = c;
        d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        FrameLayout outer = new FrameLayout(c) {
            // drag down from the top of the list (or the handle) to put the sheet away, as the handle suggests
            private float y0, x0;
            private boolean dragging;
            private android.view.VelocityTracker vt;

            @Override
            public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        y0 = e.getRawY(); x0 = e.getRawX(); dragging = false;
                        vt = android.view.VelocityTracker.obtain();
                        vt.addMovement(e);
                        return false;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (vt != null) vt.addMovement(e);
                        float dy = e.getRawY() - y0, dx = Math.abs(e.getRawX() - x0);
                        int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                        if (dy > slop && dy > 2 * dx && scroll.getScrollY() == 0) { dragging = true; return true; }
                        return false;
                    default:
                        return false;
                }
            }

            @Override
            public boolean onTouchEvent(android.view.MotionEvent e) {
                int act = e.getActionMasked();
                if (act == android.view.MotionEvent.ACTION_DOWN) { // a press on the title, a note or the handle
                    y0 = e.getRawY(); x0 = e.getRawX(); dragging = false;
                    if (vt != null) vt.recycle();
                    vt = android.view.VelocityTracker.obtain();
                    vt.addMovement(e);
                    return true;
                }
                if (vt != null) vt.addMovement(e);
                float dy = Math.max(0, e.getRawY() - y0);
                if (!dragging) {
                    int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    if (act == android.view.MotionEvent.ACTION_MOVE && dy > slop && dy > 2 * Math.abs(e.getRawX() - x0)) dragging = true;
                    else return true;
                }
                switch (act) {
                    case android.view.MotionEvent.ACTION_MOVE:
                        card.setTranslationY(dy);
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        dragging = false;
                        float v = 0;
                        if (vt != null) { vt.computeCurrentVelocity(1000); v = vt.getYVelocity(); vt.recycle(); vt = null; }
                        boolean away = e.getActionMasked() == android.view.MotionEvent.ACTION_UP
                                && (dy > card.getHeight() / 4f || v > dp(1000));
                        if (away) {
                            card.animate().translationY(card.getHeight()).setDuration(160).withEndAction(new Runnable() {
                                public void run() { d.dismiss(); }
                            }).start();
                        } else {
                            card.animate().translationY(0).setDuration(160).start();
                        }
                        return true;
                }
                return true;
            }
        };
        card = Ui.column(c);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(BG);
        float r = dp(28);
        bg.setCornerRadii(new float[] { r, r, r, r, 0, 0, 0, 0 });
        card.setBackground(bg);
        View handle = new View(c);
        handle.setBackground(Ui.round(0xFF4A4C50, dp(2)));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(36), dp(4));
        hl.gravity = Gravity.CENTER_HORIZONTAL;
        hl.topMargin = dp(10);
        hl.bottomMargin = dp(6);
        card.addView(handle, hl);
        scroll = new ScrollView(c);
        body = Ui.column(c);
        body.setPadding(dp(20), dp(4), dp(20), dp(8));
        scroll.addView(body);
        card.addView(scroll, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP, 1));
        footer = Ui.column(c);
        footer.setPadding(dp(20), dp(8), dp(20), dp(20));
        footer.setVisibility(View.GONE);
        card.addView(footer, Ui.lp(Ui.MATCH, Ui.WRAP));
        outer.addView(card, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM));
        card.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                v.setPadding(0, 0, 0, in.getSystemWindowInsetBottom());
                return in;
            }
        });
        d.setContentView(outer);
        Window w = d.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(0));
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setGravity(Gravity.BOTTOM);
        w.setDimAmount(0.55f);
        w.getAttributes().windowAnimations = android.R.style.Animation_InputMethod; // slides up
        d.setCanceledOnTouchOutside(true);
        // never taller than most of the screen; the body scrolls
        final int max = c.getResources().getDisplayMetrics().heightPixels * 85 / 100;
        card.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int l, int t, int r2, int b, int ol, int ot, int or, int ob) {
                if (b - t > max) {
                    LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) scroll.getLayoutParams();
                    if (lp.height != max - footer.getHeight() - dp(24)) {
                        lp.height = max - footer.getHeight() - dp(24);
                        lp.weight = 0;
                        scroll.setLayoutParams(lp);
                    }
                }
            }
        });
    }

    int dp(float v) { return Ui.dp(c, v); }

    void show() { card.setTranslationY(0); d.show(); }

    /** Shows it and returns its window, for the screen capture. */
    Dialog showing() { show(); return d; }

    void dismiss() { d.dismiss(); }

    void onDismiss(final Runnable r) {
        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface di) { r.run(); }
        });
    }

    /** The sheet's title, with a text action on the right (null for none). */
    TextView title(String text, String action, final Runnable r) {
        LinearLayout row = Ui.row(c);
        TextView t = Ui.text(c, 20, Ui.TEXT, true);
        t.setText(text);
        row.addView(t, Ui.weight(1));
        TextView act = null;
        if (action != null) {
            act = Ui.link(c, action, Ui.MARKER);
            act.setPadding(dp(12), 0, dp(4), 0);
            act.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
            row.addView(act);
        }
        body.addView(row, Ui.lp(Ui.MATCH, dp(52)));
        return act;
    }

    /** A small grey heading over a group. */
    void heading(String text) {
        TextView h = Ui.text(c, 13, Ui.SECONDARY, true);
        h.setText(text);
        h.setPadding(0, dp(16), 0, dp(8));
        body.addView(h);
    }

    /** A line of secondary text. */
    TextView note(String text) {
        TextView t = Ui.text(c, 13, Ui.SECONDARY, false);
        t.setText(text);
        t.setLineSpacing(0, 1.3f);
        t.setPadding(0, dp(8), 0, dp(4));
        body.addView(t);
        return t;
    }

    /** Empties the sheet, to fill it again in place. */
    void clear() {
        body.removeAllViews();
        footer.removeAllViews();
        footer.setVisibility(View.GONE);
    }

    void add(View v) {
        body.addView(v, Ui.lp(Ui.MATCH, Ui.WRAP));
    }

    Ui.Flow chips() {
        Ui.Flow f = new Ui.Flow(c, 8);
        body.addView(f, Ui.lp(Ui.MATCH, Ui.WRAP));
        return f;
    }

    /** A row with a label, a line under it and a switch. */
    View toggle(String label, String sub, boolean on, final Page.Flip f) {
        LinearLayout row = Ui.row(c);
        row.setMinimumHeight(dp(56));
        row.setPadding(0, dp(8), 0, dp(8));
        LinearLayout texts = Ui.column(c);
        TextView l = Ui.text(c, 15.5f, Ui.TEXT, false);
        l.setText(label);
        texts.addView(l);
        if (sub != null) {
            TextView s = Ui.text(c, 12.5f, Ui.SECONDARY, false);
            s.setText(sub);
            s.setPadding(0, dp(3), dp(8), 0);
            texts.addView(s);
        }
        row.addView(texts, Ui.weight(1));
        final Ui.Switch sw = new Ui.Switch(c, on);
        row.addView(sw);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sw.setOn(!sw.isOn()); f.set(sw.isOn()); }
        });
        row.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, Ui.round(0xFFFFFFFF, dp(14))));
        Ui.switchRow(row, sw);
        Ui.haptic(row);
        add(row);
        return row;
    }

    /** A tappable row with an icon, a label, an optional line and an arrow. */
    LinearLayout action(String icon, String label, String sub, int color, final Runnable r) {
        LinearLayout row = Ui.row(c);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(4), dp(8), dp(4), dp(8));
        row.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, Ui.round(0xFFFFFFFF, dp(14))));
        if (icon != null) {
            View i = new View(c);
            i.setBackground(new Icon(icon, color));
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(22), dp(22));
            il.rightMargin = dp(16);
            row.addView(i, il);
        }
        LinearLayout texts = Ui.column(c);
        TextView l = Ui.text(c, 15.5f, color, false);
        l.setText(label);
        texts.addView(l);
        if (sub != null) {
            TextView s = Ui.text(c, 12.5f, Ui.SECONDARY, false);
            s.setText(sub);
            s.setLineSpacing(0, 1.2f);
            s.setPadding(0, dp(3), dp(8), 0);
            texts.addView(s);
        }
        row.addView(texts, Ui.weight(1));
        row.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        Ui.haptic(row);
        add(row);
        return row;
    }

    /** The pinned main button. */
    TextView primary(String label, final Runnable r) {
        TextView b = Ui.primary(c, label);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        footer.addView(b, Ui.lp(Ui.MATCH, Ui.WRAP));
        footer.setVisibility(View.VISIBLE);
        return b;
    }

    /** A second, quieter pinned button under the main one. */
    TextView secondary(String label, final Runnable r) {
        TextView b = Ui.ghost(c, label);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        LinearLayout.LayoutParams lp = Ui.lp(Ui.MATCH, Ui.WRAP);
        if (footer.getChildCount() > 0) lp.topMargin = dp(10);
        footer.addView(b, lp);
        footer.setVisibility(View.VISIBLE);
        return b;
    }
}
