package com.instanttransfer.phone;

import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.ColorDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * A full-screen page in AlphaLink's look: back arrow, big title, rounded groups of rows on black,
 * and an optional action pinned at the bottom in the thumb zone. Settings, More, Cameras, Filter,
 * Sort and the rest are all pages, never system menus.
 */
class Page {
    protected final MainActivity a;
    protected final Dialog d;
    protected final LinearLayout list;
    private final LinearLayout footer;
    final LinearLayout root;
    protected String title;
    private String subtitle;

    Page(MainActivity activity, String title) {
        a = activity;
        this.title = title;
        // the phone's status bar stays (time, battery); the page draws under it and pads itself
        d = new Dialog(a, Ui.light ? android.R.style.Theme_DeviceDefault_Light_NoActionBar : android.R.style.Theme_DeviceDefault_NoActionBar);
        android.view.Window w = d.getWindow();
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(0);
        w.setNavigationBarColor(0);
        w.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        root = Ui.column(a);
        root.setBackgroundColor(Ui.BLACK);
        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        list = Ui.column(a);
        list.setPadding(dp(14), 0, dp(14), dp(28));
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        footer = Ui.column(a);
        footer.setPadding(dp(16), dp(10), dp(16), dp(16));
        footer.setVisibility(View.GONE);
        root.addView(footer, Ui.lp(Ui.MATCH, Ui.WRAP));
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
                return in;
            }
        });
        d.setContentView(root);
    }

    /**
     * Renders this page to an image without showing it, for the design-review capture. Lays the
     * page out at the given size (a status-bar gap at the top, since window insets don't apply
     * off-screen) and draws it.
     */
    android.graphics.Bitmap snapshot(int w, int maxH) {
        prepare();
        refresh();
        root.setPadding(0, dp(28), 0, 0);   // a status-bar gap, since window insets don't apply off-screen
        // natural height, so a page taller than the screen is captured in full
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST));
        int h = Math.max(dp(200), root.getMeasuredHeight());
        root.layout(0, 0, w, h);
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        c.drawColor(Ui.BLACK);
        root.draw(c);
        return b;
    }

    /** Fills the page. Called on show and on refresh(). */
    protected void build() {}

    /** Runs before the title is drawn, to update it. */
    protected void prepare() {}

    void show() {
        refresh();
        d.show();
        Ui.bars(d.getWindow(), Ui.light);
    }

    void close() {
        d.dismiss();
    }

    /** Rebuilds the rows from the current state. */
    void refresh() {
        prepare();
        list.removeAllViews();
        footer.removeAllViews();
        footer.setVisibility(View.GONE);
        LinearLayout top = Ui.row(a);
        Back back = new Back(a);
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { close(); } });
        Ui.haptic(back);
        top.addView(back, Ui.lp(dp(48), dp(48)));
        list.addView(top, Ui.lp(Ui.MATCH, dp(56)));
        TextView t = Ui.title(a, title);
        t.setPadding(dp(10), dp(8), dp(10), 0);
        list.addView(t);
        if (subtitle != null) {
            TextView s = Ui.text(a, 14, Ui.SECONDARY, false);
            s.setText(subtitle);
            s.setLineSpacing(0, 1.3f);
            s.setPadding(dp(10), dp(8), dp(10), 0);
            list.addView(s);
        }
        View gap = new View(a);
        list.addView(gap, Ui.lp(1, dp(6)));
        build();
    }

    void setSubtitle(String s) { subtitle = s; }

    protected int dp(float v) { return Ui.dp(a, v); }

    // ---------------------------------------------------------------- building blocks

    /** A rounded group of rows; name may be null. */
    protected LinearLayout group(String name) {
        if (name != null) {
            TextView h = Ui.text(a, 13, Ui.SECONDARY, true);
            h.setText(name);
            h.setPadding(dp(10), dp(20), 0, dp(8));
            list.addView(h);
        } else {
            list.addView(new View(a), Ui.lp(1, dp(14)));
        }
        LinearLayout card = Ui.column(a);
        card.setBackground(Ui.round(Ui.SURFACE, dp(22)));
        card.setPadding(0, dp(2), 0, dp(2));
        list.addView(card, Ui.lp(Ui.MATCH, Ui.WRAP));
        return card;
    }

    /** A line of secondary text between groups. */
    protected void note(String text) {
        TextView t = Ui.text(a, 12.5f, Ui.SECONDARY, false);
        t.setText(text);
        t.setLineSpacing(0, 1.3f);
        t.setPadding(dp(10), dp(10), dp(10), 0);
        list.addView(t);
    }

    protected void add(LinearLayout card, View row) {
        if (card.getChildCount() > 0) {
            View line = new View(a);
            line.setBackgroundColor(Ui.DIVIDER);
            LinearLayout.LayoutParams lp = Ui.lp(Ui.MATCH, 1);
            lp.setMargins(dp(18), 0, dp(18), 0);
            card.addView(line, lp);
        }
        card.addView(row);
    }

    protected LinearLayout row(String label, String sub, int color) {
        LinearLayout row = Ui.row(a);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(18), dp(12), dp(18), dp(12));
        row.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Ui.RIPPLE), null, Ui.round(0xFFFFFFFF, dp(22))));
        LinearLayout texts = Ui.column(a);
        TextView l = Ui.text(a, 15, color, false);
        l.setText(label);
        texts.addView(l);
        if (sub != null && sub.length() > 0) {
            TextView e = Ui.text(a, 12.5f, Ui.SECONDARY, false);
            e.setText(sub);
            e.setLineSpacing(0, 1.25f);
            e.setPadding(0, dp(3), dp(8), 0);
            texts.addView(e);
        }
        row.addView(texts, Ui.weight(1));
        return row;
    }

    /** Opens something: a row with an arrow. */
    protected View action(String label, String sub, final Runnable r) {
        LinearLayout row = row(label, sub, Ui.TEXT);
        TextView arrow = Ui.text(a, 20, Ui.SECONDARY, false);
        arrow.setText("›");
        row.addView(arrow);
        row.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { r.run(); } });
        Ui.haptic(row);
        return row;
    }

    /** Does something right away (no arrow); marker yellow. */
    protected View command(String label, String sub, final Runnable r) {
        LinearLayout row = row(label, sub, Ui.MARKER);
        row.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { r.run(); } });
        Ui.haptic(row);
        return row;
    }

    /** Removes something: red. */
    protected View danger(String label, String sub, final Runnable r) {
        LinearLayout row = row(label, sub, Ui.ALERT);
        row.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { r.run(); } });
        Ui.haptic(row);
        return row;
    }

    interface Flip { void set(boolean on); }

    protected View toggle(String label, String sub, boolean on, final Flip f) {
        LinearLayout row = row(label, sub, Ui.TEXT);
        final Ui.Switch sw = new Ui.Switch(a, on);
        row.addView(sw);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sw.setOn(!sw.isOn());
                f.set(sw.isOn());
            }
        });
        Ui.switchRow(row, sw);
        return row;
    }

    /** Ticked or not: for choosing several. */
    protected View check(String label, String sub, boolean on, final Flip f) {
        LinearLayout row = row(label, sub, Ui.TEXT);
        final Mark m = new Mark(a, on, false);
        row.addView(m, Ui.lp(dp(24), dp(24)));
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                m.on = !m.on;
                m.invalidate();
                f.set(m.on);
            }
        });
        return row;
    }

    /** One of several: picking it runs r. */
    protected View choice(String label, String sub, boolean selected, final Runnable r) {
        LinearLayout row = row(label, sub, selected ? Ui.MARKER : Ui.TEXT);
        row.addView(new Mark(a, selected, true), Ui.lp(dp(24), dp(24)));
        row.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        Ui.haptic(row);
        return row;
    }

    /** Label with its current value on the right, opening a page to change it. */
    protected View value(String label, String value, final Runnable r) {
        LinearLayout row = row(label, null, Ui.TEXT);
        TextView v = Ui.text(a, 14, Ui.MARKER, true);
        v.setText(value);
        v.setPadding(dp(8), 0, dp(6), 0);
        row.addView(v);
        TextView arrow = Ui.text(a, 20, Ui.SECONDARY, false);
        arrow.setText("›");
        row.addView(arrow);
        row.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { r.run(); } });
        Ui.haptic(row);
        return row;
    }

    protected View info(String label, String sub) {
        LinearLayout row = row(label, sub, Ui.TEXT);
        row.setBackground(null);
        return row;
    }

    interface Text { void done(String value); }

    /** A text field in a row; done runs on the keyboard's Done and when the page closes. */
    protected EditText field(LinearLayout card, String hint, String value, boolean password, final Text t) {
        final EditText e = new EditText(a);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setHintTextColor(Ui.HINT);
        e.setTextColor(Ui.TEXT);
        e.setTextSize(16);
        e.setBackground(null);
        e.setPadding(dp(18), dp(16), dp(18), dp(16));
        e.setImeOptions(EditorInfo.IME_ACTION_DONE);
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (value != null) e.setText(value);
        e.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, KeyEvent ev) {
                if (t != null) t.done(e.getText().toString().trim());
                e.clearFocus();
                ((android.view.inputmethod.InputMethodManager) a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(e.getWindowToken(), 0);
                return true;
            }
        });
        if (password) { // hidden, with Show to check it against the camera's screen
            LinearLayout r = Ui.row(a);
            r.addView(e, Ui.weight(1));
            final TextView show = Ui.text(a, 14, Ui.MARKER, true);
            show.setText("Show");
            show.setGravity(android.view.Gravity.CENTER);
            show.setPadding(dp(16), 0, dp(18), 0);
            show.setMinWidth(dp(48));
            show.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    boolean hidden = (e.getInputType() & InputType.TYPE_MASK_VARIATION) == InputType.TYPE_TEXT_VARIATION_PASSWORD;
                    int at = e.getSelectionEnd();
                    e.setInputType(InputType.TYPE_CLASS_TEXT | (hidden ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                    e.setSelection(Math.max(0, Math.min(at, e.length())));
                    show.setText(hidden ? "Hide" : "Show");
                }
            });
            Ui.haptic(show);
            r.addView(show, Ui.lp(Ui.WRAP, Ui.MATCH));
            add(card, r);
            return e;
        }
        add(card, e);
        return e;
    }

    /** The page's main action, pinned at the bottom. */
    protected TextView primary(String label, final Runnable r) {
        TextView b = Ui.primary(a, label);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        footer.addView(b, Ui.lp(Ui.MATCH, Ui.WRAP));
        footer.setVisibility(View.VISIBLE);
        return b;
    }

    // ---------------------------------------------------------------- questions

    /**
     * A question in AlphaLink's look: a card from the bottom with a title, a line or two, and
     * up to two buttons. danger makes the main button red (for deletes).
     */
    static Dialog ask(MainActivity a, String title, String message, String yes, boolean danger, final Runnable onYes, String no, final Runnable onNo) {
        final Dialog dlg = sheet(a);
        LinearLayout card = (LinearLayout) dlg.findViewById(android.R.id.content).getTag();
        TextView t = Ui.text(a, 20, Ui.TEXT, true);
        t.setText(title);
        card.addView(t);
        if (message != null && message.length() > 0) {
            TextView m = Ui.text(a, 14.5f, Ui.SECONDARY, false);
            m.setText(message);
            m.setLineSpacing(0, 1.35f);
            m.setPadding(0, Ui.dp(a, 10), 0, 0);
            ScrollView sv = new ScrollView(a);
            sv.addView(m);
            LinearLayout.LayoutParams lp = Ui.lp(Ui.MATCH, Ui.WRAP);
            card.addView(sv, lp);
            sv.setLayoutParams(new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
            if (message.length() > 600) sv.getLayoutParams().height = a.getResources().getDisplayMetrics().heightPixels / 3;
        }
        LinearLayout buttons = Ui.row(a);
        buttons.setPadding(0, Ui.dp(a, 22), 0, 0);
        if (no != null) {
            TextView n = Ui.ghost(a, no);
            n.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { dlg.dismiss(); if (onNo != null) onNo.run(); }
            });
            buttons.addView(n, Ui.weight(1));
        }
        TextView y = Ui.primary(a, yes);
        if (danger) { y.setBackground(Ui.round(Ui.ALERT, Ui.dp(a, 26))); y.setTextColor(Ui.ON_ALERT); }
        y.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { dlg.dismiss(); if (onYes != null) onYes.run(); }
        });
        LinearLayout.LayoutParams ylp = Ui.weight(1);
        if (no != null) ylp.leftMargin = Ui.dp(a, 10);
        buttons.addView(y, ylp);
        card.addView(buttons);
        dlg.show();
        return dlg;
    }

    /** Just tells something, with OK. */
    static void tell(MainActivity a, String title, String message) {
        ask(a, title, message, "OK", false, null, null, null);
    }

    interface Pick { void picked(int which); }

    /** A short list to choose from, in the same bottom card. */
    static void choose(MainActivity a, String title, String[] labels, String[] subs, final Pick p) {
        final Dialog dlg = sheet(a);
        LinearLayout card = (LinearLayout) dlg.findViewById(android.R.id.content).getTag();
        TextView t = Ui.text(a, 20, Ui.TEXT, true);
        t.setText(title);
        t.setPadding(0, 0, 0, Ui.dp(a, 10));
        card.addView(t);
        for (int i = 0; i < labels.length; i++) {
            final int k = i;
            LinearLayout row = Ui.column(a);
            row.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
            row.setBackground(Ui.round(Ui.SURFACE_2, Ui.dp(a, 18)));
            TextView l = Ui.text(a, 15.5f, Ui.TEXT, true);
            l.setText(labels[i]);
            row.addView(l);
            if (subs != null && subs[i] != null) {
                TextView s = Ui.text(a, 12.5f, Ui.SECONDARY, false);
                s.setText(subs[i]);
                s.setPadding(0, Ui.dp(a, 3), 0, 0);
                row.addView(s);
            }
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { dlg.dismiss(); p.picked(k); }
            });
            LinearLayout.LayoutParams lp = Ui.lp(Ui.MATCH, Ui.WRAP);
            lp.topMargin = Ui.dp(a, 8);
            card.addView(row, lp);
        }
        TextView cancel = Ui.ghost(a, "Cancel");
        cancel.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { dlg.dismiss(); } });
        LinearLayout.LayoutParams clp = Ui.lp(Ui.MATCH, Ui.WRAP);
        clp.topMargin = Ui.dp(a, 16);
        card.addView(cancel, clp);
        dlg.show();
    }

    private static Dialog sheet(MainActivity a) {
        Dialog dlg = new Dialog(a);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        FrameLayout outer = new FrameLayout(a);
        LinearLayout card = Ui.column(a);
        card.setBackground(Ui.round(Ui.SURFACE, Ui.dp(a, 28)));
        card.setPadding(Ui.dp(a, 22), Ui.dp(a, 22), Ui.dp(a, 22), Ui.dp(a, 18));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM);
        lp.setMargins(Ui.dp(a, 10), 0, Ui.dp(a, 10), Ui.dp(a, 10));
        outer.addView(card, lp);
        dlg.setContentView(outer);
        dlg.findViewById(android.R.id.content).setTag(card);
        android.view.Window w = dlg.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(0));
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setGravity(Gravity.BOTTOM);
        w.setDimAmount(0.6f);
        return dlg;
    }

    // ---------------------------------------------------------------- small drawings

    /** Back arrow. */
    static class Back extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Back(android.content.Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dp(c, 2));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(Ui.TEXT);
            setClickable(true);
            setContentDescription("Back");
            setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Ui.RIPPLE), null, Ui.round(0xFFFFFFFF, Ui.dp(c, 24))));
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, s = Ui.dp(getContext(), 6);
            Path path = new Path();
            path.moveTo(cx + s * 0.5f, cy - s);
            path.lineTo(cx - s * 0.5f, cy);
            path.lineTo(cx + s * 0.5f, cy + s);
            c.drawPath(path, p);
        }
    }

    /** Tick box (several) or radio dot (one), in marker yellow when on. */
    static class Mark extends View {
        boolean on;
        private final boolean radio;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Mark(android.content.Context c, boolean on, boolean radio) {
            super(c);
            this.on = on;
            this.radio = radio;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), d = Ui.dp(getContext(), 1);
            float r = Math.min(w, h) / 2f - d;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * d);
            p.setColor(on ? Ui.MARKER_FILL : Ui.LINE);
            if (radio) {
                c.drawCircle(w / 2, h / 2, r, p);
                if (on) { p.setStyle(Paint.Style.FILL); c.drawCircle(w / 2, h / 2, r * 0.5f, p); }
            } else {
                if (on) { p.setStyle(Paint.Style.FILL); }
                c.drawRoundRect(w / 2 - r, h / 2 - r, w / 2 + r, h / 2 + r, 5 * d, 5 * d, p);
                if (on) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setColor(Ui.ON_MARKER);
                    p.setStrokeCap(Paint.Cap.ROUND);
                    Path t = new Path();
                    t.moveTo(w / 2 - r * 0.5f, h / 2);
                    t.lineTo(w / 2 - r * 0.1f, h / 2 + r * 0.4f);
                    t.lineTo(w / 2 + r * 0.55f, h / 2 - r * 0.4f);
                    c.drawPath(t, p);
                }
            }
        }
    }
}
