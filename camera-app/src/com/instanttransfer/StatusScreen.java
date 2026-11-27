package com.instanttransfer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * AlphaLink's camera screen: one plain status page, no live view.
 * Android 2.3 (API 10) only: no setAlpha, no float drawRoundRect, nothing newer.
 */
public class StatusScreen {
    public static final int WAIT = 0xFFFFFFFF;
    public static final int OK = 0xFF4FD16A;
    public static final int BAD = 0xFFFF5A4A;
    private static final int MUTED = 0xFF9AA0A6;
    private static final int MARKER = 0xFFF0AD1C;

    private final Context c;
    private final LinearLayout root;
    private final Dot dot;
    private final TextView status, wifi, password, activity, footer;
    private final Bar bar;

    public StatusScreen(Context context) {
        c = context;
        root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);
        root.setPadding(px(26), px(18), px(26), px(14));

        TextView title = text(22, true, 0xFFFFFFFF);
        title.setText("AlphaLink");
        root.addView(title);

        LinearLayout statusRow = new LinearLayout(c);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(0, px(8), 0, px(16));
        dot = new Dot(c);
        statusRow.addView(dot, new LinearLayout.LayoutParams(px(10), px(10)));
        status = text(16, true, 0xFFFFFFFF);
        status.setPadding(px(8), 0, 0, 0);
        statusRow.addView(status);
        root.addView(statusRow);

        wifi = row("Wi-Fi", 16);
        password = row("Password", 26);

        activity = text(15, true, 0xFFFFFFFF);
        activity.setPadding(0, px(16), 0, px(8));
        root.addView(activity);
        bar = new Bar(c);
        root.addView(bar, new LinearLayout.LayoutParams(-1, px(5)));

        View spacer = new View(c);
        root.addView(spacer, new LinearLayout.LayoutParams(-1, 0, 1));
        footer = text(13, false, MUTED);
        root.addView(footer);
    }

    public View view() {
        return root;
    }

    private int px(float dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, c.getResources().getDisplayMetrics()));
    }

    private TextView text(float sp, boolean bold, int color) {
        TextView t = new TextView(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return t;
    }

    private TextView row(String label, float valueSp) {
        View line = new View(c);
        line.setBackgroundColor(0xFF2A2B2E);
        root.addView(line, new LinearLayout.LayoutParams(-1, 1));
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, px(8), 0, px(8));
        TextView k = text(15, false, MUTED);
        k.setText(label);
        r.addView(k, new LinearLayout.LayoutParams(px(110), -2));
        TextView v = text(valueSp, true, 0xFFFFFFFF);
        r.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(r);
        return v;
    }

    public void setStatus(int color, String s) {
        dot.color = color;
        dot.invalidate();
        status.setText(s);
    }

    public void setWifi(String name, String pw) {
        wifi.setText(name == null || name.length() == 0 ? "Starting" : name);
        password.setText(pw == null || pw.length() == 0 ? "-" : pw);
    }

    /** Line under the Wi-Fi details: what is being sent, or what has been sent. */
    public void setActivity(String s, float progress) {
        activity.setText(s == null ? "" : s);
        bar.progress = progress;
        bar.setVisibility(progress >= 0 ? View.VISIBLE : View.INVISIBLE);
        bar.invalidate();
    }

    public void setFooter(int shots) {
        footer.setText(shots + (shots == 1 ? " shot" : " shots") + " on the card        Trash: exit");
    }

    private static class Dot extends View {
        int color = WAIT;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Dot(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            p.setColor(color);
            float r = Math.min(getWidth(), getHeight()) / 2f;
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, r, p);
        }
    }

    private static class Bar extends View {
        float progress = -1;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Bar(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), rad = h / 2f;
            p.setColor(0xFF2B2C2F);
            r.set(0, 0, w, h);
            canvas.drawRoundRect(r, rad, rad, p);
            if (progress > 0) {
                p.setColor(MARKER);
                r.set(0, 0, Math.max(h, w * Math.min(1f, progress)), h);
                canvas.drawRoundRect(r, rad, rad, p);
            }
        }
    }
}
