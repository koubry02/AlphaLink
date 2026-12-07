package com.instanttransfer.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import java.io.File;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Erase: what you paint over is filled in from what's around it, by LaMa. The original is never
 * changed: an edit keeps the strokes, and each stroke's fill (a patch: a square of the photo,
 * 512 px across, with how much of it to use) is worked out once from the full-size photo and kept
 * on the phone, then laid over the photo for the screen and again when a copy is saved.
 */
final class Eraser {
    private Eraser() {}

    static final int N = 512;

    /** One stroke's fill: where it goes (pixels of the full photo) and what goes there. */
    static final class Patch {
        int x, y, w, h;
        Bitmap fill; // N x N, alpha: how much of it covers the photo
        float level = 1; // RAW: the fill's values are (v / level) ^ (1 / 2.2), so bright skies keep their range
    }

    /** The full-size photo, to cut squares from. */
    interface Source {
        int width();
        int height();
        /** The square as the eye sees it, N x N, ARGB; for RAW also sets the patch's level. */
        int[] crop(Patch p);
    }

    static Source of(final Object full) {
        if (full instanceof Bitmap) {
            final Bitmap b = (Bitmap) full;
            return new Source() {
                public int width() { return b.getWidth(); }
                public int height() { return b.getHeight(); }
                public int[] crop(Patch p) {
                    Bitmap c = Bitmap.createBitmap(b, p.x, p.y, p.w, p.h);
                    Bitmap s = Bitmap.createScaledBitmap(c, N, N, true);
                    int[] px = new int[N * N];
                    s.getPixels(px, 0, N, 0, 0, N, N);
                    if (s != c) s.recycle();
                    if (c != b) c.recycle();
                    return px;
                }
            };
        }
        final RawDeveloper.LinearImage li = (RawDeveloper.LinearImage) full;
        return new Source() {
            public int width() { return li.width; }
            public int height() { return li.height; }
            public int[] crop(Patch p) {
                float[] rgb = new float[N * N * 3];
                for (int y = 0; y < N; y++)
                    for (int x = 0; x < N; x++) {
                        // the mean of the pixels this one covers (a few samples of them)
                        float r = 0, g = 0, bb = 0;
                        int n = 0;
                        for (int j = 0; j < 2; j++)
                            for (int i = 0; i < 2; i++) {
                                int sx = p.x + Math.min(p.w - 1, (int) ((x + 0.25f + 0.5f * i) * p.w / N));
                                int sy = p.y + Math.min(p.h - 1, (int) ((y + 0.25f + 0.5f * j) * p.h / N));
                                int at = (sy * li.width + sx) * 4;
                                r += half(li.full.get(at)); g += half(li.full.get(at + 1)); bb += half(li.full.get(at + 2));
                                n++;
                            }
                        int k = (y * N + x) * 3;
                        rgb[k] = r / n; rgb[k + 1] = g / n; rgb[k + 2] = bb / n;
                    }
                float[] lum = new float[N * N];
                for (int i = 0; i < lum.length; i++) lum[i] = Math.max(rgb[i * 3], Math.max(rgb[i * 3 + 1], rgb[i * 3 + 2]));
                java.util.Arrays.sort(lum);
                p.level = Math.max(0.05f, lum[(int) (lum.length * 0.995f)]);
                int[] px = new int[N * N];
                for (int i = 0; i < px.length; i++)
                    px[i] = 0xFF000000 | enc(rgb[i * 3] / p.level) << 16 | enc(rgb[i * 3 + 1] / p.level) << 8 | enc(rgb[i * 3 + 2] / p.level);
                return px;
            }
        };
    }

    private static float half(short h) { return android.util.Half.toFloat(h); }
    private static int enc(float v) { return Math.max(0, Math.min(255, Math.round((float) Math.pow(Math.max(0, Math.min(1, v)), 1 / 2.2) * 255))); }

    // ---------------------------------------------------------------- making a patch

    /** The patches made lately, in memory (each about 1 MB); older ones are read back from the phone. */
    private static final java.util.Map<String, Patch> made = new java.util.LinkedHashMap<String, Patch>(32, 0.75f, true) {
        protected boolean removeEldestEntry(java.util.Map.Entry<String, Patch> e) { return size() > 24; }
    };

