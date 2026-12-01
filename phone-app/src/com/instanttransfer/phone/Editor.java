package com.instanttransfer.phone;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The photo editor. Non-destructive: the original stays as it is, the edit is kept as numbers
 * for the shot, and Save writes a new JPG to Pictures/AlphaLink/Edited. Tools follow the big
 * editors: Tips, Auto, Light, Colour, Effects, Crop, Looks, Presets; hold the photo to compare;
 * Undo and Revert at the top.
 */
final class Editor {
    static final String FOLDER = "Pictures/AlphaLink/Edited/";
    private static final String[] TABS = { "Tips", "Auto", "Light", "Colour", "Effects", "Crop", "Looks", "Presets" };

    private final MainActivity a;
    private final Photo p;
    private final Dialog d;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final EditEngine engine = new EditEngine();
    private GLSurfaceView gl;
    private FrameLayout panel;
    private LinearLayout tabRow;
    private TextView undoBtn, status, compare;
    private String tab = "Tips";
    private EditParams params;
    private int baseQuarter;
    private final List<EditParams> history = new ArrayList<EditParams>();
    private int[] small; // ~256 px copy for analysis, tips and look previews
    private int smallW, smallH;
    private List<Tip> tips = new ArrayList<Tip>();
    private Bitmap thumbBase;

    static void open(final MainActivity a, final Photo p) {
        if (!a.store.anyImported(p) && !a.thumbs.live(p)) {
            a.toast("Connect to the camera, or get this shot first");
            return;
        }
        new Editor(a, p).load();
    }

    private Editor(MainActivity a, Photo p) {
        this.a = a;
        this.p = p;
        d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        baseQuarter = Math.round(a.thumbs.rotation(p) / 90f) % 4;
        params = saved(a, p.id);
        if (params == null) {
            params = new EditParams();
            params.quarter = baseQuarter;
        }
    }

    static EditParams saved(MainActivity a, String id) {
        String s = a.store.str("edit:" + id);
        if (s == null) return null;
        try { return EditParams.of(new JSONObject(s)); } catch (Exception e) { return null; }
    }

    private int dp(float v) { return Ui.dp(a, v); }

    // ---------------------------------------------------------------- loading

    private void load() {
        build();
        status.setText("Opening " + p.base);
        status.setVisibility(View.VISIBLE);
        d.show();
        new Thread(new Runnable() {
            public void run() {
                try {
                    Bitmap b = source();
                    if (b == null) throw new Exception("This shot isn't on the phone and the camera isn't connected");
                    loaded(b);
                } catch (final Throwable t) {
                    ui.post(new Runnable() { public void run() { a.toast("Can't edit: " + t.getMessage()); d.dismiss(); } });
                }
            }
        }, "editor-load").start();
    }

    /** The JPG (from the phone, else the camera); a RAW-only shot is developed first. */
    private Bitmap source() throws Exception {
        Uri local = p.hasJpg() ? a.thumbs.localJpeg(p) : null;
        if (local != null) {
            InputStream in = a.getContentResolver().openInputStream(local);
            try { return decode(in); } finally { in.close(); }
        }
        if (p.hasJpg() && a.thumbs.live(p)) {
            byte[] data = a.link.get("/file/" + p.path() + ".JPG", 60000);
            return decode(new java.io.ByteArrayInputStream(data));
        }
        if (p.hasRaw()) {
            final Bitmap[] out = { null };
            final String[] err = { null };
            final Object lock = new Object();
            ui.post(new Runnable() {
                public void run() {
                    RawLoader.load(a, p, new RawLoader.Callback() {
                        public void progress(String text) { status.setText(text); }
                        public void done(Bitmap b, int width) { synchronized (lock) { out[0] = b; lock.notifyAll(); } }
                        public void failed(String why) { synchronized (lock) { err[0] = why; lock.notifyAll(); } }
                    });
                }
            });
            synchronized (lock) { while (out[0] == null && err[0] == null) lock.wait(); }
            if (err[0] != null) throw new Exception(err[0]);
            return out[0].copy(Bitmap.Config.ARGB_8888, false);
        }
        return null;
    }

