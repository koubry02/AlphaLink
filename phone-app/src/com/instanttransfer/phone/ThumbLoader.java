package com.instanttransfer.phone;

import android.graphics.Bitmap;
import android.net.Uri;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Loads thumbnails and previews from the camera in parallel, with a memory cache. */
public class ThumbLoader {
    private final CameraLink link;
    /** Grid and prefetch work, newest request first: whatever was scrolled to last is what's on screen. */
    private final ExecutorService pool = new java.util.concurrent.ThreadPoolExecutor(4, 4, 30, java.util.concurrent.TimeUnit.SECONDS,
            new java.util.concurrent.LinkedBlockingDeque<Runnable>() {
                public boolean offer(Runnable r) { return offerFirst(r); }
            });
    /** The photo open in the viewer never waits behind grid thumbnails. */
    private final ExecutorService front = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache;

    private final android.content.Context context;
    /** Degrees the camera says each shot must turn (from EXIF orientation), by shot id. */
    private final java.util.Map<String, Integer> exifDeg = new java.util.concurrent.ConcurrentHashMap<String, Integer>();

    static int degrees(int exifOrientation) {
        switch (exifOrientation) {
            case 6: return 90;
            case 3: return 180;
            case 8: return 270;
            default: return 0;
        }
    }

    /** The turn the camera recorded for this shot, if known yet. */
    public int cameraRotation(Photo p) {
        Integer d = exifDeg.get(p.id);
        return d == null ? 0 : d;
    }

    /** Total turn to show the shot upright: the camera's, plus any the user added. */
    public int rotation(Photo p) {
        return rotation(p.id);
    }

    public int rotation(String id) {
        Integer d = exifDeg.get(id);
        return ((d == null ? 0 : d) + store.rotation(id)) % 360;
    }

    /** Turns a bitmap upright for display (a new bitmap; the cached one stays as it is). */
    static Bitmap turn(Bitmap b, int deg) {
        if (b == null || deg % 360 == 0) return b;
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.postRotate(deg);
        try {
            return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        } catch (OutOfMemoryError e) {
            return b;
        }
    }

    private final java.util.Set<String> inflight = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    private final Store store;

    public ThumbLoader(android.content.Context context, CameraLink link, Store store) {
        this.context = context.getApplicationContext();
        this.store = store;
        this.link = link;
        int kb = (int) (Runtime.getRuntime().maxMemory() / 1024 / 6);
        cache = new LruCache<String, Bitmap>(kb) {
            @Override
            protected int sizeOf(String key, Bitmap b) {
                return b.getByteCount() / 1024;
            }
        };
    }

    /** True when this shot's camera is the one connected now, so it can be asked for files. */
    public boolean live(Photo p) {
        if (p.gone) return false;
        return (link.isUp() && p.cam.equals(Hub.liveCam)) || Hub.usbServes(p.cam);
    }

    /** From the camera the shot is on: over the cable when it's plugged in, else over Wi-Fi. */
    private byte[] get(Photo p, String path, int timeout, int[] orient) throws java.io.IOException {
        UsbCamera u = Hub.usb;
        if (u != null && p.cam.equals(u.cam)) return u.get(path, orient);
        return orient == null ? link.get(path, timeout) : link.get(path, timeout, orient);
    }

    private String key(Photo p, String kind, int maxSide) {
        if (kind.equals("thumb")) { // sharper once the shot is on the phone, or when the cells grow
            maxSide = cellSide();
            if (p.hasJpg() && store.importedUri(p.id + ".JPG") != null) kind = "thumb-local";
        }
        return keyOf(p, kind, maxSide);
    }

    private static String keyOf(Photo p, String kind, int maxSide) {
        return p.id + "#" + kind + "@" + maxSide;
    }

    /** Grid thumbnail: the 160 px embedded thumbnail, or the embedded preview scaled down when big = true. */
    public void thumb(final Photo p, final ImageView view, boolean big) {
        if (big) load(p, "preview", view, 480);
        else load(p, "thumb", view, 1);
    }

    /** Preview for the full-screen viewer or the S Pen hover card, decoded to about maxSide. */
    public void preview(final Photo p, final ImageView view, int maxSide) {
        load(p, "preview", view, maxSide);
    }

