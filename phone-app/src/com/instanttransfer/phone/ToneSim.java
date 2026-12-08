package com.instanttransfer.phone;

/**
 * The editor's light and colour sliders on the CPU, on a small copy of the photo: the same
 * formulas as EditEngine's shader (white balance, exposure, shadows, highlights, whites, blacks,
 * the RAW shoulder, contrast, vibrance, saturation). Auto edit and Tips use it to measure what an
 * edit will look like, instead of guessing from the untouched photo. Clarity, curves, masks and
 * looks are left out: they don't change what Auto measures much.
 */
final class ToneSim {
    /** Linear light per pixel, from the small copy. */
    final float[] r, g, b;
    /** The source's own brightness (sRGB, 0..1), to tell clipped-at-capture from clipped-by-edit. */
    final float[] srcY;
    /** The source's brightest channel (sRGB, 0..1): a sky can clip in blue alone. */
    final float[] srcMax;
    final int n;
    /** Rendered like the editor shows a RAW: +0.5 EV, a little contrast and a soft shoulder. */
    final boolean raw;

    /** Brightness of the rendered pixels (sRGB, 0..1) and their saturation, after render(). */
    final float[] y, sat;
    /** The brightest rendered channel per pixel, after render(). */
    final float[] top;
    /** When set, render() also writes the rendered colours here (tests). */
    int[] out;

    ToneSim(int[] argb, boolean raw) {
        this(argb, raw, Math.max(1, argb.length / 20000));
    }

    ToneSim(int[] argb, boolean raw, int step) {
        this.raw = raw;
        n = (argb.length + step - 1) / step;
        r = new float[n]; g = new float[n]; b = new float[n]; srcY = new float[n]; srcMax = new float[n];
        y = new float[n]; sat = new float[n]; top = new float[n];
        for (int i = 0, j = 0; i < argb.length && j < n; i += step, j++) {
            int q = argb[i];
            float rs = (q >> 16 & 0xFF) / 255f, gs = (q >> 8 & 0xFF) / 255f, bs = (q & 0xFF) / 255f;
            r[j] = lin(rs); g[j] = lin(gs); b[j] = lin(bs);
            srcY[j] = 0.2126f * rs + 0.7152f * gs + 0.0722f * bs;
            srcMax[j] = Math.max(rs, Math.max(gs, bs));
        }
    }

    static float lin(float v) {
        return v <= 0.04045f ? v / 12.92f : (float) Math.pow((v + 0.055f) / 1.055f, 2.4f);
    }

    static float srgb(float v) {
        if (v <= 0) return 0;
        return v <= 0.0031308f ? v * 12.92f : 1.055f * (float) Math.pow(v, 1 / 2.4) - 0.055f;
    }

    private static float smooth(float e0, float e1, float x) {
        float t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** Renders every pixel with these sliders into y and sat. */
    void render(EditParams p) {
        float wr = (float) Math.exp(0.35 * p.temp), wg = (float) Math.exp(-0.25 * p.tint), wb = (float) Math.exp(-0.35 * p.temp);
        float wl = 0.2126f * wr + 0.7152f * wg + 0.0722f * wb;
        float gain = (float) Math.pow(2, p.exposure + (raw ? 0.5f : 0f));
        wr *= gain / wl; wg *= gain / wl; wb *= gain / wl;
        float b0 = -p.blacks * 0.12f, w0 = 1 - p.whites * 0.18f, span = Math.max(0.05f, w0 - b0);
        float k = raw ? 0.78f : 1f;
        float cc = p.contrast + (raw ? 0.2f : 0f);
        for (int i = 0; i < n; i++) {
            float lr = r[i] * wr, lg = g[i] * wg, lb = b[i] * wb;
            float L = 0.2126f * lr + 0.7152f * lg + 0.0722f * lb;
            float v = (float) Math.pow(Math.max(L, 0), 1 / 2.2);
            float wsd = 1 - smooth(0, 0.55f, v), whi = smooth(0.45f, 1, v);
            v += p.shadows * 0.3f * wsd * (1 - 0.5f * wsd);
            v += p.highlights * 0.3f * whi;
            v = (v - b0) / span;
            if (v > k) v = k + (v - k) / (1 + (v - k) / Math.max(1 - k, 0.02f));
            v = Math.max(0, Math.min(1, v));
            if (cc > 0) v = v + (v * v * (3 - 2 * v) - v) * Math.min(cc, 1);
            else v = 0.5f + (v - 0.5f) * (1 + 0.6f * cc);
            float Ln = (float) Math.pow(Math.max(v, 0), 2.2);
            float m = Math.min(Ln / Math.max(L, 1e-5f), 16);
            lr *= m; lg *= m; lb *= m;
            float gl = 0.2126f * lr + 0.7152f * lg + 0.0722f * lb;
            float mx = Math.max(lr, Math.max(lg, lb)), mn = Math.min(lr, Math.min(lg, lb));
            float s0 = mx > 0 ? (mx - mn) / mx : 0;
            float s = (1 + p.saturation) * (1 + p.vibrance * (1 - s0) * 0.9f);
            lr = gl + (lr - gl) * s; lg = gl + (lg - gl) * s; lb = gl + (lb - gl) * s;
            float cr = Math.min(1, srgb(lr)), cg = Math.min(1, srgb(lg)), cb = Math.min(1, srgb(lb));
            y[i] = 0.2126f * cr + 0.7152f * cg + 0.0722f * cb;
            if (out != null) out[i] = 0xFF000000 | Math.round(cr * 255) << 16 | Math.round(cg * 255) << 8 | Math.round(cb * 255);
            float cx = Math.max(cr, Math.max(cg, cb)), cn = Math.min(cr, Math.min(cg, cb));
            sat[i] = cx > 0 ? (cx - cn) / cx : 0;
            top[i] = cx;
        }
    }

    /** The f-th fraction of the rendered brightness (0.5 is the median). */
    float pct(float f) {
        int[] h = new int[1024];
        for (int i = 0; i < n; i++) h[Math.min(1023, (int) (y[i] * 1023.999f))]++;
        int want = Math.max(1, (int) (n * f)), acc = 0;
        for (int i = 0; i < 1024; i++) { acc += h[i]; if (acc >= want) return i / 1023f; }
        return 1;
    }

    /** Share of pixels the edit clips (in any channel) that weren't clipped in the photo itself. */
    float blownByEdit() {
        int c = 0;
        for (int i = 0; i < n; i++) if (top[i] >= 0.99f && srcMax[i] < 0.97f) c++;
        return c / (float) n;
    }

    /** Share of the photo's own pixels (before any edit) with a channel at th or above. */
    float brightShare(float th) {
        int c = 0;
        for (int i = 0; i < n; i++) if (srcMax[i] >= th) c++;
        return c / (float) n;
    }

    /** Share of pixels that are white in the rendered photo, whatever the cause. */
    float blown() {
        int c = 0;
        for (int i = 0; i < n; i++) if (y[i] >= 0.985f) c++;
        return c / (float) n;
    }

    /** The photo's own median brightness (sRGB, 0..1), before any edit. */
    float srcMedian() {
        int[] h = new int[256];
        for (int i = 0; i < n; i++) h[Math.min(255, (int) (srcY[i] * 255.999f))]++;
        int want = Math.max(1, n / 2), acc = 0;
        for (int i = 0; i < 256; i++) { acc += h[i]; if (acc >= want) return i / 255f; }
        return 1;
    }

    float meanSat() {
        double s = 0;
        for (int i = 0; i < n; i++) s += sat[i];
        return (float) (s / n);
    }
}
