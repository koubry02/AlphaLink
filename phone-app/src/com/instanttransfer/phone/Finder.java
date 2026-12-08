package com.instanttransfer.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * What the models find in one photo, for the masks and the depth effects: the scene's kinds of
 * thing, people's hair, skin, face and clothes, eyes, and how near everything is. Each is worked
 * out once, the first time it's needed, then kept. Maps come out over a w x h copy of the photo
 * (as stored, not turned), with their edges snapped to the photo's own.
 *
 * Runs on a background thread; the models must be on the phone already (see needs()).
 */
final class Finder {
    static final String[] PARTS = { "Hair", "Skin", "Face", "Clothes" };

    private final Context c;
    private final Bitmap small;   // ~640 px, as the eye sees it (not linear light)
    private final Bitmap big;     // ~2400 px, the same, for people and faces far away
    final int w, h;
    private final String depthKey; // where the depth map is kept between visits, or null
    final int quarter;             // quarter turns clockwise from the copies to upright: the models see it upright
    private byte[] scene;
    private float[][] parts;
    private float[] eyes, depth;
    private int[] smallPx;

    Finder(Context c, Bitmap small, Bitmap big, String depthKey, int quarter) {
        this.c = c;
        this.quarter = quarter;
        this.small = small;
        this.big = big == null ? small : big;
        this.w = small.getWidth();
        this.h = small.getHeight();
        this.depthKey = depthKey;
    }

    static boolean isScene(String type) {
        for (String k : Ai.KINDS) if (k.equals(type)) return true;
        return false;
    }

    static boolean isPart(String type) {
        for (String k : PARTS) if (k.equals(type)) return true;
        return false;
    }

    /** A mask made by a model: found once for the photo, not drawn. */
    static boolean found(String type) {
        return isScene(type) || isPart(type) || type.equals("Eyes");
    }

    /** The models a mask or effect needs on the phone. */
    static String[] needs(String type) {
        if (isScene(type) || type.equals("Sky")) return new String[] { Ai.SKY };
        if (isPart(type)) return new String[] { Ai.SKY, Ai.PARTS };
        if (type.equals("Eyes")) return new String[] { Ai.FACES };
        if (type.equals("Depth")) return new String[] { Ai.DEPTH };
        return new String[0];
    }

    static boolean ready(Context c, String type) {
        for (String m : needs(type)) if (!Ai.have(c, m)) return false;
        return true;
    }

    private int[] px() {
        if (smallPx == null) {
            smallPx = new int[w * h];
            small.getPixels(smallPx, 0, w, 0, 0, w, h);
        }
        return smallPx;
    }

    private float[] snapped(float[] p) {
        return MaskPainter.snap(p, MaskPainter.gray(px()), w, h, Math.max(2, Math.max(w, h) / 160), 1e-3f);
    }

    /** The scene model's kinds over the photo (512 x 512, squeezed). */
    synchronized byte[] scene() {
        if (scene == null) scene = Ai.scene(c, small, quarter);
        return scene;
    }

    /** Faces over the small copy: centre x, centre y, size, for each. */
    float[] faces() {
        float k = Math.min(1f, 1280f / Math.max(big.getWidth(), big.getHeight()));
        Bitmap s = k < 1 ? Bitmap.createScaledBitmap(big, Math.round(big.getWidth() * k), Math.round(big.getHeight() * k), true) : big;
        List<Ai.Face> fs = Ai.faces(c, s, quarter);
        float sx = w / (float) s.getWidth();
        if (s != big) s.recycle();
        float[] o = new float[fs.size() * 3];
        for (int i = 0; i < fs.size(); i++) { Ai.Face f = fs.get(i); o[i * 3] = f.cx * sx; o[i * 3 + 1] = f.cy * sx; o[i * 3 + 2] = f.score > 0 ? f.size * sx : 0; }
        return o;
    }