    private void load(final Photo p, final String kind, final ImageView view, final int maxSide) {
        final String key = key(p, kind, maxSide);
        view.setTag(key);
        Bitmap hit = cache.get(key);
        if (!exifDeg.containsKey(p.id)) {
            int o = Library.readOrient(p);
            if (o > 0) exifDeg.put(p.id, degrees(o));
        }
        view.setRotation(rotation(p)); // square cells: turning the view is enough
        if (hit != null) {
            view.setImageBitmap(hit);
            return;
        }
        view.setImageDrawable(null);
        load(p, kind, view, maxSide, key, 0);
    }

    /**
     * Where an image comes from, cheapest first: the thumbnail kept on the phone, the camera when
     * it's connected, the phone's own copy of the JPG. Null when none is at hand.
     */
    private Bitmap fetch(Photo p, String kind, int maxSide) throws Exception {
        boolean thumb = kind.equals("thumb");
        Uri onPhone = p.hasJpg() ? localJpeg(p) : null;
        if (onPhone != null && (thumb || maxSide <= 720)) { // the phone has the whole picture: sharper than the camera's 160 px thumbnail
            Bitmap sb = sharpThumb(p, onPhone);
            if (sb != null) return sb;
        }
        if (p.hasRaw() && store.importedUri(p.id + ".ARW") != null && onPhone == null) { // only the RAW on the phone: its own preview beats the 160 px thumbnail
            Bitmap rb = rawPreviewBitmap(p, thumb ? Math.max(360, cellSide() * 3 / 2) : maxSide);
            if (rb != null) return rb;
        }
        if (thumb) {
            byte[] kept = Library.readThumb(p);
            if (kept != null) return thumbBitmap(kept);
        }
        if (live(p)) {
            int[] orient = { 1 };
            byte[] data = get(p, "/" + kind + "/" + p.path(), 20000, orient);
            exifDeg.put(p.id, degrees(orient[0]));
            if (thumb) { Library.saveThumb(p, data); Library.saveOrient(p, orient[0]); }
            return maxSide > 1 ? decode(data, maxSide, Bitmap.Config.ARGB_8888) : thumbBitmap(data);
        }
        Uri local = p.hasJpg() ? localJpeg(p) : null;
        if (local != null) {
            Bitmap b = decodeLocal(local, thumb ? 320 : maxSide);
            if (b != null) exifDeg.put(p.id, degrees(localOrientation(local)));
            return b;
        }
        if (!thumb) {
            byte[] kept = Library.readThumb(p);
            if (kept != null) return thumbBitmap(kept);
        }
        return null;
    }

    private void load(final Photo p, final String kind, final ImageView view, final int maxSide, final String key, final int attempt) {
        pool.execute(new Runnable() {
            public void run() {
                if (!key.equals(view.getTag()))
                    return; // view was recycled for another photo
                try {
                    final Bitmap b = fetch(p, kind, maxSide);
                    if (b == null)
                        return;
                    cache.put(key, b);
                    main.post(new Runnable() {
                        public void run() {
                            if (key.equals(view.getTag())) {
                                view.setRotation(rotation(p));
                                view.setImageBitmap(b);
                            }
                        }
                    });
                } catch (Exception e) {
                    // camera busy or link dropped: try again shortly while the cell still wants it
                    if (attempt < 3 && key.equals(view.getTag()))
                        main.postDelayed(new Runnable() {
                            public void run() {
                                if (key.equals(view.getTag())) load(p, kind, view, maxSide, key, attempt + 1);
                            }
                        }, 800L * (attempt + 1));
                }
            }
        });
    }