    private static Bitmap decode(InputStream in) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        o.inScaled = false;
        return BitmapFactory.decodeStream(in, null, o);
    }

    private void loaded(final Bitmap b) {
        // a small copy, turned like the photo, for tips, Auto and the look previews
        int side = 256;
        float k = side / (float) Math.max(b.getWidth(), b.getHeight());
        Bitmap s = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true);
        smallW = s.getWidth();
        smallH = s.getHeight();
        small = new int[smallW * smallH];
        s.getPixels(small, 0, smallW, 0, 0, smallW, smallH);
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.postRotate(baseQuarter * 90);
        thumbBase = Bitmap.createBitmap(s, 0, 0, smallW, smallH, m, true);
        tips = tipsFor();
        engine.setSource(b, new EditEngine.Ready() {
            public void onReady() { ui.post(new Runnable() { public void run() { status.setVisibility(View.GONE); showTab(tab); } }); }
            public void onFailed(final String why) { ui.post(new Runnable() { public void run() { a.toast("The editor couldn't start: " + why); d.dismiss(); } }); }
        });
        ui.post(new Runnable() {
            public void run() {
                applyLook();
                push();
                remember();
                gl.queueEvent(new Runnable() { public void run() { engine.onSurfaceCreatedLate(); } });
                gl.requestRender();
            }
        });
    }

    // ---------------------------------------------------------------- layout

    private void build() {
        LinearLayout root = Ui.column(a);
        root.setBackgroundColor(Ui.BLACK);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                v.setPadding(0, in.getSystemWindowInsetTop(), 0, in.getSystemWindowInsetBottom());
                return in;
            }
        });
        LinearLayout top = Ui.row(a);
        top.setPadding(dp(4), 0, dp(8), 0);
        Page.Back back = new Page.Back(a);
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { close(); } });
        top.addView(back, Ui.lp(dp(48), dp(48)));
        TextView name = Ui.text(a, 15, Ui.TEXT, true);
        name.setText(p.base);
        name.setSingleLine(true);
        name.setPadding(dp(4), 0, 0, 0);
        top.addView(name, Ui.weight(1));
        TextView revert = Ui.link(a, "Revert", Ui.TEXT);
        revert.setPadding(dp(10), 0, dp(10), 0);
        revert.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { revert(); } });
        top.addView(revert);
        undoBtn = Ui.link(a, "Undo", Ui.TEXT);
        undoBtn.setPadding(dp(10), 0, dp(10), 0);
        undoBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { undo(); } });
        top.addView(undoBtn);
        TextView save = Ui.link(a, "Save copy", Ui.MARKER);
        save.setPadding(dp(10), 0, dp(6), 0);
        save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { save(); } });
        top.addView(save);
        root.addView(top, Ui.lp(Ui.MATCH, dp(56)));

        FrameLayout stage = new FrameLayout(a);
        gl = new GLSurfaceView(a);
        gl.setEGLContextClientVersion(3);
        gl.setPreserveEGLContextOnPause(true);
        gl.setRenderer(engine);
        gl.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        gl.setOnTouchListener(new StageTouch());
        stage.addView(gl, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        compare = Ui.text(a, 13, Ui.TEXT, true);
        compare.setText("Original");
        compare.setPadding(dp(14), dp(6), dp(14), dp(6));
        compare.setBackground(Ui.round(0xCC1B1C1E, dp(16)));
        compare.setVisibility(View.GONE);
        stage.addView(compare, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        status = Ui.text(a, 14, Ui.SECONDARY, false);
        status.setGravity(Gravity.CENTER);
        stage.addView(status, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        root.addView(stage, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        panel = new FrameLayout(a);
        panel.setBackgroundColor(Ui.BLACK);
        root.addView(panel, Ui.lp(Ui.MATCH, dp(232)));

        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        tabRow = Ui.row(a);
        tabRow.setPadding(dp(10), dp(4), dp(10), dp(8));
        hs.addView(tabRow);
        root.addView(hs, Ui.lp(Ui.MATCH, Ui.WRAP));
        for (final String t : TABS) {
            TextView c = Ui.chip(a, t);
            c.setMinHeight(dp(44));
            c.setTag(t);
            c.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showTab(t); } });
            LinearLayout.LayoutParams lp = Ui.lp(Ui.WRAP, Ui.WRAP);
            lp.rightMargin = dp(8);
            tabRow.addView(c, lp);
        }
        d.setContentView(root);
        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface x) { gl.onPause(); }
        });
        d.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            public boolean onKey(android.content.DialogInterface x, int code, android.view.KeyEvent e) {
                if (code == android.view.KeyEvent.KEYCODE_BACK && e.getAction() == android.view.KeyEvent.ACTION_UP) { close(); return true; }
                return false;
            }
        });
        refreshTop();
    }

    /** Hold the photo to see the original; in Crop, drag to move the crop. */
    private class StageTouch implements View.OnTouchListener {
        private float lx, ly;
        private final Runnable hold = new Runnable() {
            public void run() { engine.setOriginal(true); compare.setVisibility(View.VISIBLE); gl.requestRender(); }
        };

        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lx = e.getX(); ly = e.getY();
                    if (!tab.equals("Crop")) ui.postDelayed(hold, 180);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (tab.equals("Crop")) {
                        float dx = e.getX() - lx, dy = e.getY() - ly;
                        lx = e.getX(); ly = e.getY();
                        params.panX = clamp(params.panX - dx / (v.getWidth() * 0.25f), -1, 1);
                        params.panY = clamp(params.panY - dy / (v.getHeight() * 0.25f), -1, 1);
                        push();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    ui.removeCallbacks(hold);
                    if (compare.getVisibility() == View.VISIBLE) { engine.setOriginal(false); compare.setVisibility(View.GONE); gl.requestRender(); }
                    if (tab.equals("Crop")) remember();
                    return true;
            }
            return false;
        }
    }

    private static float clamp(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }

    // ---------------------------------------------------------------- state

    /** Sends the current numbers to the engine and redraws. */
    private void push() {
        engine.setParams(params.copy());
        if (gl != null) gl.requestRender();
    }

    /** Remembers the state before a change, for Undo. */
    private void remember() {
        EditParams now = params.copy();
        if (!history.isEmpty()) {
            try { if (history.get(history.size() - 1).json().toString().equals(now.json().toString())) return; } catch (Exception ignored) {}
        }
        history.add(now);
        if (history.size() > 60) history.remove(0);
        refreshTop();
    }

    private void undo() {
        if (history.size() < 2) return;
        history.remove(history.size() - 1);
        params = history.get(history.size() - 1).copy();
        applyLook();
        push();
        showTab(tab);
        refreshTop();
    }

    private void revert() {
        Page.ask(a, "Revert to the original?", "Every change on this photo is cleared. Copies you already saved stay.", "Revert", true, new Runnable() {
            public void run() {
                params = new EditParams();
                params.quarter = baseQuarter;
                a.store.setStr("edit:" + p.id, null);
                applyLook();
                push();
                remember();
                showTab(tab);
            }
        }, "Cancel", null);
    }

    private void refreshTop() {
        if (undoBtn != null) undoBtn.setTextColor(history.size() > 1 ? Ui.TEXT : Ui.LINE);
    }

    private void applyLook() {
        Looks.Look l = Looks.get(a, params.look);
        engine.setLut(l == null ? null : l.rgba);
    }

    /** Keeps the edit for this shot (the numbers only), so it comes back next time. */
    private void keep() {
        try {
            EditParams neutral = new EditParams();
            neutral.quarter = baseQuarter;
            if (params.json().toString().equals(neutral.json().toString())) a.store.setStr("edit:" + p.id, null);
            else a.store.setStr("edit:" + p.id, params.json().toString());
        } catch (Exception ignored) {}
    }

    private void close() {
        keep();
        d.dismiss();
        a.refreshGrid();
    }

    // ---------------------------------------------------------------- saving

    private void save() {
        keep();
        status.setText("Saving a copy");
        status.setVisibility(View.VISIBLE);
        gl.queueEvent(new Runnable() {
            public void run() {
                final Bitmap out;
                Bitmap o = null;
                try { o = engine.export(); } catch (Throwable ignored) {}
                out = o;
                new Thread(new Runnable() {
                    public void run() { write(out); }
                }, "editor-save").start();
            }
        });
    }

    private void write(Bitmap out) {
        String msg;
        try {
            if (out == null) throw new Exception("The phone's graphics couldn't render it at full size");
            int n = 1;
            try { n = Integer.parseInt(a.store.str("editCount:" + p.id)) + 1; } catch (Exception ignored) {}
            String name = p.base + (n == 1 ? "_edit" : "_edit" + n) + ".JPG";
            File f = new File(ShareProvider.dir(a), name);
            FileOutputStream fo = new FileOutputStream(f);
            try { out.compress(Bitmap.CompressFormat.JPEG, 95, fo); } finally { fo.close(); }
            out.recycle();
            copyExif(f);
            Cameras.Cam c = Cameras.get(a.store, p.cam);
            Uri u = Importer.saveToGallery(a, f, name, "image/jpeg", FOLDER, p.time + (c == null ? 0 : c.offset));
            f.delete();
            a.store.setStr("editCount:" + p.id, String.valueOf(n));
            a.store.setStr("edited:" + p.id, u == null ? "1" : u.toString());
            msg = "Saved " + name + " to " + FOLDER.replaceAll("/$", "");
        } catch (Throwable t) {
            msg = "Couldn't save the copy: " + t.getMessage();
        }
        final String m = msg;
        ui.post(new Runnable() { public void run() { status.setVisibility(View.GONE); a.toast(m); a.refreshGrid(); } });
    }

    /** The copy keeps when and with what it was taken, and where if that's known. */
    private void copyExif(File f) {
        try {
            android.media.ExifInterface e = new android.media.ExifInterface(f.getPath());
            Uri local = p.hasJpg() ? a.thumbs.localJpeg(p) : null;
            if (local != null) {
                android.os.ParcelFileDescriptor fd = a.getContentResolver().openFileDescriptor(local, "r");
                try {
                    android.media.ExifInterface src = (android.media.ExifInterface) android.media.ExifInterface.class
                            .getConstructor(java.io.FileDescriptor.class).newInstance(fd.getFileDescriptor());
                    for (String t : new String[] { "DateTime", "DateTimeOriginal", "DateTimeDigitized", "Make", "Model", "FNumber",
                            "ExposureTime", "ISOSpeedRatings", "FocalLength", "LensModel", "GPSLatitude", "GPSLatitudeRef", "GPSLongitude", "GPSLongitudeRef" }) {
                        String v = src.getAttribute(t);
                        if (v != null) e.setAttribute(t, v);
                    }
                } finally {
                    fd.close();
                }
            }
            e.setAttribute("Orientation", "1"); // the pixels are already turned
            e.setAttribute("Software", "AlphaLink");
            e.saveAttributes();
            double[] g = a.store.gps(p.id);
            if (g != null && e.getAttribute("GPSLatitude") == null) {
                e.setAttribute("GPSLatitude", Geo.dmsOf(g[0]));
                e.setAttribute("GPSLatitudeRef", g[0] >= 0 ? "N" : "S");
                e.setAttribute("GPSLongitude", Geo.dmsOf(g[1]));
                e.setAttribute("GPSLongitudeRef", g[1] >= 0 ? "E" : "W");
                e.saveAttributes();
            }
        } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------- tabs

    private void showTab(String t) {
        tab = t;
        for (int i = 0; i < tabRow.getChildCount(); i++) {
            TextView c = (TextView) tabRow.getChildAt(i);
            boolean on = t.equals(c.getTag());
            c.setBackground(on ? Ui.round(Ui.MARKER, dp(26)) : Ui.outline(Ui.SURFACE, Ui.LINE, dp(1), dp(26)));
            c.setTextColor(on ? Ui.ON_MARKER : Ui.TEXT);
        }
        panel.removeAllViews();
        ScrollView sv = new ScrollView(a);
        LinearLayout col = Ui.column(a);
        col.setPadding(dp(16), dp(8), dp(16), dp(8));
        sv.addView(col);
        panel.addView(sv, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        if (t.equals("Tips")) tipsPanel(col);
        else if (t.equals("Auto")) autoPanel(col);
        else if (t.equals("Light")) {
            slider(col, "Exposure", -3, 3, 0, "ev", new Get() { public float get() { return params.exposure; } public void set(float v) { params.exposure = v; } });
            slider(col, "Contrast", -1, 1, 0, "%", new Get() { public float get() { return params.contrast; } public void set(float v) { params.contrast = v; } });
            slider(col, "Highlights", -1, 1, 0, "%", new Get() { public float get() { return params.highlights; } public void set(float v) { params.highlights = v; } });
            slider(col, "Shadows", -1, 1, 0, "%", new Get() { public float get() { return params.shadows; } public void set(float v) { params.shadows = v; } });
            slider(col, "Whites", -1, 1, 0, "%", new Get() { public float get() { return params.whites; } public void set(float v) { params.whites = v; } });
            slider(col, "Blacks", -1, 1, 0, "%", new Get() { public float get() { return params.blacks; } public void set(float v) { params.blacks = v; } });
        } else if (t.equals("Colour")) {
            slider(col, "Temperature", -1, 1, 0, "%", new Get() { public float get() { return params.temp; } public void set(float v) { params.temp = v; } });
            slider(col, "Tint", -1, 1, 0, "%", new Get() { public float get() { return params.tint; } public void set(float v) { params.tint = v; } });
            slider(col, "Vibrance", -1, 1, 0, "%", new Get() { public float get() { return params.vibrance; } public void set(float v) { params.vibrance = v; } });
            slider(col, "Saturation", -1, 1, 0, "%", new Get() { public float get() { return params.saturation; } public void set(float v) { params.saturation = v; } });
        } else if (t.equals("Effects")) {
            slider(col, "Clarity", -1, 1, 0, "%", new Get() { public float get() { return params.clarity; } public void set(float v) { params.clarity = v; } });
            slider(col, "Sharpening", 0, 1, 0, "%", new Get() { public float get() { return params.sharpen; } public void set(float v) { params.sharpen = v; } });
            slider(col, "Vignette", -1, 1, 0, "%", new Get() { public float get() { return params.vignette; } public void set(float v) { params.vignette = v; } });
            slider(col, "Grain", 0, 1, 0, "%", new Get() { public float get() { return params.grain; } public void set(float v) { params.grain = v; } });
        } else if (t.equals("Crop")) cropPanel(col);
        else if (t.equals("Looks")) looksPanel(col);
        else presetsPanel(col);
    }

    interface Get { float get(); void set(float v); }

    private void slider(LinearLayout col, String label, float min, float max, float def, String unit, final Get g) {
        Slider s = new Slider(a, label, min, max, def, unit, g.get(), new Slider.Change() {
            public void changed(float v, boolean done) {
                g.set(v);
                push();
                if (done) remember();
            }
        });
        col.addView(s, Ui.lp(Ui.MATCH, dp(62)));
    }

    private LinearLayout actions(LinearLayout col) {
        LinearLayout r = Ui.row(a);
        LinearLayout.LayoutParams lp = Ui.lp(Ui.MATCH, Ui.WRAP);
        lp.topMargin = dp(6);
        col.addView(r, lp);
        return r;
    }

    private TextView button(LinearLayout row, String label, boolean main, final Runnable r) {
        TextView b = main ? Ui.primary(a, label) : Ui.ghost(a, label);
        b.setMinHeight(dp(46));
        b.setTextSize(14);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        LinearLayout.LayoutParams lp = Ui.weight(1);
        if (row.getChildCount() > 0) lp.leftMargin = dp(8);
        row.addView(b, lp);
        return b;
    }

    // ---------------------------------------------------------------- tips

    /** One suggestion for this photo, with what it would change. */
    private static final class Tip {
        final String text, action;
        final Runnable apply;
        Tip(String text, String action, Runnable apply) { this.text = text; this.action = action; this.apply = apply; }
    }

    /**
     * Looks at this photo's brightness, colour cast, contrast and straight lines, and suggests
     * the few changes that would help most, each one tap away.
     */
    private List<Tip> tipsFor() {
        List<Tip> out = new ArrayList<Tip>();
        if (small == null) return out;
        int[] hist = new int[256];
        float satSum = 0;
        int clipped = 0, crushed = 0, n = small.length;
        for (int q : small) {
            int r = q >> 16 & 0xFF, g = q >> 8 & 0xFF, b = q & 0xFF;
            int l = (int) (0.2126f * r + 0.7152f * g + 0.0722f * b);
            hist[Math.min(255, l)]++;
            if (Math.max(r, Math.max(g, b)) >= 252) clipped++;
            if (l <= 6) crushed++;
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            satSum += mx > 0 ? (mx - mn) / (float) mx : 0;
        }
        float med = pct(hist, n, 0.5f), p5 = pct(hist, n, 0.05f), p95 = pct(hist, n, 0.95f), p20 = pct(hist, n, 0.2f);
        float sat = satSum / n;
        final EditParams auto = new EditParams();
        AutoEdit.apply(auto, small);
        if (clipped > n * 0.02f && params.highlights > -0.3f)
            out.add(new Tip("Bright parts are losing detail (" + Math.round(clipped * 100f / n) + "% of the photo). Pull the highlights down.",
                    "Highlights −40", new Runnable() { public void run() { params.highlights = -0.4f; } }));
        if (med < 70 && params.exposure < 0.3f)
            out.add(new Tip("The photo is dark overall.", String.format(Locale.US, "Exposure +%.1f", Math.max(0.3f, auto.exposure)),
                    new Runnable() { public void run() { params.exposure = Math.max(0.3f, auto.exposure); } }));
        else if (med > 190 && params.exposure > -0.3f)
            out.add(new Tip("The photo is bright overall.", String.format(Locale.US, "Exposure %.1f", Math.min(-0.3f, auto.exposure)),
                    new Runnable() { public void run() { params.exposure = Math.min(-0.3f, auto.exposure); } }));
        if (p20 < 30 && crushed < n * 0.3f && params.shadows < 0.2f)
            out.add(new Tip("The shadows are deep. Lifting them shows what's in there.", "Shadows +35",
                    new Runnable() { public void run() { params.shadows = 0.35f; } }));
        if (p95 - p5 < 120 && params.contrast < 0.15f)
            out.add(new Tip("The light is flat, so the photo looks a little grey.", "Contrast +20, Clarity +15",
                    new Runnable() { public void run() { params.contrast = 0.2f; params.clarity = 0.15f; } }));
        if (Math.abs(auto.temp) > 0.15f || Math.abs(auto.tint) > 0.12f) {
            String cast = auto.temp > 0.15f ? "yellow-orange" : auto.temp < -0.15f ? "blue" : auto.tint > 0 ? "magenta" : "green";
            out.add(new Tip("There's a " + cast + " cast. Neutral white balance takes it out (keep it if it's the mood you want).", "Fix white balance",
                    new Runnable() { public void run() { params.temp = auto.temp; params.tint = auto.tint; } }));
        }
        if (sat < 0.18f && sat > 0.04f && params.vibrance < 0.2f)
            out.add(new Tip("Colours are muted. Vibrance lifts the dull colours and leaves skin alone.", "Vibrance +30",
                    new Runnable() { public void run() { params.vibrance = 0.3f; } }));
        final float tilt = AutoEdit.straighten(rotatedSmall(), thumbBase.getWidth(), thumbBase.getHeight());
        if (Math.abs(tilt) >= 0.5f && Math.abs(params.angle - tilt) > 0.3f)
            out.add(new Tip(String.format(Locale.US, "The horizon leans %.1f°.", Math.abs(tilt)), "Straighten",
                    new Runnable() { public void run() { params.angle = tilt; } }));
        if (params.look == null) {
            final List<Looks.Look> sug = Looks.suggest(a, small, smallW, smallH, 2);
            if (!sug.isEmpty()) {
                final Looks.Look l = sug.get(0);
                Looks.ensure(a, l);
                out.add(new Tip("A look that suits this photo: " + l.name + ". " + l.description, "Try " + l.name,
                        new Runnable() { public void run() { params.look = l.name; params.lookMix = 0.8f; applyLook(); } }));
            }
        }
        return out;
    }

    private int[] rotatedSmall() {
        int w = thumbBase.getWidth(), h = thumbBase.getHeight();
        int[] px = new int[w * h];
        thumbBase.getPixels(px, 0, w, 0, 0, w, h);
        return px;
    }

    private static float pct(int[] hist, int n, float f) {
        int want = (int) (n * f), acc = 0;
        for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc >= want) return i; }
        return 255;
    }

    private void tipsPanel(LinearLayout col) {
        TextView h = Ui.text(a, 13, Ui.SECONDARY, true);
        h.setText(tips.isEmpty() ? "Nothing stands out: this photo is well balanced. Try Auto or a look." : "Tips for this photo");
        h.setPadding(dp(2), dp(4), 0, dp(6));
        col.addView(h);
        for (final Tip t : tips) {
            LinearLayout card = Ui.row(a);
            card.setBackground(Ui.round(Ui.SURFACE, dp(18)));
            card.setPadding(dp(14), dp(10), dp(8), dp(10));
            TextView tx = Ui.text(a, 13.5f, Ui.TEXT, false);
            tx.setText(t.text);
            tx.setLineSpacing(0, 1.25f);
            card.addView(tx, Ui.weight(1));
            TextView go = Ui.link(a, t.action, Ui.MARKER);
            go.setPadding(dp(10), 0, dp(8), 0);
            go.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { t.apply.run(); push(); remember(); tips = tipsFor(); showTab("Tips"); }
            });
            card.addView(go);
            LinearLayout.LayoutParams lp = Ui.lp(Ui.MATCH, Ui.WRAP);
            lp.bottomMargin = dp(8);
            col.addView(card, lp);
        }
        if (tips.size() > 1) {
            button(actions(col), "Apply all tips", true, new Runnable() {
                public void run() { for (Tip t : tips) t.apply.run(); push(); remember(); tips = tipsFor(); showTab("Tips"); }
            });
        }
    }

    // ---------------------------------------------------------------- auto, crop

    private void autoPanel(LinearLayout col) {
        TextView h = Ui.text(a, 13, Ui.SECONDARY, false);
        h.setText("Sets light and colour from this photo's own histogram. Everything stays adjustable.");
        h.setLineSpacing(0, 1.25f);
        col.addView(h);
        button(actions(col), "Auto edit", true, new Runnable() {
            public void run() { AutoEdit.apply(params, small); push(); remember(); a.toast("Auto edit applied. Adjust anything from here"); }
        });
        LinearLayout r = actions(col);
        button(r, "Auto straighten", false, new Runnable() {
            public void run() {
                float t = AutoEdit.straighten(rotatedSmall(), thumbBase.getWidth(), thumbBase.getHeight());
                if (t == 0) { a.toast("No clear horizon or verticals to level by"); return; }
                params.angle = t; push(); remember();
                a.toast(String.format(Locale.US, "Turned %.1f°", t));
            }
        });
        button(r, "Auto look", false, new Runnable() {
            public void run() {
                List<Looks.Look> s = Looks.suggest(a, small, smallW, smallH, 1);
                if (s.isEmpty()) return;
                params.look = s.get(0).name; params.lookMix = 0.8f; applyLook(); push(); remember();
                a.toast("Look: " + params.look);
            }
        });
    }

    private void cropPanel(LinearLayout col) {
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.row(a);
        hs.addView(row);
        for (final String asp : EditParams.ASPECTS) {
            TextView c = Ui.chip(a, asp);
            c.setMinHeight(dp(40));
            boolean on = asp.equals(params.aspect);
            if (on) { c.setBackground(Ui.round(Ui.MARKER, dp(26))); c.setTextColor(Ui.ON_MARKER); }
            c.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { params.aspect = asp; params.panX = params.panY = 0; push(); remember(); showTab("Crop"); }
            });
            LinearLayout.LayoutParams lp = Ui.lp(Ui.WRAP, Ui.WRAP);
            lp.rightMargin = dp(8);
            row.addView(c, lp);
        }
        col.addView(hs);
        slider(col, "Straighten", -15, 15, 0, "°", new Get() { public float get() { return params.angle; } public void set(float v) { params.angle = v; } });
        slider(col, "Zoom", 1, 3, 1, "×", new Get() { public float get() { return params.zoom; } public void set(float v) { params.zoom = v; } });
        LinearLayout r = actions(col);
        button(r, "Rotate", false, new Runnable() { public void run() { params.quarter = (params.quarter + 1) % 4; push(); remember(); } });
        button(r, "Mirror", false, new Runnable() { public void run() { params.flip = !params.flip; push(); remember(); } });
        button(r, "Auto level", false, new Runnable() {
            public void run() {
                float t = AutoEdit.straighten(rotatedSmall(), thumbBase.getWidth(), thumbBase.getHeight());
                if (t == 0) { a.toast("No clear horizon or verticals to level by"); return; }
                params.angle = t; push(); remember(); showTab("Crop");
            }
        });
        TextView hint = Ui.text(a, 12, Ui.SECONDARY, false);
        hint.setText("Drag the photo to move the crop.");
        hint.setPadding(dp(2), dp(8), 0, 0);
        col.addView(hint);
    }

    // ---------------------------------------------------------------- looks

    private void looksPanel(LinearLayout col) {
        Looks.Look cur = Looks.get(a, params.look);
        TextView h = Ui.text(a, 13, Ui.SECONDARY, false);
        h.setText(cur == null ? "Tap a look. Suggestions for this photo come first." : cur.name + ": " + cur.description);
        h.setLineSpacing(0, 1.25f);
        col.addView(h);
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        final LinearLayout strip = Ui.row(a);
        strip.setPadding(0, dp(8), 0, dp(4));
        hs.addView(strip);
        col.addView(hs);
        List<Looks.Look> order = new ArrayList<Looks.Look>();
        if (small != null) order.addAll(Looks.suggest(a, small, smallW, smallH, 3));
        for (Looks.Look l : Looks.all(a)) if (!order.contains(l)) order.add(l);
        strip.addView(lookCard(null));
        for (Looks.Look l : order) strip.addView(lookCard(l));
        if (cur != null)
            slider(col, "Strength", 0, 1, 1, "%", new Get() { public float get() { return params.lookMix; } public void set(float v) { params.lookMix = v; } });
        LinearLayout r = actions(col);
        button(r, "Browse all looks", false, new Runnable() {
            public void run() {
                new LooksPage(a, params.look, new LooksPage.Chosen() {
                    public void chose(String name) { params.look = name; if (params.lookMix == 0) params.lookMix = 1; applyLook(); push(); remember(); showTab("Looks"); }
                }).show();
            }
        });
    }

    private View lookCard(final Looks.Look l) {
        LinearLayout c = Ui.column(a);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        final ImageView iv = new ImageView(a);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        boolean on = l == null ? params.look == null : l.name.equals(params.look);
        iv.setBackground(Ui.round(on ? Ui.MARKER : Ui.SURFACE, dp(12)));
        iv.setPadding(dp(3), dp(3), dp(3), dp(3));
        iv.setClipToOutline(true);
        c.addView(iv, Ui.lp(dp(76), dp(76)));
        TextView t = Ui.text(a, 11.5f, on ? Ui.MARKER : Ui.TEXT, on);
        t.setText(l == null ? "None" : l.name);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setMaxWidth(dp(80));
        t.setPadding(0, dp(4), 0, 0);
        c.addView(t);
        LinearLayout.LayoutParams lp = Ui.lp(Ui.WRAP, Ui.WRAP);
        lp.rightMargin = dp(10);
        c.setLayoutParams(lp);
        if (thumbBase != null) {
            new Thread(new Runnable() {
                public void run() {
                    final Bitmap b = lookThumb(l);
                    ui.post(new Runnable() { public void run() { iv.setImageBitmap(b); } });
                }
            }).start();
        }
        c.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                params.look = l == null ? null : l.name;
                if (params.lookMix == 0) params.lookMix = 1;
                applyLook(); push(); remember(); showTab("Looks");
            }
        });
        return c;
    }

    private final java.util.Map<String, Bitmap> lookThumbs = new java.util.HashMap<String, Bitmap>();

    private Bitmap lookThumb(Looks.Look l) {
        String k = l == null ? "" : l.name;
        synchronized (lookThumbs) { if (lookThumbs.containsKey(k)) return lookThumbs.get(k); }
        int w = thumbBase.getWidth(), h = thumbBase.getHeight();
        float sc = 96f / Math.min(w, h);
        Bitmap s = Bitmap.createScaledBitmap(thumbBase, Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc)), true);
        if (l != null) {
            Looks.ensure(a, l);
            int[] px = new int[s.getWidth() * s.getHeight()];
            s.getPixels(px, 0, s.getWidth(), 0, 0, s.getWidth(), s.getHeight());
            px = Looks.preview(l, px);
            s = Bitmap.createBitmap(px, s.getWidth(), s.getHeight(), Bitmap.Config.ARGB_8888);
        }
        synchronized (lookThumbs) { lookThumbs.put(k, s); }
        return s;
    }

    // ---------------------------------------------------------------- presets

    private static final String[][] BUILT_IN = {
            { "Natural", "{\"contrast\":0.1,\"vibrance\":0.15,\"clarity\":0.05}" },
            { "Punchy", "{\"contrast\":0.35,\"vibrance\":0.3,\"clarity\":0.25,\"blacks\":0.1}" },
            { "Soft", "{\"contrast\":-0.15,\"highlights\":-0.3,\"shadows\":0.3,\"clarity\":-0.2}" },
            { "Moody", "{\"exposure\":-0.3,\"contrast\":0.25,\"saturation\":-0.25,\"vignette\":-0.35,\"look\":\"Moody\",\"lookMix\":0.7}" },
            { "Bright and airy", "{\"exposure\":0.4,\"shadows\":0.4,\"contrast\":-0.15,\"look\":\"Airy\",\"lookMix\":0.7}" },
            { "Classic B&W", "{\"contrast\":0.3,\"clarity\":0.2,\"look\":\"Mono Contrast\",\"lookMix\":1}" },
    };

    private void presetsPanel(LinearLayout col) {
        TextView h = Ui.text(a, 13, Ui.SECONDARY, false);
        h.setText("Presets set light, colour, effects and the look. Crop stays as it is.");
        h.setLineSpacing(0, 1.25f);
        col.addView(h);
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.row(a);
        row.setPadding(0, dp(8), 0, dp(4));
        hs.addView(row);
        col.addView(hs);
        for (String[] b : BUILT_IN) presetChip(row, b[0], b[1], false);
        try {
            JSONArray u = new JSONArray(a.store.str("presets") == null ? "[]" : a.store.str("presets"));
            for (int i = 0; i < u.length(); i++) presetChip(row, u.getJSONObject(i).getString("name"), u.getJSONObject(i).getString("params"), true);
        } catch (Exception ignored) {}
        LinearLayout r = actions(col);
        button(r, "Save as preset", false, new Runnable() { public void run() { savePreset(); } });
        button(r, "Copy edits", false, new Runnable() {
            public void run() {
                try { a.store.setStr("clipboardEdit", params.json().toString()); a.toast("Copied. Paste them in another photo's editor"); } catch (Exception ignored) {}
            }
        });
        if (a.store.str("clipboardEdit") != null)
            button(r, "Paste", false, new Runnable() {
                public void run() {
                    try { params.copyLookFrom(EditParams.of(new JSONObject(a.store.str("clipboardEdit")))); applyLook(); push(); remember(); } catch (Exception ignored) {}
                }
            });
    }

    private void presetChip(LinearLayout row, final String name, final String json, final boolean mine) {
        TextView c = Ui.chip(a, name);
        c.setMinHeight(dp(42));
        c.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    EditParams p2 = EditParams.of(new JSONObject(json));
                    params.copyLookFrom(p2);
                    applyLook(); push(); remember();
                } catch (Exception ignored) {}
            }
        });
        if (mine) c.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                Page.ask(a, "Delete the preset " + name + "?", null, "Delete", true, new Runnable() {
                    public void run() { removePreset(name); showTab("Presets"); }
                }, "Cancel", null);
                return true;
            }
        });
        LinearLayout.LayoutParams lp = Ui.lp(Ui.WRAP, Ui.WRAP);
        lp.rightMargin = dp(8);
        row.addView(c, lp);
    }

    private void savePreset() {
        Page.choose(a, "Save as preset", new String[] { "Name it after this photo (" + p.base + ")", "Name it by date" }, null, new Page.Pick() {
            public void picked(int w) {
                String name = w == 0 ? p.base : new java.text.SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(new java.util.Date());
                try {
                    JSONArray u = new JSONArray(a.store.str("presets") == null ? "[]" : a.store.str("presets"));
                    JSONObject o = new JSONObject();
                    EditParams only = new EditParams();
                    only.copyLookFrom(params);
                    o.put("name", name);
                    o.put("params", only.json().toString());
                    u.put(o);
                    a.store.setStr("presets", u.toString());
                    a.toast("Saved the preset " + name + ". Long-press it to delete");
                    showTab("Presets");
                } catch (Exception ignored) {}
            }
        });
    }

    private void removePreset(String name) {
        try {
            JSONArray u = new JSONArray(a.store.str("presets")), out = new JSONArray();
            for (int i = 0; i < u.length(); i++) if (!u.getJSONObject(i).getString("name").equals(name)) out.put(u.get(i));
            a.store.setStr("presets", out.toString());
        } catch (Exception ignored) {}
    }

    // ---------------------------------------------------------------- slider

    /** A slider in AlphaLink's look: name and value above, a track with the centre marked. Double-tap resets. */
    static final class Slider extends View {
        interface Change { void changed(float v, boolean done); }

        private final String label, unit;
        private final float min, max, def;
        private float value;
        private final Change cb;
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), val = new Paint(Paint.ANTI_ALIAS_FLAG), track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.view.GestureDetector taps;
        private boolean dragging;

        Slider(android.content.Context c, String label, float min, float max, float def, String unit, float value, Change cb) {
            super(c);
            this.label = label; this.min = min; this.max = max; this.def = def; this.unit = unit; this.value = value; this.cb = cb;
            float d = c.getResources().getDisplayMetrics().density;
            text.setColor(Ui.TEXT); text.setTextSize(14 * d);
            val.setTextSize(13 * d); val.setTextAlign(Paint.Align.RIGHT); val.setFakeBoldText(true);
            track.setColor(Ui.LINE); track.setStrokeWidth(3 * d); track.setStrokeCap(Paint.Cap.ROUND);
            fill.setColor(Ui.MARKER); fill.setStrokeWidth(3 * d); fill.setStrokeCap(Paint.Cap.ROUND);
            taps = new android.view.GestureDetector(c, new android.view.GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDoubleTap(MotionEvent e) { set(Slider.this.def, true); return true; }
            });
            setContentDescription(label);
        }

        private String shown() {
            if (unit.equals("ev")) return String.format(Locale.US, "%+.1f", value);
            if (unit.equals("°")) return String.format(Locale.US, "%+.1f°", value);
            if (unit.equals("×")) return String.format(Locale.US, "%.1f×", value);
            int pct = Math.round(value * 100);
            return min < 0 ? String.format(Locale.US, "%+d", pct) : String.valueOf(pct);
        }

        private float pad() { return 10 * getResources().getDisplayMetrics().density; }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density, w = getWidth(), p = pad();
            c.drawText(label, p, 20 * d, text);
            val.setColor(Math.abs(value - def) > 1e-3 ? Ui.MARKER : Ui.SECONDARY);
            c.drawText(shown(), w - p, 20 * d, val);
            float y = 42 * d, x0 = p, x1 = w - p;
            c.drawLine(x0, y, x1, y, track);
            float zero = x0 + (x1 - x0) * (def - min) / (max - min);
            float at = x0 + (x1 - x0) * (value - min) / (max - min);
            c.drawLine(zero, y - 6 * d, zero, y + 6 * d, track);
            c.drawLine(zero, y, at, y, fill);
            c.drawCircle(at, y, (dragging ? 11 : 9) * d, fill);
        }

        private void set(float v, boolean done) {
            float step = unit.equals("ev") ? 0.05f : unit.equals("°") ? 0.1f : 0.01f;
            v = Math.round(v / step) * step;
            v = v < min ? min : v > max ? max : v;
            float near = (max - min) * 0.02f; // a gentle stop at the middle
            if (Math.abs(v - def) < near && Math.abs(value - def) >= near) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            if (Math.abs(v - def) < near * 0.5f) v = def;
            value = v;
            invalidate();
            cb.changed(v, done);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (taps.onTouchEvent(e)) return true;
            float p = pad(), w = getWidth();
            float v = min + (max - min) * (e.getX() - p) / (w - 2 * p);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    dragging = true;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    set(v, false);
                    return true;
                case MotionEvent.ACTION_UP:
                    dragging = false;
                    set(v, true);
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    invalidate();
                    cb.changed(value, true);
                    return true;
            }
            return false;
        }
    }
}
