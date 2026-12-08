package com.instanttransfer.phone;

/**
 * Turns the masks of an edit into one small RGBA image over the photo (one mask per channel):
 * brush dabs, linear and radial gradients, and sky found from the photo itself.
 */
final class MaskPainter {
    private MaskPainter() {}

    /** Size of the mask image for a source of w x h: long side 1024. */
    static int[] size(int w, int h) {
        float k = 1024f / Math.max(w, h);
        return new int[] { Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)) };
    }

    /** What the painter needs besides the edit: the sky, depth, kept maps and the photo for snapping edges. */
    static final class Inputs {
        float[] sky; int sw, sh;          // the sky's likelihood over the photo, or null
        float[] depth; int dw, dh;        // how near each part is (1 nearest), or null
        float[] guide;                     // the photo's brightness at the mask's size, for edges; or null
        android.content.Context c;         // for kept maps (LayerStore); or null
        byte[] prev; int only = -1;        // while one layer is painted: the last image, and that layer alone redone
    }

    static Inputs inputs(float[] sky, int sw, int sh, float[] depth, int dw, int dh) {
        Inputs in = new Inputs();
        in.sky = sky; in.sw = sw; in.sh = sh; in.depth = depth; in.dw = dw; in.dh = dh;
        return in;
    }

    /**
     * Every layer over the photo, mw x mh: two RGBA images one after the other (layers 1-4, then
     * 5-8), each channel how much that layer applies (its opacity in; hidden ones nothing).
     */
    static byte[] paint(EditParams p, int mw, int mh, Inputs in) {
        int n = Math.min(EditParams.MAX_LAYERS, p.masks.size());
        boolean reuse = in.prev != null && in.prev.length == mw * mh * 8 && in.only >= 0 && in.only < n;
        byte[] out = reuse ? in.prev.clone() : new byte[mw * mh * 8];
        for (int i = 0; i < n; i++) {
            if (reuse && i != in.only) continue;
            EditParams.Mask m = p.masks.get(i);
            if (reuse) { int pl = i < 4 ? 0 : mw * mh * 4, c = i % 4; for (int k = 0; k < mw * mh; k++) out[pl + k * 4 + c] = 0; }
            if (m.hidden || m.opacity <= 0) continue;
            float[] ch = area(m, mw, mh, in);
            int plane = i < 4 ? 0 : mw * mh * 4, c = i % 4;
            float op = Math.min(1, m.opacity);
            for (int k = 0; k < ch.length; k++) out[plane + k * 4 + c] = (byte) Math.round(Math.max(0, Math.min(1, ch[k] * op)) * 255);
        }
        return out;
    }

    /** Where one layer applies, 0..1 over mw x mh: its kind (or kept map), inverted if asked, then the brush on top. */
    static float[] area(EditParams.Mask m, int mw, int mh, Inputs in) {
        float[] ch = base(m, mw, mh, in);
        boolean painted = m.type.equals("Brush") && m.ref == null; // a brush layer is its strokes: inverted, everywhere else
        if (painted) brush(m, ch, mw, mh);
        if (m.invert) for (int k = 0; k < ch.length; k++) ch[k] = 1 - ch[k];
        if (!painted && m.dabs.length > 0) brush(m, ch, mw, mh); // touched up with the brush, on what's shown
        if (m.snap && in.guide != null && in.guide.length == ch.length) ch = snap(ch, in.guide, mw, mh, Math.max(2, Math.max(mw, mh) / 256), 4e-4f);
        return ch;
    }

    /** A layer's kind alone (or its kept map), before invert and brush. */
    static float[] base(EditParams.Mask m, int mw, int mh, Inputs in) {
        float[] ch = new float[mw * mh];
        LayerStore.Map kept = m.ref != null && in.c != null ? LayerStore.get(in.c, m.ref) : null;
        if (kept != null) skyInto(kept.v, kept.w, kept.h, ch, mw, mh);
        else if (m.type.equals("Linear")) linear(m, ch, mw, mh);
        else if (m.type.equals("Radial")) radial(m, ch, mw, mh);
        else if (m.type.equals("Sky")) skyInto(in.sky, in.sw, in.sh, ch, mw, mh);
        else if (m.type.equals("Subject") || Finder.found(m.type)) skyInto(m.subject, m.subjectW, m.subjectH, ch, mw, mh);
        else if (m.type.equals("Depth")) near(m, in.depth, in.dw, in.dh, ch, mw, mh);
        return ch;
    }

    private static float smooth(float e0, float e1, float x) {
        float t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** Full at the start point, gone by the end point. */
    private static void linear(EditParams.Mask m, float[] ch, int w, int h) {
        float dx = m.x1 - m.x0, dy = m.y1 - m.y0, len2 = Math.max(1e-6f, dx * dx + dy * dy);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float u = ((x + 0.5f) / w - m.x0) * dx + ((y + 0.5f) / h - m.y0) * dy;
                ch[y * w + x] = 1 - smooth(0, 1, u / len2);
            }
    }

    /** Full inside an ellipse, fading out over the feather. */
    private static void radial(EditParams.Mask m, float[] ch, int w, int h) {
        float rx = Math.max(0.01f, Math.abs(m.x1)), ry = Math.max(0.01f, Math.abs(m.y1)), f = Math.max(0.05f, m.feather);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float ux = ((x + 0.5f) / w - m.x0) / rx, uy = ((y + 0.5f) / h - m.y0) / ry;
                float r = (float) Math.sqrt(ux * ux + uy * uy);
                ch[y * w + x] = 1 - smooth(1 - f, 1, r);
            }
    }

    /** The near part of the photo, out to the mask's reach (x0: 0 nearest .. 1 farthest), feathered. */
    private static void near(EditParams.Mask m, float[] depth, int dw, int dh, float[] ch, int w, int h) {
        if (depth == null) return;
        skyInto(depth, dw, dh, ch, w, h);
        float f = Math.max(0.02f, m.feather * 0.5f);
        for (int i = 0; i < ch.length; i++) ch[i] = 1 - smooth(m.x0 - f / 2, m.x0 + f / 2, 1 - ch[i]);
    }

    /** Soft round dabs; pressure (from the S Pen) is already in each dab's strength. */
    private static void brush(EditParams.Mask m, float[] ch, int w, int h) {
        float[] d = m.dabs;
        for (int k = 0; k + 3 < d.length; k += 4) {
            float cx = d[k] * w, cy = d[k + 1] * h, r = Math.max(1, d[k + 2] * Math.max(w, h)), s = d[k + 3];
            int x0 = Math.max(0, (int) (cx - r)), x1 = Math.min(w - 1, (int) (cx + r)), y0 = Math.max(0, (int) (cy - r)), y1 = Math.min(h - 1, (int) (cy + r));
            for (int y = y0; y <= y1; y++)
                for (int x = x0; x <= x1; x++) {
                    float dist = (float) Math.hypot(x + 0.5f - cx, y + 0.5f - cy) / r;
                    if (dist >= 1) continue;
                    float a = (1 - smooth(0.5f, 1, dist)) * Math.abs(s);
                    int i = y * w + x;
                    ch[i] = s >= 0 ? ch[i] + (1 - ch[i]) * a : ch[i] * (1 - a);
                }
        }
    }

    /** A map of sw x sh stretched to w x h, bilinear. */
    static float[] resample(float[] src, int sw, int sh, int w, int h) {
        float[] out = new float[w * h];
        skyInto(src, sw, sh, out, w, h);
        return out;
    }

    /** Brightness 0..1 of each pixel. */
    static float[] gray(int[] px) {
        float[] g = new float[px.length];
        for (int i = 0; i < px.length; i++) {
            int q = px[i];
            g[i] = (0.299f * (q >> 16 & 0xFF) + 0.587f * (q >> 8 & 0xFF) + 0.114f * (q & 0xFF)) / 255f;
        }
        return g;
    }

    /**
     * Snaps a mask's edges to the photo's own edges (a guided filter, He et al.): where the mask
     * is unsure near an outline, it follows the outline in the picture. g: the photo's brightness,
     * same size as the mask.
     */
    static float[] snap(float[] p, float[] g, int w, int h, int r, float eps) {
        float[] mI = box(g, w, h, r), mP = box(p, w, h, r);
        float[] ip = new float[p.length], ii = new float[p.length];
        for (int i = 0; i < p.length; i++) { ip[i] = g[i] * p[i]; ii[i] = g[i] * g[i]; }
        float[] cIP = box(ip, w, h, r), cII = box(ii, w, h, r);
        float[] av = new float[p.length], bv = new float[p.length];
        for (int i = 0; i < p.length; i++) {
            float va = cII[i] - mI[i] * mI[i], co = cIP[i] - mI[i] * mP[i];
            av[i] = co / (va + eps);
            bv[i] = mP[i] - av[i] * mI[i];
        }
        float[] ma = box(av, w, h, r), mb = box(bv, w, h, r);
        float[] out = new float[p.length];
        for (int i = 0; i < p.length; i++) out[i] = Math.max(0, Math.min(1, ma[i] * g[i] + mb[i]));
        return out;
    }

    /** Mean over a (2r+1)^2 square, clipped at the borders, through a summed-area table. */
    private static float[] box(float[] a, int w, int h, int r) {
        double[] s = new double[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            double row = 0;
            for (int x = 0; x < w; x++) {
                row += a[y * w + x];
                s[(y + 1) * (w + 1) + x + 1] = s[y * (w + 1) + x + 1] + row;
            }
        }
        float[] out = new float[w * h];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - r), y1 = Math.min(h, y + r + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - r), x1 = Math.min(w, x + r + 1);
                double sum = s[y1 * (w + 1) + x1] - s[y0 * (w + 1) + x1] - s[y1 * (w + 1) + x0] + s[y0 * (w + 1) + x0];
                out[y * w + x] = (float) (sum / ((y1 - y0) * (x1 - x0)));
            }
        }
        return out;
    }

    /**
     * The sky over a w x h copy of the photo: the colour-based guess (hw x hh, from findSky), with
     * the sky model's map (512 x 512, squeezed; null without the model) added, which also takes in
     * clouds, then snapped to the photo's edges.
     */
    static float[] combineSky(float[] guess, int hw, int hh, float[] model, int[] px, int w, int h) {
        float[] p = guess != null ? resample(guess, hw, hh, w, h) : new float[w * h];
        if (model != null) {
            float[] m = resample(model, 512, 512, w, h);
            for (int i = 0; i < p.length; i++) p[i] = Math.max(p[i], m[i]);
        }
        return snap(p, gray(px), w, h, Math.max(2, Math.max(w, h) / 160), 1e-3f);
    }

    /** A subject map (512 x 512, squeezed) over a w x h copy of the photo, snapped to its edges. */
    static float[] snapSubject(float[] map, int[] px, int w, int h) {
        return snap(resample(map, 512, 512, w, h), gray(px), w, h, Math.max(2, Math.max(w, h) / 160), 1e-3f);
    }

    private static void skyInto(float[] sky, int sw, int sh, float[] ch, int w, int h) {
        if (sky == null) return;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float fx = (x + 0.5f) / w * sw - 0.5f, fy = (y + 0.5f) / h * sh - 0.5f;
                int ix = Math.max(0, Math.min(sw - 2, (int) fx)), iy = Math.max(0, Math.min(sh - 2, (int) fy));
                float ax = Math.max(0, Math.min(1, fx - ix)), ay = Math.max(0, Math.min(1, fy - iy));
                float a = sky[iy * sw + ix] * (1 - ax) + sky[iy * sw + ix + 1] * ax, b = sky[(iy + 1) * sw + ix] * (1 - ax) + sky[(iy + 1) * sw + ix + 1] * ax;
                ch[y * w + x] = a * (1 - ay) + b * ay;
            }
    }

    /**
     * Sky from a small copy of the photo (as stored, not turned): bright, blue or pale, smooth,
     * and connected to the top edge of the picture as shown. topSide: 0 top, 1 right, 2 bottom, 3 left.
     */
    static float[] findSky(int[] px, int w, int h, int topSide) {
        float[] like = new float[w * h];
        float[] lum = new float[w * h];
        for (int i = 0; i < px.length; i++) {
            int q = px[i];
            float r = (q >> 16 & 0xFF) / 255f, g = (q >> 8 & 0xFF) / 255f, b = (q & 0xFF) / 255f;
            float l = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            lum[i] = l;
            float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b)), sat = mx > 0 ? (mx - mn) / mx : 0;
            boolean blue = b > r + 0.04f && b >= g - 0.02f;
            boolean pale = sat < 0.18f && l > 0.55f;
            boolean warmSky = r > b && l > 0.5f && sat < 0.5f; // sunsets
            like[i] = blue && l > 0.25f ? 1f : pale ? 0.85f : warmSky ? 0.5f : 0f;
        }
        // smooth areas only: sky has no fine texture
        for (int y = 1; y < h - 1; y++)
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                float gr = Math.abs(lum[i + 1] - lum[i - 1]) + Math.abs(lum[i + w] - lum[i - w]);
                if (gr > 0.12f) like[i] *= 0.2f;
            }
        // keep what's connected to the top of the picture
        boolean[] seen = new boolean[w * h];
        int[] stack = new int[w * h];
        int sp = 0;
        for (int k = 0; k < (topSide % 2 == 0 ? w : h); k++) {
            int x = topSide == 0 || topSide == 2 ? k : topSide == 1 ? w - 1 : 0;
            int y = topSide == 1 || topSide == 3 ? k : topSide == 0 ? 0 : h - 1;
            int i = y * w + x;
            if (like[i] > 0.4f && !seen[i]) { seen[i] = true; stack[sp++] = i; }
        }
        while (sp > 0) {
            int i = stack[--sp], x = i % w, y = i / w;
            int[] nb = { x > 0 ? i - 1 : -1, x < w - 1 ? i + 1 : -1, y > 0 ? i - w : -1, y < h - 1 ? i + w : -1 };
            for (int j : nb) if (j >= 0 && !seen[j] && like[j] > 0.4f) { seen[j] = true; stack[sp++] = j; }
        }
        float[] out = new float[w * h];
        for (int i = 0; i < out.length; i++) out[i] = seen[i] ? Math.min(1, like[i] + 0.2f) : 0;
        // soften the edge
        for (int pass = 0; pass < 2; pass++) {
            float[] t = out.clone();
            for (int y = 1; y < h - 1; y++)
                for (int x = 1; x < w - 1; x++) {
                    int i = y * w + x;
                    out[i] = (t[i] * 4 + t[i - 1] + t[i + 1] + t[i - w] + t[i + w]) / 8f;
                }
        }
        return out;
    }
}
