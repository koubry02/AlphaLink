package com.instanttransfer.phone;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.View;
import android.view.Window;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Captures AlphaLink's screens as PNGs and shares them, so the design can be reviewed away from
 * the phone. It walks through the app by itself: the library, selecting, the camera and filter
 * sheets, the viewer and the editor on the newest shot, then each settings and tool page. Screens
 * are copied from their windows (PixelCopy), so the editor's GPU drawing comes out too; sheets
 * are drawn over the dimmed screen behind them. Long pages are drawn whole, off-screen. Nothing is
 * changed: what it opens it closes, and a selection it makes is cleared.
 */
final class ScreenCapture {
    private ScreenCapture() {}

    /** Opens a screen and returns its window (null: the activity's own), or null to skip it. */
    interface Open { Dialog open(); }

    private static final class Step {
        final String name;
        final Open open;
        final long waitMs;
        boolean keep; // leave it open for the next step
        Step(String name, long waitMs, Open open) { this.name = name; this.waitMs = waitMs; this.open = open; }
        Step kept() { keep = true; return this; }
    }

    private static final Dialog ACTIVITY = null;

    static void run(final MainActivity a) {
        a.toast("Capturing the screens. Leave the phone for a moment");
        final int w = a.getResources().getDisplayMetrics().widthPixels;
        final int maxH = a.getResources().getDisplayMetrics().heightPixels * 4;
        final List<Step> steps = new ArrayList<Step>();
        steps.add(new Step("library", 600, new Open() { public Dialog open() { a.selected.clear(); a.refreshGrid(); a.scrollToTop(); return ACTIVITY; } }));
        steps.add(new Step("library-selecting", 600, new Open() {
            public Dialog open() {
                for (int i = 0; i < Math.min(3, a.shown.size()); i++) a.selected.add(a.shown.get(i).id);
                a.refreshGrid();
                return ACTIVITY;
            }
        }));
        steps.add(new Step("camera-sheet", 700, new Open() { public Dialog open() { a.selected.clear(); a.refreshGrid(); return a.showCameraSheet().d; } }));
        steps.add(new Step("filter-sheet", 700, new Open() { public Dialog open() { return a.showFilters().d; } }));
        steps.add(new Step("get-which-files", 700, new Open() { public Dialog open() { return a.chooseFormat().d; } }));
        steps.add(new Step("viewer", 1800, new Open() {
            public Dialog open() {
                if (a.shown.isEmpty()) return null;
                Viewer v = new Viewer(a, 0);
                v.show();
                return v.dialog();
            }
        }));
        steps.add(new Step("edit-which-file", 700, new Open() {
            public Dialog open() { return Editor.whichFile(a, new Editor.Chose() { public void chose(boolean raw) {} }).showing(); }
        }));
        steps.add(new Step("editor", 3500, new Open() {
            public Dialog open() {
                for (Photo p : a.shown)
                    if (a.store.anyImported(p) || a.thumbs.live(p)) {
                        Editor.shown = null;
                        Editor.open(a, p, false);
                        return Editor.shown;
                    }
                return null;
            }
        }).kept());
        String[][] tools = { { "Light", "" }, { "Light", "demo" }, { "Colour", "" }, { "Looks", "" }, { "Auto", "" }, { "Crop", "" }, { "Masks", "" } };
        for (int t = 0; t < tools.length; t++) {
            final String[] tool = tools[t];
            Step st = new Step("editor-" + tool[0].toLowerCase(java.util.Locale.US) + (tool[1].length() > 0 ? "-drag" : ""), 900, new Open() {
                public Dialog open() {
                    if (Editor.current == null || Editor.shown == null || !Editor.shown.isShowing()) return null;
                    Editor.current.tool(null, false);
                    Editor.current.tool(tool[0], tool[1].length() > 0);
                    return Editor.shown;
                }
            });
            steps.add(t < tools.length - 1 ? st.kept() : st);
        }

        new Thread(new Runnable() {
            public void run() {
                final List<Uri> uris = new ArrayList<Uri>();
                int i = 1;
                for (final Step st : steps) {
                    final Dialog[] dlg = { null };
                    final boolean[] opened = { false };
                    onUi(a, new Runnable() {
                        public void run() {
                            try { dlg[0] = st.open.open(); opened[0] = true; } catch (Throwable ignored) {}
                        }
                    });
                    boolean activityOnly = st.name.startsWith("library");
                    if (!opened[0] || (dlg[0] == null && !activityOnly)) continue;
                    sleep(st.waitMs);
                    Bitmap b = capture(a, dlg[0]);
                    if (b != null) add(a, uris, String.format(java.util.Locale.US, "%02d-%s", i++, st.name), b);
                    onUi(a, new Runnable() {
                        public void run() {
                            if (dlg[0] != null && !st.keep) try { dlg[0].dismiss(); } catch (Throwable ignored) {}
                            a.selected.clear();
                            a.refreshGrid();
                        }
                    });
                    sleep(300);
                }

                // pages, drawn whole even when taller than the screen
                String[] names = { "Settings", "Getting shots", "Editing", "Gallery", "Location", "Connection", "Battery", "Updates", "Google Photos", "Feedback",
                        "Cameras", "Camera Wi-Fi", "Looks", "Look packs", "About" };
                for (final String name : names) {
                    final Bitmap[] out = { null };
                    onUi(a, new Runnable() {
                        public void run() {
                            try { Page p = build(a, name); if (p != null) out[0] = p.snapshot(w, maxH); } catch (Throwable ignored) {}
                        }
                    });
                    if (out[0] != null) add(a, uris, String.format(java.util.Locale.US, "%02d-%s", i++, name.toLowerCase(java.util.Locale.US).replace(' ', '-')), out[0]);
                }

                a.runOnUiThread(new Runnable() {
                    public void run() {
                        if (uris.isEmpty()) { a.toast("Couldn't capture the screens"); return; }
                        Intent share = new Intent(Intent.ACTION_SEND_MULTIPLE);
                        share.setType("image/png");
                        share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<Uri>(uris));
                        share.putExtra(Intent.EXTRA_SUBJECT, "AlphaLink screens " + Updates.installedVersion(a));
                        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        try {
                            a.startActivity(Intent.createChooser(share, "Send " + uris.size() + " screens"));
                        } catch (Throwable t) {
                            a.toast("Saved " + uris.size() + " screens to the app's cache");
                        }
                    }
                });
            }
        }, "screen-capture").start();
    }

    /**
     * The screen as you'd see it: the activity's window, and over it, dimmed, the dialog's window
     * at its place (a bottom sheet) or the dialog alone when it fills the screen.
     */
    private static Bitmap capture(MainActivity a, Dialog d) {
        Bitmap base = copy(a.getWindow());
        if (d == null || !d.isShowing()) return base;
        Window dw = d.getWindow();
        Bitmap top = dw == null ? null : copy(dw);
        if (top != null && d == Editor.shown && Editor.current != null) overlaySurface(a, top, Editor.current.surface());
        if (top == null) return base;
        if (base == null || top.getHeight() >= base.getHeight() - 4) { if (base != null) base.recycle(); return top; }
        Bitmap out = base.copy(Bitmap.Config.ARGB_8888, true);
        base.recycle();
        Canvas c = new Canvas(out);
        float dim = (dw.getAttributes().flags & android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0 ? dw.getAttributes().dimAmount : 0;
        if (dim > 0) c.drawColor(android.graphics.Color.argb(Math.round(255 * dim), 0, 0, 0));
        int[] at = new int[2];
        int[] origin = new int[2];
        try {
            dw.getDecorView().getLocationOnScreen(at);
            a.getWindow().getDecorView().getLocationOnScreen(origin);
        } catch (Throwable ignored) {}
        c.drawBitmap(top, at[0] - origin[0], at[1] - origin[1], null);
        top.recycle();
        return out;
    }

    /** A SurfaceView draws outside its window: copy it and lay it in its place. */
    private static void overlaySurface(MainActivity a, Bitmap onto, View v) {
        if (!(v instanceof android.view.SurfaceView) || v.getWidth() <= 0) return;
        final Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        final Object lock = new Object();
        final int[] result = { -1 };
        try {
            PixelCopy.request((android.view.SurfaceView) v, b, new PixelCopy.OnPixelCopyFinishedListener() {
                public void onPixelCopyFinished(int r) { synchronized (lock) { result[0] = r; lock.notifyAll(); } }
            }, new Handler(Looper.getMainLooper()));
        } catch (Throwable t) { return; }
        synchronized (lock) {
            long end = System.currentTimeMillis() + 2000;
            while (result[0] < 0 && System.currentTimeMillis() < end)
                try { lock.wait(200); } catch (InterruptedException e) { break; }
        }
        if (result[0] != PixelCopy.SUCCESS) { b.recycle(); return; }
        final int[] at = new int[2];
        v.getLocationInWindow(at);
        final Canvas c = new Canvas(onto);
        c.drawBitmap(b, at[0], at[1], null);
        b.recycle();
        // what floats over the photo (picker, tips, compare) is drawn again on top of it
        final android.view.ViewGroup stage = (android.view.ViewGroup) v.getParent();
        onUi(a, new Runnable() {
            public void run() {
                for (int k = 0; k < stage.getChildCount(); k++) {
                    View ch = stage.getChildAt(k);
                    if (ch == stage.getChildAt(0) || ch.getVisibility() != View.VISIBLE) continue;
                    c.save();
                    c.translate(at[0] + ch.getLeft(), at[1] + ch.getTop());
                    ch.draw(c);
                    c.restore();
                }
            }
        });
    }

    /** Copies a window's surface, GPU drawing included. Waits up to two seconds. */
    private static Bitmap copy(final Window win) {
        final View v = win.getDecorView();
        if (v.getWidth() <= 0 || v.getHeight() <= 0) return null;
        final Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        final Object lock = new Object();
        final int[] result = { -1 };
        try {
            PixelCopy.request(win, b, new PixelCopy.OnPixelCopyFinishedListener() {
                public void onPixelCopyFinished(int r) { synchronized (lock) { result[0] = r; lock.notifyAll(); } }
            }, new Handler(Looper.getMainLooper()));
        } catch (Throwable t) {
            return null;
        }
        synchronized (lock) {
            long end = System.currentTimeMillis() + 2000;
            while (result[0] < 0 && System.currentTimeMillis() < end)
                try { lock.wait(200); } catch (InterruptedException e) { break; }
        }
        if (result[0] != PixelCopy.SUCCESS) { b.recycle(); return null; }
        return b;
    }

    /** Runs on the UI thread and waits for it (up to five seconds). */
    private static void onUi(MainActivity a, final Runnable r) {
        final Object lock = new Object();
        final boolean[] done = { false };
        a.runOnUiThread(new Runnable() {
            public void run() {
                try { r.run(); } finally { synchronized (lock) { done[0] = true; lock.notifyAll(); } }
            }
        });
        synchronized (lock) {
            long end = System.currentTimeMillis() + 5000;
            while (!done[0] && System.currentTimeMillis() < end)
                try { lock.wait(200); } catch (InterruptedException e) { return; }
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    /** Builds a page by name with whatever data exists (empty states are fine to review). */
    private static Page build(MainActivity a, String name) {
        try {
            if (name.equals("Settings")) return new SettingsScreen(a);
            if (name.equals("Cameras")) return new Pages.CamerasPage(a);
            if (name.equals("Camera Wi-Fi")) return new Pages.Wifi(a);
            if (name.equals("Look packs")) return new PacksPage(a);
            if (name.equals("About")) return new SettingsScreen.About(a);
            if (name.equals("Looks")) return new LooksPage(a, null, new LooksPage.Chosen() { public void chose(String s) {} });
            // the rest are settings topics
            return new SettingsScreen.Topic(a, name, new SettingsScreen(a));
        } catch (Throwable t) {
            return null;
        }
    }

    private static void add(MainActivity a, List<Uri> uris, String name, Bitmap b) {
        try {
            File f = new File(ShareProvider.dir(a), name + ".png");
            FileOutputStream o = new FileOutputStream(f);
            try { b.compress(Bitmap.CompressFormat.PNG, 100, o); } finally { o.close(); }
            b.recycle();
            uris.add(ShareProvider.uriFor(f));
        } catch (Throwable ignored) {}
    }
}
