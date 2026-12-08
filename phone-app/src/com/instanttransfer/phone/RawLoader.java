package com.instanttransfer.phone;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/**
 * Gets a shot's ARW (from the phone if already imported, otherwise from the camera into a small
 * cache) and develops it to a full-resolution bitmap with RawDeveloper, off the main thread.
 */
public class RawLoader {
    public interface Callback {
        void progress(String text);
        void done(Bitmap b, int width);
        void failed(String why);
    }

    private static final int KEEP = 3; // RAW files kept in the cache

    public static void load(final MainActivity a, final Photo p, final Callback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            public void run() {
                ParcelFileDescriptor pfd = null;
                FileInputStream in = null;
                try {
                    ByteBuffer buf;
                    Uri imported = a.store.importedUri(p.id + ".ARW");
                    if (imported != null) {
                        pfd = a.getContentResolver().openFileDescriptor(imported, "r");
                        in = new FileInputStream(pfd.getFileDescriptor());
                    } else {
                        File f = fetch(a, p, main, cb);
                        in = new FileInputStream(f);
                    }
                    FileChannel ch = in.getChannel();
                    try {
                        buf = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size());
                    } catch (IOException mapFailed) {
                        // some storage providers can't be memory-mapped: read it into memory instead
                        buf = ByteBuffer.allocate((int) ch.size());
                        ch.position(0);
                        while (buf.hasRemaining() && ch.read(buf) > 0) {}
                        buf.flip();
                    }

                    post(main, cb, "Developing RAW");
                    final Bitmap[] out = new Bitmap[1];
                    final int[] width = new int[1];
                    RawDeveloper.develop(buf, new RawDeveloper.JpegDecoder() {
                        public int[] decode(byte[] jpeg, int[] wh) {
                            Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
                            if (b == null) return null;
                            wh[0] = b.getWidth();
                            wh[1] = b.getHeight();
                            int[] px = new int[wh[0] * wh[1]];
                            b.getPixels(px, 0, wh[0], 0, 0, wh[0], wh[1]);
                            b.recycle();
                            return px;
                        }
                    }, new RawDeveloper.RowSink() {
                        int lastPct = -1;
                        int h;

                        public void begin(int w, int hh) {
                            h = hh;
                            width[0] = w;
                            out[0] = Bitmap.createBitmap(w, hh, Bitmap.Config.RGB_565);
                        }

                        public void rows(int y, int count, int[] argb, int w) {
                            out[0].setPixels(argb, 0, w, 0, y, w, count);
                            int pct = (y + count) * 100 / h;
                            if (pct / 10 != lastPct / 10) {
                                lastPct = pct;
                                post(main, cb, "Developing RAW " + pct + "%");
                            }
                        }
                    });
                    final Bitmap b = out[0];
                    main.post(new Runnable() { public void run() { cb.done(b, width[0]); } });
                } catch (final Throwable t) {
                    final String why = t instanceof OutOfMemoryError ? "not enough memory"
                            : t.getMessage() == null ? t.toString() : t.getMessage();
                    main.post(new Runnable() { public void run() { cb.failed(why); } });
                } finally {
                    try { if (in != null) in.close(); } catch (IOException ignored) {}
                    try { if (pfd != null) pfd.close(); } catch (IOException ignored) {}
                }
            }
        }, "raw-develop").start();
    }

    public interface LinearCallback {
        void progress(String text);
        void done(RawDeveloper.LinearImage img);
        void failed(String why);
    }

    /** The same, on the calling thread (saving many shots at once). */
    static RawDeveloper.LinearImage linearNow(MainActivity a, Photo p) throws Exception {
        if (p.isDng()) return phoneDng(a, p);
        Handler main = new Handler(Looper.getMainLooper());
        Callback quiet = new Callback() {
            public void progress(String t) {}
            public void done(Bitmap b, int w) {}
            public void failed(String w) {}
        };
        ParcelFileDescriptor pfd = null;
        FileInputStream in = null;
        try {
            Uri imported = a.store.importedUri(p.id + ".ARW");
            if (imported != null) {
                pfd = a.getContentResolver().openFileDescriptor(imported, "r");
                in = new FileInputStream(pfd.getFileDescriptor());
            } else {
                in = new FileInputStream(fetch(a, p, main, quiet));
            }
            FileChannel ch = in.getChannel();
            ByteBuffer buf;
            try {
                buf = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size());
            } catch (IOException mapFailed) {
                buf = ByteBuffer.allocate((int) ch.size());
                ch.position(0);
                while (buf.hasRemaining() && ch.read(buf) > 0) {}
                buf.flip();
            }
            RawDeveloper.LinearImage img = RawDeveloper.developLinear(buf, DngWriter.COLOR_MATRIX, null);
            img.makeBitmaps();
            return img;
        } finally {
            try { if (in != null) in.close(); } catch (IOException ignored) {}
            try { if (pfd != null) pfd.close(); } catch (IOException ignored) {}
        }
    }

    /** The RAW in full range for the editor (linear light, highlights kept). */
    public static void loadLinear(final MainActivity a, final Photo p, final LinearCallback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        final Callback relay = new Callback() {
            public void progress(String t) { cb.progress(t); }
            public void done(Bitmap b, int w) {}
            public void failed(String w) { cb.failed(w); }
        };
        new Thread(new Runnable() {
            public void run() {
                if (p.isDng()) { // a phone's RAW, developed by LibRaw
                    try {
                        post(main, relay, "Reading the DNG");
                        final RawDeveloper.LinearImage img = phoneDng(a, p);
                        main.post(new Runnable() { public void run() { cb.done(img); } });
                    } catch (final Throwable t) {
                        final String why = t instanceof OutOfMemoryError ? "not enough memory" : t.getMessage() == null ? t.toString() : t.getMessage();
                        main.post(new Runnable() { public void run() { cb.failed(why); } });
                    }
                    return;
                }
                ParcelFileDescriptor pfd = null;
                FileInputStream in = null;
                try {
                    Uri imported = a.store.importedUri(p.id + ".ARW");
                    if (imported != null) {
                        pfd = a.getContentResolver().openFileDescriptor(imported, "r");
                        in = new FileInputStream(pfd.getFileDescriptor());
                    } else {
                        in = new FileInputStream(fetch(a, p, main, relay));
                    }
                    FileChannel ch = in.getChannel();
                    ByteBuffer buf;
                    try {
                        buf = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size());
                    } catch (IOException mapFailed) {
                        buf = ByteBuffer.allocate((int) ch.size());
                        ch.position(0);
                        while (buf.hasRemaining() && ch.read(buf) > 0) {}
                        buf.flip();
                    }
                    final RawDeveloper.LinearImage img = RawDeveloper.developLinear(buf, DngWriter.COLOR_MATRIX, new RawDeveloper.Progress() {
                        public void at(int pct) { post(main, relay, "Reading the RAW " + pct + "%"); }
                    });
                    img.makeBitmaps();
                    main.post(new Runnable() { public void run() { cb.done(img); } });
                } catch (final Throwable t) {
                    final String why = t instanceof OutOfMemoryError ? "not enough memory" : t.getMessage() == null ? t.toString() : t.getMessage();
                    main.post(new Runnable() { public void run() { cb.failed(why); } });
                } finally {
                    try { if (in != null) in.close(); } catch (IOException ignored) {}
                    try { if (pfd != null) pfd.close(); } catch (IOException ignored) {}
                }
            }
        }, "raw-linear").start();
    }

    /** A DNG picked from this phone, developed with its full range. */
    static RawDeveloper.LinearImage phoneDng(MainActivity a, Photo p) throws Exception {
        Uri u = a.store.importedUri(p.id + ".JPG");
        if (u == null) throw new IOException("The DNG isn't on this phone any more");
        ParcelFileDescriptor pfd = a.getContentResolver().openFileDescriptor(u, "r");
        if (pfd == null) throw new IOException("The DNG isn't on this phone any more");
        FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
        try {
            FileChannel ch = in.getChannel();
            ByteBuffer buf;
            try {
                buf = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size());
            } catch (IOException mapFailed) { // not a plain file (a cloud picture): read it whole
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                InputStream s = a.getContentResolver().openInputStream(u);
                try {
                    byte[] b = new byte[1 << 16];
                    for (int n; (n = s.read(b)) > 0; ) bo.write(b, 0, n);
                } finally { s.close(); }
                byte[] all = bo.toByteArray();
                buf = ByteBuffer.allocateDirect(all.length);
                buf.put(all);
                buf.flip();
            }
            RawDeveloper.LinearImage img = NativeRaw.developLinear(buf);
            img.makeBitmaps();
            return img;
        } finally {
            try { in.close(); } catch (IOException ignored) {}
            try { pfd.close(); } catch (IOException ignored) {}
        }
    }

    private static void post(Handler main, final Callback cb, final String s) {
        main.post(new Runnable() { public void run() { cb.progress(s); } });
    }

    /** Downloads the ARW into the cache (or reuses it), reporting progress. */
    /** The ARW in the cache, downloading it first if needed (progress goes to cb). */
    static File arw(MainActivity a, Photo p, Handler main, Callback cb) throws IOException {
        return fetch(a, p, main, cb);
    }

    /**
     * The kept copy's name: the camera, folder, name and time of the shot, since two cameras (or
     * one whose numbering started again) can have the same file name, and RAWs of one size.
     */
    static String cacheName(Photo p) {
        return (p.cam + "_" + p.folder + "_" + p.base + "_" + Long.toHexString(p.time)).replaceAll("[^A-Za-z0-9_.-]", "_") + ".ARW";
    }

    /** The RAW can be opened now: cached, on the phone, or on the connected camera. */
    static boolean reachable(MainActivity a, Photo p) {
        if (p.isDng()) return a.thumbs.localJpeg(p) != null;
        if (!p.hasRaw()) return false;
        File f = new File(new File(a.getCacheDir(), "raw"), RawLoader.cacheName(p));
        return (f.exists() && f.length() == p.raw) || a.thumbs.localRaw(p) != null || a.thumbs.live(p);
    }

    private static File fetch(MainActivity a, Photo p, Handler main, Callback cb) throws IOException {
        File dir = new File(a.getCacheDir(), "raw");
        dir.mkdirs();
        File f = new File(dir, RawLoader.cacheName(p));
        if (f.exists() && f.length() == p.raw) {
            f.setLastModified(System.currentTimeMillis());
            return f;
        }
        File part = new File(dir, f.getName() + ".part");
        Uri onPhone = a.thumbs.localRaw(p);
        if (onPhone != null) { // already on the phone: no camera needed
            post(main, cb, "Loading RAW");
            InputStream in = a.getContentResolver().openInputStream(onPhone);
            OutputStream out = new FileOutputStream(part);
            try {
                byte[] buf = new byte[1 << 20];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } finally {
                out.close();
                in.close();
            }
            if (!part.renameTo(f)) throw new IOException("Couldn't save the RAW to the cache");
            trim(dir);
            return f;
        }
        if (!a.thumbs.live(p)) throw new IOException("The RAW isn't on this phone. Connect to the camera, or get the RAW first");
        final UsbCamera usb = Hub.usb;
        if (usb != null && p.cam.equals(usb.cam)) { // on the cable
            final Callback fcb = cb;
            final Handler fmain = main;
            OutputStream out = new java.io.BufferedOutputStream(new FileOutputStream(part), 1 << 20);
            try {
                usb.copy(p.folder, p.base + ".ARW", out, new UsbPtp.Progress() {
                    int lastPct = -1;
                    public void at(long done, long total) {
                        int pct = total > 0 ? (int) (done * 100 / total) : 0;
                        if (pct / 5 != lastPct / 5) { lastPct = pct; post(fmain, fcb, String.format(Locale.US, "Loading RAW %d%%", pct)); }
                    }
                });
            } finally {
                out.close();
            }
            if (part.length() != p.raw) { part.delete(); throw new IOException("The RAW came in short"); }
            if (!part.renameTo(f)) throw new IOException("Couldn't save the RAW to the cache");
            trim(dir);
            return f;
        }
        HttpURLConnection c = a.link.open("/file/" + p.folder + "/" + p.base + ".ARW", 30000);
        c.setRequestProperty("Accept-Encoding", "identity");
        try {
            if (c.getResponseCode() != 200) throw new IOException("Camera answered HTTP " + c.getResponseCode());
            InputStream in = c.getInputStream();
            OutputStream out = new FileOutputStream(part);
            byte[] buf = new byte[256 * 1024];
            long done = 0;
            int n, lastPct = -1;
            try {
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    int pct = p.raw > 0 ? (int) (done * 100 / p.raw) : 0;
                    if (pct / 5 != lastPct / 5) {
                        lastPct = pct;
                        post(main, cb, String.format(Locale.US, "Loading RAW %d%%", pct));
                    }
                }
            } finally {
                out.close();
                in.close();
            }
            if (done != p.raw) throw new IOException("RAW transfer cut short");
        } finally {
            c.disconnect();
        }
        if (!part.renameTo(f)) throw new IOException("Couldn't save the RAW to the cache");
        trim(dir);
        return f;
    }

    private static void trim(File dir) {
        File[] all = dir.listFiles();
        if (all == null || all.length <= KEEP) return;
        Arrays.sort(all, new Comparator<File>() {
            public int compare(File x, File y) { return Long.compare(y.lastModified(), x.lastModified()); }
        });
        for (int i = KEEP; i < all.length; i++) all[i].delete();
    }
}
