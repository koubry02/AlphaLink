package com.instanttransfer.phone;

/**
 * Lens correction from the RAW file itself. Sony writes the camera's own correction tables for
 * the lens on the camera into every ARW (tags 0x7037 distortion, 0x7035 colour fringing,
 * 0x7032 vignetting, in the RAW's own directory), so no lens database is needed. The tables
 * are spline knots spread from the centre to the corner, read the way darktable and ART do:
 * distortion 2^-14 steps, fringing 2^-21 steps (red and blue), vignetting as a brightness falloff.
 */
final class LensFix {

    final float[] dist, red, blue, vig; // per knot: radius factor (distortion, red, blue), falloff
    final int n;

    private LensFix(int n) {
        this.n = n;
        dist = new float[n]; red = new float[n]; blue = new float[n]; vig = new float[n];
    }

    /** From the three tags (first value: how many follow), or null when there's nothing usable. */
    static LensFix of(long[] d, long[] ca, long[] v) {
        if (d == null || d.length < 3 || d[0] < 2 || d[0] > d.length - 1) return null;
        int n = (int) d[0];
        LensFix f = new LensFix(n);
        boolean any = false;
        for (int i = 0; i < n; i++) {
            f.dist[i] = 1 + d[1 + i] / 16384f;
            any |= d[1 + i] != 0;
        }
        boolean hasCa = ca != null && ca.length >= 1 + 2 * n && ca[0] == 2 * n;
        boolean hasVig = v != null && v.length >= 1 + n && v[0] == n;
        for (int i = 0; i < n; i++) {
            f.red[i] = hasCa ? 1 + ca[1 + i] / 2097152f : 1;
            f.blue[i] = hasCa ? 1 + ca[1 + n + i] / 2097152f : 1;
            if (hasVig) {
                float g = (float) Math.pow(2, 0.5 - Math.pow(2, v[1 + i] / 8192.0 - 1));
                f.vig[i] = g * g;
            } else f.vig[i] = 1;
            any |= f.red[i] != 1 || f.blue[i] != 1 || f.vig[i] != 1;
        }
        return any ? f : null;
    }

    /** Linear spline over the knots, which sit at (i + 0.5) / (n - 1) of the half-diagonal. */
    float at(float[] k, float r) {
        float x = r * (n - 1) - 0.5f;
        if (x <= 0) return k[0];
        int i = (int) x;
        if (i >= n - 1) return k[n - 1];
        float t = x - i;
        return k[i] * (1 - t) + k[i + 1] * t;
    }

    /** How much the frame grows so the corrected picture has no empty edges. */
    float scale() {
        float s = 0;
        for (int i = 0; i <= 200; i++) {
            float r = 0.5f + 0.5f * i / 200f;
            s = Math.max(s, at(dist, r) * Math.max(at(red, r), Math.max(1, at(blue, r))));
        }
        return s <= 0 ? 1 : s;
    }

    private static float[] HALF;

    private static float[] halfTable() {
        if (HALF != null) return HALF;
        float[] t = new float[65536];
        for (int h = 0; h < 65536; h++) {
            int s = (h >> 15) & 1, e = (h >> 10) & 31, m = h & 1023;
            float v;
            if (e == 0) v = m / 1024f * (float) Math.pow(2, -14);
            else if (e == 31) v = m == 0 ? Float.POSITIVE_INFINITY : Float.NaN;
            else v = (1 + m / 1024f) * (float) Math.pow(2, e - 15);
            t[h] = s == 1 ? -v : v;
        }
        return HALF = t;
    }