    /** The camera's 160 px thumbnail without the black bars it has above and below a 3:2 photo. */
    static Bitmap thumbBitmap(byte[] data) {
        Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length);
        return b == null ? null : trimBars(b);
    }

    /**
     * Cuts the black bars off a camera thumbnail: a 3:2 or 16:9 photo padded into 4:3 has them
     * above and below, a 1:1 photo at the sides. Only cut when both edges are black and what's
     * left has one of those shapes, so a dark photo keeps its edges.
     */
    static Bitmap trimBars(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        if (w < 16 || h < 16 || w > 640 || h > 640) return b;
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int top = 0, bot = 0, left = 0, right = 0;
        while (top < h / 4 && dark(px, w, 0, top, w, 1)) top++;
        while (bot < h / 4 && dark(px, w, 0, h - 1 - bot, w, 1)) bot++;
        while (left < w / 4 && dark(px, w, left, 0, 1, h)) left++;
        while (right < w / 4 && dark(px, w, w - 1 - right, 0, 1, h)) right++;
        int nw = w, nh = h;
        if (Math.min(top, bot) >= 2) nh = fit(h - top - bot, new float[] { w * 2f / 3, w * 9f / 16, w * 3f / 2, w * 16f / 9 });
        else if (Math.min(left, right) >= 2) nw = fit(w - left - right, new float[] { h, h * 2f / 3, h * 3f / 2 });
        if (nw <= 0 || nh <= 0 || (nw == w && nh == h)) return b;
        nw = Math.min(w, nw); nh = Math.min(h, nh);
        Bitmap c = Bitmap.createBitmap(b, (w - nw) / 2, (h - nh) / 2, nw, nh);
        if (c != b) b.recycle();
        return c;
    }

    /** The picture size among the shapes that matches what's between the bars (a little inside it), or 0. */
    private static int fit(int between, float[] shapes) {
        for (float s : shapes) if (Math.abs(s - between) <= 3) return Math.max(1, Math.min(between, Math.round(s)) - 2);
        return 0;
    }

    /** True when the strip is black: every pixel's brightest channel under 28 and the average under 10. */
    private static boolean dark(int[] px, int w, int x0, int y0, int sw, int sh) {
        long sum = 0;
        for (int y = y0; y < y0 + sh; y++)
            for (int x = x0; x < x0 + sw; x++) {
                int c = px[y * w + x], m = Math.max((c >> 16) & 255, Math.max((c >> 8) & 255, c & 255));
                if (m >= 28) return false;
                sum += m;
            }
        return sum < 10L * sw * sh;
    }

    /** Any thumbnail of this shot already in memory (the large grid one first), for an instant placeholder. */
    /** The grid thumbnail now, from the cache, the phone or the camera. Off the main thread; null if none. */
    public Bitmap thumbNow(Photo p) {
        Bitmap b = cache.get(key(p, "thumb", 1));
        if (b != null) return b;
        try { return fetch(p, "thumb", 1); } catch (Throwable t) { return null; }
    }

    public Bitmap cachedThumb(Photo p) {
        Bitmap b = cache.get(key(p, "preview", 480));
        return b != null ? b : cache.get(key(p, "thumb", 1));
    }

    public interface BitmapCallback {
        /** b is null when a full-resolution load failed. */
        void onBitmap(Bitmap b, int fullWidth);
    }

    /**
     * Preview-size image for the viewer, delivered on the main thread. Decoded from the phone's
     * own copy when the shot is imported (no Wi-Fi), else the camera's 1920x1080 embedded preview.
     */
    public void fetchPreview(final Photo p, final int maxSide, final BitmapCallback cb) {
        final String path = "/preview/" + p.path();
        final String key = key(p, "preview", maxSide);
        Bitmap hit = cache.get(key);
        if (hit != null) {
            cb.onBitmap(hit, 0);
            return;
        }
        front.execute(new Runnable() {
            public void run() {
                Bitmap b = null;
                Uri local = p.hasJpg() ? localJpeg(p) : null;
                if (local != null) {
                    b = decodeLocal(local, maxSide);
                    if (b != null) exifDeg.put(p.id, degrees(localOrientation(local)));
                }
                if (b == null) b = rawPreviewBitmap(p, maxSide); // RAW only on the phone: no Wi-Fi needed
                for (int attempt = 0; b == null && live(p) && attempt < 3; attempt++) {
                    try {
                        int[] orient = { 1 };
                        byte[] data = get(p, path, 20000, orient);
                        exifDeg.put(p.id, degrees(orient[0]));
                        b = decode(data, maxSide, Bitmap.Config.ARGB_8888);
                    } catch (Exception e) {
                        try { Thread.sleep(700L * (attempt + 1)); } catch (InterruptedException ie) { return; }
                    }
                }
                if (b == null) { // not connected and not on the phone: the kept thumbnail is all there is
                    byte[] kept = Library.readThumb(p);
                    if (kept != null) b = thumbBitmap(kept);
                    if (b == null) return;
                    final Bitmap small = b;
                    main.post(new Runnable() { public void run() { cb.onBitmap(small, 0); } });
                    return;
                }
                cache.put(key, b);
                final Bitmap fb = b;
                main.post(new Runnable() { public void run() { cb.onBitmap(fb, 0); } });
            }
        });
    }

    // ---------------------------------------------------------------- the viewer's previews, upright

    private final java.util.Map<String, java.util.List<BitmapCallback>> uprightWaiting = new java.util.HashMap<String, java.util.List<BitmapCallback>>(); // main thread

    private String uprightKey(Photo p, int side) { return key(p, "upright" + store.rotation(p.id), side); }

    /** The viewer's preview of a shot, already turned upright, if it's in memory. */
    public Bitmap cachedUpright(Photo p, int side) { return cache.get(uprightKey(p, side)); }

    /**
     * The viewer's preview, upright, decoded and turned off the main thread: from the phone's copy,
     * the RAW's preview or the camera. cb (main thread, may be null to only load ahead) gets null
     * when there's none. soon: the one on screen, ahead of the grid's thumbnails.
     */
    public void upright(final Photo p, final int side, BitmapCallback cb, boolean soon) {
        final String key = uprightKey(p, side);
        Bitmap hit = cache.get(key);
        if (hit != null) { if (cb != null) cb.onBitmap(hit, 0); return; }
        java.util.List<BitmapCallback> w = uprightWaiting.get(key);
        if (w != null) { if (cb != null) w.add(cb); return; } // already loading: wait for it
        if (cb == null && !live(p) && store.importedUri(p.id + ".JPG") == null && store.importedUri(p.id + ".ARW") == null) return; // nowhere to read it
        w = new java.util.ArrayList<BitmapCallback>();
        if (cb != null) w.add(cb);
        uprightWaiting.put(key, w);
        (soon ? front : pool).execute(new Runnable() {
            public void run() {
                Bitmap b = null;
                try { b = previewNow(p, side); } catch (Throwable t) { android.util.Log.w("AlphaLink", "preview", t); }
                if (b != null) cache.put(key, b);
                final Bitmap fb = b;
                main.post(new Runnable() {
                    public void run() {
                        java.util.List<BitmapCallback> ws = uprightWaiting.remove(key);
                        if (ws != null) for (BitmapCallback c : ws) c.onBitmap(fb, 0);
                    }
                });
            }
        });
    }

    /** A preview, upright, right now (blocks): the phone's copy, else the camera's, else null. */
    public Bitmap previewNow(Photo p, int maxSide) {
        Bitmap b = null;
        Uri local = p.hasJpg() ? localJpeg(p) : null;
        if (local != null) {
            b = decodeLocal(local, maxSide);
            if (b != null) exifDeg.put(p.id, degrees(localOrientation(local)));
        }
        if (b == null) b = rawPreviewBitmap(p, maxSide);
        if (b == null && live(p))
            try {
                int[] orient = { 1 };
                byte[] data = get(p, "/preview/" + p.path(), 20000, orient);
                exifDeg.put(p.id, degrees(orient[0]));
                b = decode(data, maxSide, Bitmap.Config.ARGB_8888);
            } catch (Exception ignored) {}
        if (b == null) return null;
        int deg = rotation(p);
        return deg == 0 ? b : turn(b, deg);
    }

    /** EXIF orientation of a saved JPG (1 if unreadable). */
    int localOrientation(Uri u) {
        android.os.ParcelFileDescriptor fd = null;
        try {
            fd = context.getContentResolver().openFileDescriptor(u, "r");
            Object ex = android.media.ExifInterface.class.getConstructor(java.io.FileDescriptor.class).newInstance(fd.getFileDescriptor());
            return ((android.media.ExifInterface) ex).getAttributeInt("Orientation", 1);
        } catch (Throwable e) {
            return 1;
        } finally {
            if (fd != null) try { fd.close(); } catch (Exception ignored) {}
        }
    }

    /**
     * Writes the total turn into a saved JPG's EXIF orientation (only the tag changes, not the
     * image), so the phone's gallery and anything it's shared to show it the same way.
     */
    void writeOrientation(Uri u, int deg) {
        int code = deg == 90 ? 6 : deg == 180 ? 3 : deg == 270 ? 8 : 1;
        android.os.ParcelFileDescriptor fd = null;
        try {
            fd = context.getContentResolver().openFileDescriptor(u, "rw");
            Object ex = android.media.ExifInterface.class.getConstructor(java.io.FileDescriptor.class).newInstance(fd.getFileDescriptor());
            ((android.media.ExifInterface) ex).setAttribute("Orientation", String.valueOf(code));
            ((android.media.ExifInterface) ex).saveAttributes();
            android.content.ContentValues v = new android.content.ContentValues();
            v.put("orientation", deg);
            try { context.getContentResolver().update(u, v, null, null); } catch (Exception ignored) {}
        } catch (Throwable e) {
            android.util.Log.w("AlphaLink", "couldn't write orientation: " + e);
        } finally {
            if (fd != null) try { fd.close(); } catch (Exception ignored) {}
        }
    }

    /** The side of a grid cell in pixels, for the number of columns chosen. */
    int cellSide() {
        android.util.DisplayMetrics m = context.getResources().getDisplayMetrics();
        return Math.min(m.widthPixels, m.heightPixels) / Math.max(2, store.columns());
    }

    /**
     * A grid thumbnail from the phone's own copy, its short side as large as a cell (cells crop to
     * a square). Kept in the cache folder, so it's decoded from the full picture only once.
     */
    private Bitmap sharpThumb(Photo p, Uri local) {
        int side = Math.min(720, (cellSide() + 79) / 80 * 80);
        if (!exifDeg.containsKey(p.id)) exifDeg.put(p.id, degrees(localOrientation(local)));
        java.io.File dir = new java.io.File(context.getCacheDir(), "thumbs");
        java.io.File f = new java.io.File(dir, Integer.toHexString(p.id.hashCode()) + "_" + Long.toHexString(p.time) + "_" + side + ".jpg");
        if (f.exists()) {
            Bitmap b = BitmapFactory.decodeFile(f.getPath());
            if (b != null) return b;
        }
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            InputStream in = context.getContentResolver().openInputStream(local);
            try { BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }
            int shortSide = Math.min(o.outWidth, o.outHeight);
            if (shortSide <= 0) return null;
            int sample = 1;
            while (shortSide / (sample * 2) >= side) sample *= 2; // the cheapest decode still at least a cell
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            in = context.getContentResolver().openInputStream(local);
            Bitmap b;
            try { b = BitmapFactory.decodeStream(in, null, d); } finally { in.close(); }
            if (b == null) return null;
            int bs = Math.min(b.getWidth(), b.getHeight());
            if (bs > side * 5 / 4) { // down to the cell's size: less memory, more of them stay in it
                float k = side / (float) bs;
                Bitmap c = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true);
                if (c != b) b.recycle();
                b = c;
            }
            dir.mkdirs();
            java.io.File tmp = new java.io.File(dir, f.getName() + ".tmp");
            java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
            try { b.compress(Bitmap.CompressFormat.JPEG, 88, out); } finally { out.close(); }
            tmp.renameTo(f);
            if (++sharpWrites % 200 == 1) trimSharp(dir);
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    private int sharpWrites;

    /** Keeps the kept grid thumbnails under 150 MB, the least recently made going first. */
    private static void trimSharp(java.io.File dir) {
        java.io.File[] fs = dir.listFiles();
        if (fs == null) return;
        long total = 0;
        for (java.io.File f : fs) total += f.length();
        if (total < 150L << 20) return;
        java.util.Arrays.sort(fs, new java.util.Comparator<java.io.File>() {
            public int compare(java.io.File x, java.io.File y) { return Long.compare(x.lastModified(), y.lastModified()); }
        });
        for (java.io.File f : fs) {
            if (total < 120L << 20) break;
            total -= f.length();
            f.delete();
        }
    }

    private Bitmap decodeLocal(Uri u, int maxSide) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            InputStream in = context.getContentResolver().openInputStream(u);
            try { BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }
            int side = Math.max(o.outWidth, o.outHeight), sample = 1;
            while (side / sample > maxSide) sample *= 2; // 6000 px frame on a 3120 px screen: half size
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            in = context.getContentResolver().openInputStream(u);
            try { return BitmapFactory.decodeStream(in, null, d); } finally { in.close(); }
        } catch (Exception e) {
            return null;
        }
    }

    // behind what's on screen: one at a time, so visible thumbnails always go first
    private final java.util.concurrent.ExecutorService behind = java.util.concurrent.Executors.newSingleThreadExecutor();

    /**
     * Keeps a shot's thumbnail on the phone and in memory ahead of time: the other shots of a
     * burst, so swiping through it or its filmstrip shows them at once, even offline later.
     */
    public void prefetchThumb(final Photo p) {
        final String key = key(p, "thumb", 1);
        if (cache.get(key) != null || !inflight.add(key)) return;
        behind.execute(new Runnable() {
            public void run() {
                try {
                    if (Library.readThumb(p) == null && !live(p)) return; // nothing to get it from yet
                    Bitmap b = fetch(p, "thumb", 1); // saved on the phone as it comes from the camera
                    if (b != null) cache.put(key, b);
                } catch (Exception ignored) {
                } finally {
                    inflight.remove(key);
                }
            }
        });
    }

    /** Loads a preview into the cache ahead of time, so swiping to it shows it at once. */
    public void prefetchPreview(final Photo p, final int maxSide) {
        final String path = "/preview/" + p.path();
        final String key = key(p, "preview", maxSide);
        final boolean onPhone = p.hasRaw() && localJpeg(p) == null && store.importedUri(p.id + ".ARW") != null;
        if ((!live(p) && !onPhone) || cache.get(key) != null || !inflight.add(key)) return;
        pool.execute(new Runnable() {
            public void run() {
                try {
                    Bitmap b = onPhone ? rawPreviewBitmap(p, maxSide) : null;
                    if (b == null) b = decode(get(p, path, 20000, null), maxSide, Bitmap.Config.ARGB_8888);
                    if (b != null) cache.put(key, b);
                } catch (Exception ignored) {
                } finally {
                    inflight.remove(key);
                }
            }
        });
    }

    // One full-resolution frame at a time (about 48 MB as RGB_565): the one shown or about to be.
    private String fullId;
    private Bitmap fullBitmap;
    private int fullW;
    private String fullLoadingId;
    private final java.util.List<BitmapCallback> fullWaiters = new java.util.ArrayList<BitmapCallback>();

    /**
     * Full-resolution JPEG for checking focus. Read from the phone's own copy when the shot is
     * already imported (no Wi-Fi), from the camera otherwise. Only for shots that have a JPG;
     * RAW-only shots go through RawLoader. cb may be null to just preload.
     */
    public void fetchFull(final Photo p, final BitmapCallback cb) {
        if (!p.hasJpg()) return;
        synchronized (this) {
            if (p.id.equals(fullId) && fullBitmap != null) {
                final Bitmap b = fullBitmap;
                final int w = fullW;
                if (cb != null) main.post(new Runnable() { public void run() { cb.onBitmap(b, w); } });
                return;
            }
            if (cb != null) fullWaiters.add(cb);
            if (p.id.equals(fullLoadingId)) return; // already on its way: the callback rides along
            if (fullLoadingId != null && cb == null) return; // a preload never pushes another load aside
            fullLoadingId = p.id;
            fullWaiters.clear();
            if (cb != null) fullWaiters.add(cb);
            // drop the previous frame before decoding the next, so two never sit in memory
            fullBitmap = null;
            fullId = null;
        }
        new Thread(new Runnable() {
            public void run() {
                Bitmap b = null;
                int w = 0;
                try {
                    Uri local = localJpeg(p);
                    if (local != null) {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        InputStream in = context.getContentResolver().openInputStream(local);
                        try { BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }
                        w = o.outWidth;
                        int side = Math.max(o.outWidth, o.outHeight), sample = 1;
                        while (side / (sample * 2) >= 6000) sample *= 2;
                        BitmapFactory.Options d = new BitmapFactory.Options();
                        d.inSampleSize = sample;
                        d.inPreferredConfig = Bitmap.Config.RGB_565;
                        in = context.getContentResolver().openInputStream(local);
                        try { b = BitmapFactory.decodeStream(in, null, d); } finally { in.close(); }
                    }
                    if (b == null && live(p)) {
                        byte[] data = get(p, "/file/" + p.path() + ".JPG", 60000, null);
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(data, 0, data.length, o);
                        w = o.outWidth;
                        b = decode(data, 6000, Bitmap.Config.RGB_565);
                    }
                } catch (Throwable ignored) {}
                final Bitmap fb = b;
                final int fw = w;
                final java.util.List<BitmapCallback> waiters;
                synchronized (ThumbLoader.this) {
                    if (!p.id.equals(fullLoadingId)) return; // released meanwhile
                    fullLoadingId = null;
                    waiters = new java.util.ArrayList<BitmapCallback>(fullWaiters);
                    fullWaiters.clear();
                    if (fb != null) {
                        fullId = p.id;
                        fullBitmap = fb;
                        fullW = fw;
                    }
                }
                main.post(new Runnable() {
                    public void run() {
                        for (BitmapCallback c : waiters) c.onBitmap(fb, fw);
                    }
                });
            }
        }, "full-res").start();
    }

    /** True when the full-resolution frame for this shot is ready in memory. */
    public synchronized boolean hasFull(Photo p) {
        return p.id.equals(fullId) && fullBitmap != null;
    }

    /** Lets go of the full-resolution frame (viewer closed). */
    public synchronized void releaseFull() {
        fullBitmap = null;
        fullId = null;
        fullLoadingId = null;
        fullWaiters.clear();
    }

    /** True if a saved file is still there (not deleted from the gallery since). */
    public boolean exists(Uri u) {
        try {
            android.os.ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(u, "r");
            if (fd == null) return false;
            fd.close();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** The phone's own copy of the shot's JPG, if it has been imported and still exists. */
    public Uri localJpeg(Photo p) {
        Uri u = store.importedUri(p.id + ".JPG");
        if (u == null) return null;
        try {
            android.os.ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(u, "r");
            if (fd == null) return null;
            fd.close();
            return u;
        } catch (Exception e) {
            return null; // deleted from the gallery
        }
    }

    /** The phone's own copy of the shot's RAW, if it has been imported and still exists. */
    public Uri localRaw(Photo p) {
        Uri u = store.importedUri(p.id + ".ARW");
        if (u == null) return null;
        try {
            android.os.ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(u, "r");
            if (fd == null) return null;
            fd.close();
            return u;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The 1920x1080 preview inside the phone's copy of the RAW, for shots whose JPG isn't on the
     * phone. Read once, then kept in the cache folder. Null when there's no RAW on the phone.
     */
    byte[] rawPreview(Photo p) {
        if (!p.hasRaw()) return null;
        java.io.File dir = new java.io.File(context.getCacheDir(), "rawprev");
        java.io.File kept = new java.io.File(dir, p.id.replaceAll("[^A-Za-z0-9._-]", "_") + ".jpg");
        if (kept.length() > 0) {
            byte[] b = Library.read(kept);
            if (b != null) { orientFromKept(p); return b; }
        }
        Uri u = localRaw(p);
        if (u == null) return null;
        android.os.ParcelFileDescriptor fd = null;
        try {
            fd = context.getContentResolver().openFileDescriptor(u, "r");
            java.nio.channels.FileChannel ch = new java.io.FileInputStream(fd.getFileDescriptor()).getChannel();
            int[] orient = { 1 };
            EmbeddedJpeg.Range r = EmbeddedJpeg.largest(ch, orient);
            int o = orient[0];
            if (r == null || r.length < 1024 || r.length > 16 << 20) { android.util.Log.w("AlphaLink", "RAW preview: none in " + p.base); return null; }
            byte[] b = new byte[r.length];
            java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(b);
            long at = r.offset;
            while (bb.hasRemaining()) { int n = ch.read(bb, at); if (n <= 0) break; at += n; }
            if (bb.hasRemaining()) return null;
            exifDeg.put(p.id, degrees(o));
            if (Library.readOrient(p) <= 0) Library.saveOrient(p, o);
            dir.mkdirs();
            java.io.FileOutputStream out = new java.io.FileOutputStream(kept);
            try { out.write(b); } finally { out.close(); }
            return b;
        } catch (Throwable e) {
            android.util.Log.w("AlphaLink", "RAW preview: " + e);
            return null;
        } finally {
            if (fd != null) try { fd.close(); } catch (Exception ignored) {}
        }
    }

    private void orientFromKept(Photo p) {
        int o = Library.readOrient(p);
        if (o > 0) exifDeg.put(p.id, degrees(o));
    }

    /** The RAW's own preview decoded to about maxSide, or null. */
    private Bitmap rawPreviewBitmap(Photo p, int maxSide) {
        byte[] b = rawPreview(p);
        return b == null ? null : decode(b, maxSide, Bitmap.Config.ARGB_8888);
    }

    private static Bitmap decode(byte[] data, int maxSide, Bitmap.Config cfg) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int side = Math.max(o.outWidth, o.outHeight), sample = 1;
        while (side / (sample * 2) >= maxSide) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        d.inPreferredConfig = cfg;
        return BitmapFactory.decodeByteArray(data, 0, data.length, d);
    }

    public void clear() {
        cache.evictAll();
    }
}