    static String key(String photo, boolean raw, float[] stroke) {
        return Integer.toHexString((photo + (raw ? "/raw/" : "/jpg/") + java.util.Arrays.toString(stroke)).hashCode())
                + Integer.toHexString(java.util.Arrays.hashCode(stroke));
    }

    /** A stroke's patch if it's been made (in memory or kept on the phone), else null. */
    static synchronized Patch known(Context c, String key) {
        Patch p = made.get(key);
        if (p != null) return p;
        File f = new File(dir(c), key + ".png"), meta = new File(dir(c), key + ".txt");
        if (!f.exists() || !meta.exists()) return null;
        try {
            String[] v = new String(readAll(meta), "UTF-8").trim().split(",");
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
            if (b == null) return null;
            p = new Patch();
            p.x = Integer.parseInt(v[0]); p.y = Integer.parseInt(v[1]); p.w = Integer.parseInt(v[2]); p.h = Integer.parseInt(v[3]);
            p.level = Float.parseFloat(v[4]);
            p.fill = b;
            made.put(key, p);
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readAll(File f) throws java.io.IOException {
        byte[] b = new byte[(int) f.length()];
        java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f));
        try { in.readFully(b); } finally { in.close(); }
        return b;
    }

    private static File dir(Context c) {
        File d = new File(c.getCacheDir(), "erase");
        d.mkdirs();
        return d;
    }