    /**
     * Corrects an RGBA half-float picture in place. rmax: the full frame's half-diagonal in its
     * pixels (the picture may be a centred band of the frame, as in 16:9).
     */
    void apply(java.nio.ShortBuffer px, int w, int h, float rmax) {
        float[] H = halfTable();
        float cx = w / 2f, cy = h / 2f, s = scale();
        // the furthest a sample can come from, in rows
        int reach = 8;
        for (int i = 0; i <= 100; i++) {
            float r = i / 100f;
            float far = Math.abs(1 - at(dist, r) * Math.max(at(red, r), at(blue, r)) / s) * r * rmax;
            reach = Math.max(reach, (int) Math.ceil(far) + 4);
        }
        reach = Math.min(reach, h);
        int rows = 2 * reach + 3;
        short[][] ring = new short[rows][];
        int[] ringRow = new int[rows];
        java.util.Arrays.fill(ringRow, -1);
        int loaded = -1; // original rows copied up to here
        short[] line = new short[w * 4];
        // the curves by radius, looked up instead of worked out per pixel
        final int L = 4096;
        float[] lg = new float[L + 1], lr = new float[L + 1], lb = new float[L + 1], ll = new float[L + 1];
        for (int i = 0; i <= L; i++) {
            float r = 1.5f * i / L, g = at(dist, r) / s;
            lg[i] = g; lr[i] = g * at(red, r); lb[i] = g * at(blue, r);
            ll[i] = 1f / Math.max(0.2f, at(vig, r * g));
        }
        float toIndex = L / (1.5f * rmax);
        for (int y = 0; y < h; y++) {
            int need = Math.min(h - 1, y + reach + 1);
            while (loaded < need) {
                loaded++;
                int slot = loaded % rows;
                if (ring[slot] == null) ring[slot] = new short[w * 4];
                px.position(loaded * w * 4);
                px.get(ring[slot]);
                ringRow[slot] = loaded;
            }
            float dy = y + 0.5f - cy;
            for (int x = 0; x < w; x++) {
                float dx = x + 0.5f - cx;
                int li = Math.min(L, (int) ((float) Math.sqrt(dx * dx + dy * dy) * toIndex));
                float g = lg[li], gr = lr[li], gb = lb[li];
                int o = x * 4;
                // vignetting belongs to where the light landed: the source radius
                float lift = ll[li];
                line[o] = RawDeveloper.half(lift * sample(ring, ringRow, rows, H, cx + dx * gr - 0.5f, cy + dy * gr - 0.5f, w, h, 0));
                line[o + 1] = RawDeveloper.half(lift * sample(ring, ringRow, rows, H, cx + dx * g - 0.5f, cy + dy * g - 0.5f, w, h, 1));
                line[o + 2] = RawDeveloper.half(lift * sample(ring, ringRow, rows, H, cx + dx * gb - 0.5f, cy + dy * gb - 0.5f, w, h, 2));
                line[o + 3] = (short) 0x3C00;
            }
            px.position(y * w * 4);
            px.put(line);
        }
        px.position(0);
    }

    private static float sample(short[][] ring, int[] ringRow, int rows, float[] H, float fx, float fy, int w, int h, int c) {
        fx = Math.max(0, Math.min(w - 1.001f, fx));
        fy = Math.max(0, Math.min(h - 1.001f, fy));
        int x = (int) fx, y = (int) fy;
        float tx = fx - x, ty = fy - y;
        short[] a = row(ring, ringRow, rows, y), b = row(ring, ringRow, rows, y + 1);
        if (a == null) a = b;
        if (b == null) b = a;
        if (a == null) return 0;
        int i = x * 4 + c, j = i + 4;
        float top = H[a[i] & 0xFFFF] * (1 - tx) + H[a[j] & 0xFFFF] * tx;
        float bot = H[b[i] & 0xFFFF] * (1 - tx) + H[b[j] & 0xFFFF] * tx;
        return top * (1 - ty) + bot * ty;
    }

    private static short[] row(short[][] ring, int[] ringRow, int rows, int y) {
        int slot = y % rows;
        return ringRow[slot] == y ? ring[slot] : null;
    }

    /** The same correction on a small float RGB copy (the editor's preview), returning a new array. */
    float[] apply(float[] rgb, int w, int h, float rmax) {
        float[] out = new float[rgb.length];
        float cx = w / 2f, cy = h / 2f, s = scale();
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float dx = x + 0.5f - cx, dy = y + 0.5f - cy;
                float r = (float) Math.sqrt(dx * dx + dy * dy) / rmax;
                float g = at(dist, r) / s;
                float lift = 1f / Math.max(0.2f, at(vig, r * g));
                float[] gs = { g * at(red, r), g, g * at(blue, r) };
                for (int c = 0; c < 3; c++) {
                    float fx = Math.max(0, Math.min(w - 1.001f, cx + dx * gs[c] - 0.5f)), fy = Math.max(0, Math.min(h - 1.001f, cy + dy * gs[c] - 0.5f));
                    int ix = (int) fx, iy = (int) fy;
                    float tx = fx - ix, ty = fy - iy;
                    int i00 = (iy * w + ix) * 3 + c;
                    float v = (rgb[i00] * (1 - tx) + rgb[i00 + 3] * tx) * (1 - ty) + (rgb[i00 + w * 3] * (1 - tx) + rgb[i00 + w * 3 + 3] * tx) * ty;
                    out[(y * w + x) * 3 + c] = v * lift;
                }
            }
        return out;
    }
}
