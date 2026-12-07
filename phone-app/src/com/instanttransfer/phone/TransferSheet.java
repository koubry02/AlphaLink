package com.instanttransfer.phone;

import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Bottom sheet over the gallery while shots come across: shots done, time left, the file moving
 * now with its speed, and what's next. Dragging it down hides it; the transfer keeps going and the
 * dock button shows progress.
 */
public class TransferSheet {
    private final MainActivity a;
    private final LinearLayout root;
    private final TextView title, sub, curName, curDetail, nextName, nextDetail;
    private final ImageView curThumb, nextThumb;
    private final LinearLayout nextRow;
    private final Ui.Bar bar;

    private final Map<String, Integer> remaining = new HashMap<String, Integer>();
    private final Set<String> shots = new HashSet<String>();
    private final Set<String> doneShots = new HashSet<String>();
    private int failed;
    private boolean hiddenByUser;

    public TransferSheet(MainActivity activity) {
        a = activity;
        root = Ui.column(a);
        root.setBackground(roundedTop());
        root.setPadding(dp(20), dp(10), dp(20), dp(20));
        root.setClickable(true);
        root.setVisibility(View.GONE);

        View grab = new View(a);
        grab.setBackground(Ui.round(Ui.HANDLE, dp(2)));
        LinearLayout.LayoutParams glp = Ui.lp(dp(36), dp(4));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.bottomMargin = dp(16);
        root.addView(grab, glp);

        title = Ui.text(a, 20, Ui.TEXT, true);
        root.addView(title);
        sub = Ui.text(a, 14, Ui.SECONDARY, false);
        sub.setPadding(0, dp(6), 0, 0);
        root.addView(sub);
        bar = new Ui.Bar(a);
        LinearLayout.LayoutParams blp = Ui.lp(Ui.MATCH, dp(6));
        blp.setMargins(0, dp(16), 0, dp(10));
        root.addView(bar, blp);

        LinearLayout cur = Ui.row(a);
        curThumb = mini();
        cur.addView(curThumb, Ui.lp(dp(44), dp(44)));
        LinearLayout cc = Ui.column(a);
        cc.setPadding(dp(12), 0, 0, 0);
        curName = Ui.text(a, 14, Ui.TEXT, true);
        curDetail = Ui.text(a, 12.5f, Ui.SECONDARY, false);
        curDetail.setPadding(0, dp(4), 0, 0);
        cc.addView(curName);
        cc.addView(curDetail);
        cur.addView(cc, Ui.weight(1));
        cur.setPadding(0, dp(8), 0, dp(8));
        root.addView(cur);

        nextRow = Ui.row(a);
        nextThumb = mini();
        nextRow.addView(nextThumb, Ui.lp(dp(44), dp(44)));
        LinearLayout nc = Ui.column(a);
        nc.setPadding(dp(12), 0, 0, 0);
        nextName = Ui.text(a, 14, Ui.TEXT, true);
        nextDetail = Ui.text(a, 12.5f, Ui.SECONDARY, false);
        nextDetail.setText("Waiting");
        nextDetail.setPadding(0, dp(4), 0, 0);
        nc.addView(nextName);
        nc.addView(nextDetail);
        nextRow.addView(nc, Ui.weight(1));
        nextRow.setAlpha(0.6f);
        nextRow.setPadding(0, dp(8), 0, dp(8));
        root.addView(nextRow);

        final TextView stop = Ui.ghost(a, "Stop");
        stop.setBackground(Ui.round(Ui.SURFACE_2, dp(26)));
        final Runnable unarm = new Runnable() {
            public void run() { stop.setText("Stop"); stop.setTextColor(Ui.TEXT); }
        };
        stop.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { // two taps: one stray tap doesn't drop the whole batch
                if (!"Stop".contentEquals(stop.getText())) {
                    stop.removeCallbacks(unarm);
                    unarm.run();
                    a.importer.cancelAll();
                    reset();
                    hide();
                    a.refreshGrid();
                    return;
                }
                stop.setText("Tap again to stop getting them");
                stop.setTextColor(Ui.ALERT);
                stop.postDelayed(unarm, 3000);
            }
        });
        LinearLayout.LayoutParams slp = Ui.lp(Ui.MATCH, Ui.WRAP);
        slp.topMargin = dp(14);
        root.addView(stop, slp);

        final GestureDetector g = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 != null && e2 != null && e2.getY() - e1.getY() > dp(40)) {
                    userHide();
                    return true;
                }
                return false;
            }
        });
        root.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                return g.onTouchEvent(e);
            }
        });
    }

    private android.graphics.drawable.GradientDrawable roundedTop() {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(Ui.light ? Ui.FLOAT : Ui.SURFACE);
        float r = dp(28);
        d.setCornerRadii(new float[] { r, r, r, r, 0, 0, 0, 0 });
        return d;
    }

    private ImageView mini() {
        ImageView i = new ImageView(a);
        i.setScaleType(ImageView.ScaleType.CENTER_CROP);
        i.setBackground(Ui.round(Ui.SURFACE_2, dp(6)));
        i.setClipToOutline(true);
        return i;
    }

    private int dp(float v) {
        return Ui.dp(a, v);
    }

    public View view() {
        return root;
    }

    public void added(Importer.Job j) {
        Integer r = remaining.get(j.id);
        remaining.put(j.id, r == null ? 1 : r + 1);
        shots.add(j.id);
        refreshText(-1, null);
    }

    public void finished(Importer.Job j, boolean ok) {
        Integer r = remaining.get(j.id);
        int left = r == null ? 0 : r - 1;
        remaining.put(j.id, left);
        if (!ok) failed++;
        if (left <= 0 && ok) doneShots.add(j.id);
        refreshText(-1, null);
    }

    public void progress(String name, long done, long total, double mbps, long eta) {
        curName.setText(name);
        boolean usb = "USB".equals(a.importer.via());
        String speed = mbps > 0.05 ? String.format(Locale.US, ", %.1f MB/s over %s", mbps, usb ? "USB" : "Wi-Fi") : usb ? ", over USB" : "";
        if (a.store.opt("stats") && !usb) {
            int link = a.link.linkSpeedMbps();
            if (link > 0) speed += " (" + link + " Mbps link)";
        }
        curDetail.setText(String.format(Locale.US, "%.1f of %.1f MB%s", done / 1048576.0, total / 1048576.0, speed));
        List<Importer.Job> act = a.importer.active();
        Importer.Job c = act.isEmpty() ? null : act.get(0);
        if (c != null) setThumb(curThumb, c.id);
        List<Importer.Job> w = a.importer.waiting();
        if (act.size() > 1) {
            // the second file in flight
            Importer.Job o = act.get(1);
            long od = Math.max(0, a.importer.doneOf(o));
            nextRow.setVisibility(View.VISIBLE);
            nextRow.setAlpha(1f);
            nextName.setText(o.fileName());
            nextDetail.setText(String.format(Locale.US, "Alongside, %.1f of %.1f MB", od / 1048576.0, o.size / 1048576.0));
            setThumb(nextThumb, o.id);
        } else if (w.isEmpty()) {
            nextRow.setVisibility(View.GONE);
        } else {
            nextRow.setVisibility(View.VISIBLE);
            nextRow.setAlpha(0.6f);
            nextName.setText(w.get(0).fileName());
            nextDetail.setText("Waiting");
            setThumb(nextThumb, w.get(0).id);
        }
        float shotsTotal = Math.max(1, shots.size());
        float partial = 0;
        for (Importer.Job j : act) {
            long d = j == c ? done : Math.max(0, a.importer.doneOf(j));
            if (j.size > 0) partial += (d / (float) j.size) / Math.max(1, remainingFor(j));
        }
        bar.setProgress(Math.min(1f, (doneShots.size() + partial) / shotsTotal));
        refreshText(eta, name);
    }

    private int remainingFor(Importer.Job c) {
        if (c == null) return 1;
        Integer r = remaining.get(c.id);
        return r == null ? 1 : Math.max(1, r);
    }

    private void setThumb(ImageView v, String id) {
        for (Photo p : a.all)
            if (p.id.equals(id)) {
                a.thumbs.thumb(p, v, false);
                return;
            }
    }

    private void refreshText(long eta, String name) {
        int n = shots.size();
        title.setText("Getting " + n + (n == 1 ? " shot" : " shots"));
        String left = eta >= 0 && a.store.opt("stats") ? ", about " + Importer.formatEta(eta) + " left" : "";
        sub.setText(doneShots.size() + " of " + n + " done" + left);
    }

    public String dockLabel() {
        return "Getting " + Math.min(doneShots.size() + 1, Math.max(1, shots.size())) + " of " + shots.size();
    }

    public int batchShots() {
        return doneShots.size();
    }

    public int batchFailed() {
        return failed;
    }

    public void reset() {
        remaining.clear();
        shots.clear();
        doneShots.clear();
        failed = 0;
        hiddenByUser = false;
        bar.setProgress(0);
    }

    public void show() {
        root.setVisibility(View.VISIBLE);
        hiddenByUser = false;
        a.syncBack();
    }

    public void hide() {
        root.setVisibility(View.GONE);
        a.syncBack();
    }

    /** Put away by a swipe or back: Get carries on, the dock shows how far. */
    public void userHide() {
        hiddenByUser = true;
        hide();
    }

    public boolean isShown() {
        return root.getVisibility() == View.VISIBLE;
    }
}