    /**
     * Fills in one stroke (dabs of x, y, radius, normalised; radius against the long side). The
     * model must be on the phone. Blocks for a few seconds.
     */
    static Patch make(Context c, Source src, float[] stroke, String key) {
        Patch known = known(c, key);
        if (known != null) return known;
        int W = src.width(), H = src.height(), L = Math.max(W, H);
        float bx0 = Float.MAX_VALUE, by0 = Float.MAX_VALUE, bx1 = -Float.MAX_VALUE, by1 = -Float.MAX_VALUE;
        for (int k = 0; k + 2 < stroke.length; k += 3) {
            float x = stroke[k] * W, y = stroke[k + 1] * H, r = stroke[k + 2] * L;
            bx0 = Math.min(bx0, x - r); by0 = Math.min(by0, y - r); bx1 = Math.max(bx1, x + r); by1 = Math.max(by1, y + r);
        }
        // a square around it with as much again of what's around, for the model to draw from
        float side = Math.max(Math.max(bx1 - bx0, by1 - by0) * 2.2f, Math.min(L * 0.08f, 384));
        int s = Math.round(Math.min(side, Math.min(W, H)));
        Patch p = new Patch();
        p.w = p.h = s;
        p.x = Math.max(0, Math.min(W - s, Math.round((bx0 + bx1) / 2 - s / 2f)));
        p.y = Math.max(0, Math.min(H - s, Math.round((by0 + by1) / 2 - s / 2f)));
        int[] px = src.crop(p);
        // where to fill (a little past the stroke) and how much of the fill to use (fading out at its edge)
        float k = N / (float) s;
        float[] mask = new float[N * N], alpha = new float[N * N];
        for (int d = 0; d + 2 < stroke.length; d += 3) {
            float cx = (stroke[d] * W - p.x) * k, cy = (stroke[d + 1] * H - p.y) * k, r = stroke[d + 2] * L * k * 1.2f + 2;
            float outer = r + 8;
            int x0 = Math.max(0, (int) (cx - outer)), x1 = Math.min(N - 1, (int) (cx + outer)), y0 = Math.max(0, (int) (cy - outer)), y1 = Math.min(N - 1, (int) (cy + outer));
            for (int y = y0; y <= y1; y++)
                for (int x = x0; x <= x1; x++) {
                    float dist = (float) Math.hypot(x + 0.5f - cx, y + 0.5f - cy);
                    int i = y * N + x;
                    if (dist <= outer) mask[i] = 1;
                    float t = Math.max(0, Math.min(1, (outer - dist) / (outer - r)));
                    alpha[i] = Math.max(alpha[i], t * t * (3 - 2 * t));
                }
        }
        int[] out = Ai.erase(c, px, mask);
        if (out == null) throw new RuntimeException("the erase model gave nothing");
        for (int i = 0; i < out.length; i++) out[i] = (Math.round(alpha[i] * 255) << 24) | (out[i] & 0xFFFFFF);
        Bitmap b = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888);
        b.setPixels(out, 0, N, 0, 0, N, N);
        p.fill = b;
        synchronized (Eraser.class) { made.put(key, p); }
        try { // kept, so opening the edit again is quick
            java.io.FileOutputStream o = new java.io.FileOutputStream(new File(dir(c), key + ".png"));
            try { b.compress(Bitmap.CompressFormat.PNG, 100, o); } finally { o.close(); }
            java.io.FileOutputStream m = new java.io.FileOutputStream(new File(dir(c), key + ".txt"));
            try { m.write((p.x + "," + p.y + "," + p.w + "," + p.h + "," + p.level).getBytes("UTF-8")); } finally { m.close(); }
        } catch (Exception ignored) {}
        return p;
    }

    // ---------------------------------------------------------------- laying patches over

    /** Over an sRGB picture of the whole photo at any size (fw x fh: the full photo's size). */
    static void over(Bitmap pic, int fw, int fh, List<Patch> ps) {
        Canvas cv = new Canvas(pic);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        float kx = pic.getWidth() / (float) fw, ky = pic.getHeight() / (float) fh;
        for (Patch p : ps) cv.drawBitmap(p.fill, null, new RectF(p.x * kx, p.y * ky, (p.x + p.w) * kx, (p.y + p.h) * ky), paint);
    }

    /** Over linear half floats, RGBA (w x h, the whole photo at that size; fw x fh the full size). */
    static void over(ShortBuffer buf, int w, int h, int fw, int fh, List<Patch> ps) {
        float kx = w / (float) fw, ky = h / (float) fh;
        float[] lut = new float[256];
        int[] row = new int[N];
        for (Patch p : ps) {
            for (int i = 0; i < 256; i++) lut[i] = (float) Math.pow(i / 255f, 2.2) * p.level;
            int x0 = Math.max(0, (int) Math.floor(p.x * kx)), x1 = Math.min(w, (int) Math.ceil((p.x + p.w) * kx));
            int y0 = Math.max(0, (int) Math.floor(p.y * ky)), y1 = Math.min(h, (int) Math.ceil((p.y + p.h) * ky));
            int[] fill = new int[N * N];
            p.fill.getPixels(fill, 0, N, 0, 0, N, N);
            for (int y = y0; y < y1; y++) {
                float fy = ((y + 0.5f) / ky - p.y) / p.h * N - 0.5f;
                int iy = Math.max(0, Math.min(N - 2, (int) Math.floor(fy)));
                float ay = Math.max(0, Math.min(1, fy - iy));
                for (int x = x0; x < x1; x++) {
                    float fx = ((x + 0.5f) / kx - p.x) / p.w * N - 0.5f;
                    int ix = Math.max(0, Math.min(N - 2, (int) Math.floor(fx)));
                    float ax = Math.max(0, Math.min(1, fx - ix));
                    int c00 = fill[iy * N + ix], c10 = fill[iy * N + ix + 1], c01 = fill[(iy + 1) * N + ix], c11 = fill[(iy + 1) * N + ix + 1];
                    float a = mix(c00 >>> 24, c10 >>> 24, c01 >>> 24, c11 >>> 24, ax, ay) / 255f;
                    if (a <= 0.002f) continue;
                    int at = (y * w + x) * 4;
                    for (int ch = 0; ch < 3; ch++) {
                        int sh = 16 - ch * 8;
                        float v = mixf(lut[(c00 >> sh) & 255], lut[(c10 >> sh) & 255], lut[(c01 >> sh) & 255], lut[(c11 >> sh) & 255], ax, ay);
                        float old = android.util.Half.toFloat(buf.get(at + ch));
                        buf.put(at + ch, android.util.Half.toHalf(old + (v - old) * a));
                    }
                }
            }
        }
    }

    private static float mix(int a, int b, int c, int d, float ax, float ay) { return (a * (1 - ax) + b * ax) * (1 - ay) + (c * (1 - ax) + d * ax) * ay; }
    private static float mixf(float a, float b, float c, float d, float ax, float ay) { return (a * (1 - ax) + b * ax) * (1 - ay) + (c * (1 - ax) + d * ax) * ay; }

    /** The screen copy with the patches over it: a new bitmap (the one given stays as it was). */
    static Bitmap preview(Bitmap base, int fw, int fh, List<Patch> ps) {
        if (ps.isEmpty()) return base;
        if (base.getConfig() == Bitmap.Config.RGBA_F16) {
            int w = base.getWidth(), h = base.getHeight();
            java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocateDirect(base.getRowBytes() * h).order(java.nio.ByteOrder.nativeOrder());
            base.copyPixelsToBuffer(bb);
            bb.rewind();
            ShortBuffer sb = bb.asShortBuffer();
            over(sb, base.getRowBytes() / 8, h, fw, fh, ps);
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.RGBA_F16, true, base.getColorSpace());
            bb.rewind();
            out.copyPixelsFromBuffer(bb);
            return out;
        }
        Bitmap out = base.copy(Bitmap.Config.ARGB_8888, true);
        over(out, fw, fh, ps);
        return out;
    }

    /** The full photo with the patches over it, for saving, and how to put it back as it was. */
    static final class Applied {
        Object full;
        Runnable undo;
    }

    static Applied forExport(Object full, List<Patch> ps) {
        final Applied r = new Applied();
        r.full = full;
        r.undo = new Runnable() { public void run() {} };
        if (ps.isEmpty()) return r;
        if (full instanceof Bitmap) {
            Bitmap b = (Bitmap) full;
            final Bitmap copy = b.copy(Bitmap.Config.ARGB_8888, true);
            over(copy, b.getWidth(), b.getHeight(), ps);
            r.full = copy;
            r.undo = new Runnable() { public void run() { copy.recycle(); } };
            return r;
        }
        // RAW in full range: changed where the patches go, kept to change back after
        final RawDeveloper.LinearImage li = (RawDeveloper.LinearImage) full;
        final List<int[]> rects = new ArrayList<int[]>();
        final List<short[]> saved = new ArrayList<short[]>();
        for (Patch p : ps) {
            int[] rc = { p.x, p.y, Math.min(li.width, p.x + p.w), Math.min(li.height, p.y + p.h) };
            short[] keep = new short[(rc[2] - rc[0]) * (rc[3] - rc[1]) * 4];
            int k = 0;
            for (int y = rc[1]; y < rc[3]; y++) for (int x = rc[0]; x < rc[2]; x++) { int at = (y * li.width + x) * 4; for (int ch = 0; ch < 4; ch++) keep[k++] = li.full.get(at + ch); }
            rects.add(rc);
            saved.add(keep);
        }
        over(li.full, li.width, li.height, li.width, li.height, ps);
        r.undo = new Runnable() {
            public void run() {
                for (int i = rects.size() - 1; i >= 0; i--) {
                    int[] rc = rects.get(i);
                    short[] keep = saved.get(i);
                    int k = 0;
                    for (int y = rc[1]; y < rc[3]; y++) for (int x = rc[0]; x < rc[2]; x++) { int at = (y * li.width + x) * 4; for (int ch = 0; ch < 4; ch++) li.full.put(at + ch, keep[k++]); }
                }
            }
        };
        return r;
    }

    /** For saving many at once: the photo with its erased parts filled (made now if the model is here). */
    static Object applyForExport(Context c, Photo p, Object full, EditParams e, boolean raw) {
        if (e.erase.isEmpty()) return full;
        List<Patch> ps = new ArrayList<Patch>();
        Source src = of(full);
        for (float[] st : e.erase) {
            String k = key(p.id, raw, st);
            Patch pt = known(c, k);
            if (pt == null && Ai.have(c, Ai.ERASE)) try { pt = make(c, src, st, k); } catch (Throwable t) { android.util.Log.w("AlphaLink", "erase", t); }
            if (pt != null) ps.add(pt);
        }
        return forExport(full, ps).full;
    }
}