    /** The map for a found mask (w x h, 0..1), or null if there's nothing of that kind. */
    synchronized float[] map(String type) {
        if (isScene(type)) {
            if (scene == null) scene = Ai.scene(c, small, quarter);
            int[] cls = Ai.classesOf(type);
            float[] m = new float[512 * 512];
            boolean any = false;
            for (int i = 0; i < m.length; i++) {
                int k = scene[i];
                for (int q : cls) if (k == q) { m[i] = 1; any = true; break; }
            }
            return any ? snapped(MaskPainter.resample(m, 512, 512, w, h)) : null;
        }
        if (isPart(type)) {
            if (parts == null) parts = findParts();
            float[] m;
            if (type.equals("Skin")) {
                m = new float[w * h];
                for (int i = 0; i < m.length; i++) m[i] = parts[2][i] + parts[3][i];
            } else m = parts[type.equals("Hair") ? 1 : type.equals("Face") ? 3 : 4];
            float mx = 0;
            for (float v : m) mx = Math.max(mx, v);
            return mx < 0.5f ? null : snapped(m);
        }
        if (type.equals("Eyes")) {
            if (eyes == null) eyes = findEyes();
            return eyes;
        }
        return null;
    }

    // ---------------------------------------------------------------- what's under a tap

    /**
     * What a tap at (x, y) (0..1) could mean, as maps over w x h, likeliest first: the thing the
     * subject model sees there, the part of a person (hair, skin, face, clothes), the stretch of
     * the scene's kind. Only models already on the phone are used (see colourAt for none).
     */
    List<float[]> at(float x, float y) {
        List<float[]> out = new ArrayList<float[]>();
        int sx = Math.max(0, Math.min(w - 1, (int) (x * w))), sy = Math.max(0, Math.min(h - 1, (int) (y * h)));
        int seed = sy * w + sx;
        if (Ai.have(c, Ai.SUBJECT)) try {
            float[] m = MaskPainter.snapSubject(Ai.subject(c, small, x, y, quarter), px(), w, h);
            if (m[seed] > 0.4f) out.add(m);
        } catch (Throwable t) { android.util.Log.w("AlphaLink", "tap subject", t); }
        if (Ai.have(c, Ai.SKY) && Ai.have(c, Ai.PARTS)) try {
            synchronized (this) { if (parts == null) parts = findParts(); }
            int best = -1;
            float bv = 0.45f;
            for (int q = 1; q < 5; q++) if (parts[q][seed] > bv) { bv = parts[q][seed]; best = q; }
            if (best > 0) { float[] m = component(parts[best], w, h, seed, 0.45f); if (m != null) out.add(snapped(m)); }
        } catch (Throwable t) { android.util.Log.w("AlphaLink", "tap part", t); }
        if (Ai.have(c, Ai.SKY)) try {
            byte[] sc = scene();
            int k = sc[Math.min(511, (int) (y * 512)) * 512 + Math.min(511, (int) (x * 512))];
            float[] m = new float[512 * 512];
            for (int i = 0; i < m.length; i++) if (sc[i] == k) m[i] = 1;
            float[] r = component(MaskPainter.resample(m, 512, 512, w, h), w, h, seed, 0.5f);
            if (r != null) out.add(snapped(r));
        } catch (Throwable t) { android.util.Log.w("AlphaLink", "tap scene", t); }
        return out;
    }

    /** The patch of like colour under a tap (w x h), edges snapped; null if it's too small. */
    float[] colourAt(float x, float y) {
        int sx = Math.max(0, Math.min(w - 1, (int) (x * w))), sy = Math.max(0, Math.min(h - 1, (int) (y * h)));
        float[] m = likeColour(sy * w + sx);
        return m == null ? null : snapped(m);
    }

    /** What the subject model finds under (x, y) (w x h, edges snapped), or null without the model. */
    float[] subjectAt(float x, float y) {
        if (!Ai.have(c, Ai.SUBJECT)) return null;
        try { return MaskPainter.snapSubject(Ai.subject(c, small, x, y, quarter), px(), w, h); }
        catch (Throwable t) { android.util.Log.w("AlphaLink", "subject at", t); return null; }
    }

    /** A 512 x 512 map over the photo, made w x h with its edges snapped to the photo's. */
    float[] refine(float[] m512) {
        return snapped(MaskPainter.resample(m512, 512, 512, w, h));
    }

