package com.instanttransfer.phone;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Renders AlphaLink's own screens to PNGs and shares them, so the design can be reviewed without
 * the phone being in front of anyone. Every screen is drawn from the live UI code: the screen on
 * top of the app right now, plus each settings and tool page laid out off-screen at full height.
 * (The editor isn't included: it draws on the GPU, which a view snapshot can't capture.)
 */
final class ScreenCapture {
    private ScreenCapture() {}

    interface Make { Page page(); }

    static void run(final MainActivity a) {
        a.toast("Rendering the screens...");
        final int w = a.getResources().getDisplayMetrics().widthPixels;
        final int screenH = a.getResources().getDisplayMetrics().heightPixels;
        final int maxH = screenH * 4;   // allow a long page, but cap it
        new Thread(new Runnable() {
            public void run() {
                final List<Uri> uris = new ArrayList<Uri>();
                // the live screen behind About (the gallery, or the tap screen)
                try {
                    View decor = a.getWindow().getDecorView();
                    if (decor.getWidth() > 0) {
                        Bitmap b = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
                        decor.draw(new Canvas(b));
                        add(a, uris, "00-current-screen", b);
                    }
                } catch (Throwable ignored) {}

                String[][] names = {
                        { "Settings" }, { "Getting shots" }, { "Gallery" }, { "Location" },
                        { "Connection" }, { "Battery" }, { "Updates" },
                        { "Cameras" }, { "Camera Wi-Fi" }, { "Filter" }, { "Looks" }, { "Look packs" }, { "About" },
                };
                int i = 1;
                for (String[] n : names) {
                    final String name = n[0];
                    final Page[] page = { null };
                    final Object lock = new Object();
                    // pages touch views, so build them on the UI thread
                    a.runOnUiThread(new Runnable() {
                        public void run() {
                            synchronized (lock) { page[0] = build(a, name); lock.notifyAll(); }
                        }
                    });
                    synchronized (lock) {
                        try { while (page[0] == null) lock.wait(2000); } catch (InterruptedException e) { break; }
                    }
                    if (page[0] == null) continue;
                    final Page p = page[0];
                    final Bitmap[] out = { null };
                    final Object lock2 = new Object();
                    a.runOnUiThread(new Runnable() {
                        public void run() {
                            Bitmap b = null;
                            try { b = p.snapshot(w, maxH); } catch (Throwable ignored) {}
                            synchronized (lock2) { out[0] = b == null ? NONE : b; lock2.notifyAll(); }
                        }
                    });
                    synchronized (lock2) {
                        try { while (out[0] == null) lock2.wait(4000); } catch (InterruptedException e) { break; }
                    }
                    if (out[0] != null && out[0] != NONE)
                        add(a, uris, String.format(java.util.Locale.US, "%02d-%s", i, name.toLowerCase(java.util.Locale.US).replace(' ', '-')), out[0]);
                    i++;
                }

                a.runOnUiThread(new Runnable() {
                    public void run() {
                        if (uris.isEmpty()) { a.toast("Couldn't render the screens"); return; }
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

    private static final Bitmap NONE = Bitmap.createBitmap(1, 1, Bitmap.Config.ALPHA_8);

    /** Builds a page by name with whatever data exists (empty states are fine to review). */
    private static Page build(MainActivity a, String name) {
        try {
            if (name.equals("Settings")) return new SettingsScreen(a);
            if (name.equals("Cameras")) return new Pages.CamerasPage(a);
            if (name.equals("Camera Wi-Fi")) return new Pages.Wifi(a);
            if (name.equals("Filter")) return new Pages.Filter(a);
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