    /** The connected part of m above th that holds seed, keeping m's own softness; null if seed isn't in it. */
    static float[] component(float[] m, int w, int h, int seed, float th) {
        if (m[seed] < th) return null;
        float[] out = new float[m.length];
        int[] stack = new int[m.length];
        int sp = 0;
        stack[sp++] = seed;
        out[seed] = m[seed];
        while (sp > 0) {
            int i = stack[--sp], x = i % w, y = i / w;
            for (int d = 0; d < 4; d++) {
                int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = y + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                int j = ny * w + nx;
                if (out[j] == 0 && m[j] >= th) { out[j] = m[j]; stack[sp++] = j; }
            }
        }
        // the soft edge just outside, so it isn't cut hard
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (out[i] != 0 || m[i] <= 0) continue;
                if ((x > 0 && out[i - 1] >= th) || (x < w - 1 && out[i + 1] >= th) || (y > 0 && out[i - w] >= th) || (y < h - 1 && out[i + w] >= th)) out[i] = m[i];
            }
        return out;
    }

    /** The patch of colour like the one tapped, grown from it while neighbours stay close. */
    private float[] likeColour(int seed) {
        int[] p = px();
        int s = p[seed];
        float r0 = (s >> 16) & 255, g0 = (s >> 8) & 255, b0 = s & 255;
        float[] out = new float[p.length];
        int[] stack = new int[p.length];
        int sp = 0, n = 0;
        stack[sp++] = seed;
        out[seed] = 1;
        while (sp > 0) {
            int i = stack[--sp], x = i % w, y = i / w, q = p[i];
            n++;
            for (int d = 0; d < 4; d++) {
                int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = y + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                int j = ny * w + nx;
                if (out[j] != 0) continue;
                int v = p[j];
                float dr = ((v >> 16) & 255) - r0, dg = ((v >> 8) & 255) - g0, db = (v & 255) - b0;
                float nr = ((v >> 16) & 255) - ((q >> 16) & 255), ng = ((v >> 8) & 255) - ((q >> 8) & 255), nb = (v & 255) - (q & 255);
                if (dr * dr + dg * dg + db * db < 42 * 42 && nr * nr + ng * ng + nb * nb < 14 * 14) { out[j] = 1; stack[sp++] = j; }
            }
        }
        return n < 4 ? null : out;
    }

    // ---------------------------------------------------------------- people's parts

    /**
     * Hair, body skin, face skin and clothes over the photo (w x h each, index as Ai.parts). The
     * selfie model wants one person filling the frame, so each person the scene model found is
     * cut out of the large copy and done on its own; with nobody found, the whole photo.
     */
    private float[][] findParts() {
        if (scene == null) scene = Ai.scene(c, small, quarter);
        List<int[]> boxes = people(scene, 512);
        float[][] out = new float[5][w * h];
        int bw = big.getWidth(), bh = big.getHeight();
        if (boxes.isEmpty()) boxes.add(new int[] { 0, 0, 512, 512 });
        for (int[] b : boxes) {
            // the box over the large copy, a little bigger, made square around its middle (hair and shoulders fit)
            float x0 = b[0] / 512f * bw, y0 = b[1] / 512f * bh, x1 = b[2] / 512f * bw, y1 = b[3] / 512f * bh;
            float cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, side = Math.max(x1 - x0, y1 - y0) * 1.15f;
            Bitmap sq = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(sq);
            cv.drawColor(0xFF000000);
            float k = 256f / side;
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.postTranslate(-(cx - side / 2), -(cy - side / 2));
            m.postScale(k, k);
            cv.drawBitmap(big, m, new Paint(Paint.FILTER_BITMAP_FLAG));
            float[][] p = Ai.parts(c, sq, quarter);
            sq.recycle();
            // back over the small copy: each pixel of it that falls in the square
            float sx = bw / (float) w, sy = bh / (float) h;
            for (int y = 0; y < h; y++) {
                float py = ((y + 0.5f) * sy - (cy - side / 2)) * k;
                if (py < 0 || py >= 255) continue;
                for (int x = 0; x < w; x++) {
                    float pxx = ((x + 0.5f) * sx - (cx - side / 2)) * k;
                    if (pxx < 0 || pxx >= 255) continue;
                    int ix = (int) pxx, iy = (int) py;
                    float ax = pxx - ix, ay = py - iy;
                    for (int q = 1; q < 5; q++) {
                        float[] a = p[q];
                        float v = (a[iy * 256 + ix] * (1 - ax) + a[iy * 256 + ix + 1] * ax) * (1 - ay)
                                + (a[(iy + 1) * 256 + ix] * (1 - ax) + a[(iy + 1) * 256 + ix + 1] * ax) * ay;
                        int i = y * w + x;
                        if (v > out[q][i]) out[q][i] = v;
                    }
                }
            }
        }
        return out;
    }

    /** Boxes (x0, y0, x1, y1 over an n x n map) around the people found, largest first, up to four. */
    static List<int[]> people(byte[] scene, int n) {
        int g = 4, m = n / g; // on a coarse grid: quick, and joins a person cut by a thin thing
        boolean[] on = new boolean[m * m];
        for (int y = 0; y < m; y++)
            for (int x = 0; x < m; x++) {
                int cnt = 0;
                for (int j = 0; j < g; j++) for (int i = 0; i < g; i++) if (scene[(y * g + j) * n + x * g + i] == 13) cnt++;
                on[y * m + x] = cnt * 3 >= g * g;
            }
        List<int[]> found = new ArrayList<int[]>();
        int[] stack = new int[m * m];
        boolean[] seen = new boolean[m * m];
        for (int s = 0; s < on.length; s++) {
            if (!on[s] || seen[s]) continue;
            int sp = 0, area = 0, x0 = m, y0 = m, x1 = 0, y1 = 0;
            stack[sp++] = s;
            seen[s] = true;
            while (sp > 0) {
                int i = stack[--sp], x = i % m, y = i / m;
                area++;
                x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y);
                for (int d = 0; d < 4; d++) {
                    int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = y + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    if (nx < 0 || ny < 0 || nx >= m || ny >= m) continue;
                    int j = ny * m + nx;
                    if (on[j] && !seen[j]) { seen[j] = true; stack[sp++] = j; }
                }
            }
            if (area * 200 >= m * m) found.add(new int[] { x0 * g, y0 * g, (x1 + 1) * g, (y1 + 1) * g, area });
        }
        java.util.Collections.sort(found, new java.util.Comparator<int[]>() {
            public int compare(int[] a, int[] b) { return b[4] - a[4]; }
        });
        while (found.size() > 4) found.remove(found.size() - 1);
        return found;
    }

    // ---------------------------------------------------------------- eyes

    /** The eyes of everyone found (their outlines, a little wider, softened), or null without any. */
    private float[] findEyes() {
        float k = Math.min(1f, 1280f / Math.max(big.getWidth(), big.getHeight()));
        Bitmap s = k < 1 ? Bitmap.createScaledBitmap(big, Math.round(big.getWidth() * k), Math.round(big.getHeight() * k), true) : big;
        List<Ai.Face> faces = Ai.faces(c, s, quarter);
        float sx = w / (float) s.getWidth(), sy = h / (float) s.getHeight();
        if (s != big) s.recycle();
        // drawn four times larger than the map, then made smaller: smooth outlines on small eyes
        int up = 4;
        Bitmap b = Bitmap.createBitmap(w * up, h * up, Bitmap.Config.ALPHA_8);
        Canvas cv = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        boolean any = false;
        for (Ai.Face f : faces) {
            if (f.score <= 0 || f.eyeL == null) continue;
            for (float[] e : new float[][] { f.eyeL, f.eyeR }) {
                float mx = 0, my = 0;
                int n = e.length / 2;
                for (int i = 0; i < n; i++) { mx += e[i * 2]; my += e[i * 2 + 1]; }
                mx /= n; my /= n;
                Path path = new Path();
                for (int i = 0; i < n; i++) {
                    float x = (mx + (e[i * 2] - mx) * 1.15f) * sx * up, y = (my + (e[i * 2 + 1] - my) * 1.3f) * sy * up;
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                path.close();
                cv.drawPath(path, p);
                any = true;
            }
        }
        if (!any) { b.recycle(); return null; }
        Bitmap d = Bitmap.createScaledBitmap(b, w, h, true);
        b.recycle();
        int[] a = new int[w * h];
        d.getPixels(a, 0, w, 0, 0, w, h);
        d.recycle();
        float[] m = new float[w * h];
        for (int i = 0; i < m.length; i++) m[i] = (a[i] >>> 24) / 255f;
        return m;
    }

    // ---------------------------------------------------------------- depth

    /** How near each part of the photo is (518 x 518 over it, squeezed; 1 nearest), kept between visits. */
    synchronized float[] depth() {
        if (depth != null) return depth;
        File f = depthKey == null ? null : new File(new File(c.getCacheDir(), "depth"), depthKey + (quarter == 0 ? "" : "_q" + quarter) + ".bin");
        if (f != null && f.length() == 518 * 518 * 4) {
            try {
                java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(f), 65536));
                try {
                    float[] d = new float[518 * 518];
                    for (int i = 0; i < d.length; i++) d[i] = in.readFloat();
                    return depth = d;
                } finally { in.close(); }
            } catch (Exception ignored) {}
        }
        depth = Ai.depth(c, big, quarter);
        if (f != null) try {
            f.getParentFile().mkdirs();
            java.io.DataOutputStream o = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(f), 65536));
            try { for (float v : depth) o.writeFloat(v); } finally { o.close(); }
        } catch (Exception ignored) {}
        return depth;
    }

    /** Keeps a folder of kept results (depth maps, erased patches) under max bytes: the oldest go first. */
    static void trim(File dir, long max) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        java.util.Arrays.sort(fs, new java.util.Comparator<File>() {
            public int compare(File x, File y) { return Long.compare(y.lastModified(), x.lastModified()); }
        });
        long total = 0;
        for (File f : fs) { total += f.length(); if (total > max) f.delete(); }
    }

    /** The kept depth maps and erased patches, trimmed (off the main thread). */
    static void trimCaches(final Context c) {
        new Thread(new Runnable() {
            public void run() {
                trim(new File(c.getCacheDir(), "depth"), 64L << 20);
                trim(new File(c.getCacheDir(), "erase"), 128L << 20);
            }
        }, "trim").start();
    }

    /** The depth over a dw x dh copy, its edges snapped to the photo's (gray: the photo's brightness there). */
    static float[] depthOver(float[] d518, float[] gray, int dw, int dh) {
        float[] d = MaskPainter.resample(d518, 518, 518, dw, dh);
        return MaskPainter.snap(d, gray, dw, dh, Math.max(2, Math.max(dw, dh) / 128), 2e-3f);
    }

    /** Where to focus to keep the subject sharp: the near things in the middle of the photo. */
    static float autoFocus(float[] d518) {
        int n = 518;
        float[] mid = new float[(n / 2) * (n / 2)];
        int k = 0;
        for (int y = n / 4; y < n / 4 + n / 2; y++) for (int x = n / 4; x < n / 4 + n / 2; x++) mid[k++] = d518[y * n + x];
        java.util.Arrays.sort(mid, 0, k);
        return mid[(int) (k * 0.85f)];
    }

    /** The haze colour for fog: the far parts of the photo, made lighter (linear light). */
    static float[] fogColour(int[] px, int pw, int ph, float[] d518) {
        double r = 0, g = 0, b = 0, n = 0;
        for (int y = 0; y < ph; y++)
            for (int x = 0; x < pw; x++) {
                float d = d518[Math.min(517, y * 518 / ph) * 518 + Math.min(517, x * 518 / pw)];
                if (d > 0.15f) continue;
                int q = px[y * pw + x];
                r += lin((q >> 16) & 255); g += lin((q >> 8) & 255); b += lin(q & 255); n++;
            }
        if (n < 10) return new float[] { 0.75f, 0.78f, 0.82f };
        float fr = (float) (r / n), fg = (float) (g / n), fb = (float) (b / n);
        float l = 0.2126f * fr + 0.7152f * fg + 0.0722f * fb;
        float k = Math.max(0.6f, Math.min(1.0f, l * 1.6f)) / Math.max(1e-3f, l);
        // mostly grey-blue, a little of the scene's own far colour
        return new float[] { 0.5f * fr * k + 0.5f * 0.74f, 0.5f * fg * k + 0.5f * 0.78f, 0.5f * fb * k + 0.5f * 0.84f };
    }

    private static double lin(int v) {
        double c = v / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
