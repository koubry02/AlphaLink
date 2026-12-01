package com.instanttransfer.phone;

/** Tone curves: smooth, never-reversing curves through the points you place, baked into a 256-entry table. */
final class Curves {
    private Curves() {}

    /** Points as x0,y0,x1,y1... (any order, 0..1). Empty means the straight line. */
    static float[] table(float[] pts) {
        int n = pts.length / 2;
        float[] out = new float[256];
        if (n == 0) {
            for (int i = 0; i < 256; i++) out[i] = i / 255f;
            return out;
        }
        // sort by x, add the ends if missing
        float[][] p = new float[n + 2][];
        int k = 0;
        for (int i = 0; i < n; i++) p[k++] = new float[] { pts[i * 2], pts[i * 2 + 1] };
        java.util.Arrays.sort(p, 0, k, new java.util.Comparator<float[]>() {
            public int compare(float[] a, float[] b) { return Float.compare(a[0], b[0]); }
        });
        java.util.List<float[]> list = new java.util.ArrayList<float[]>();
        if (p[0][0] > 0.001f) list.add(new float[] { 0, 0 });
        for (int i = 0; i < k; i++) list.add(p[i]);
        if (p[k - 1][0] < 0.999f) list.add(new float[] { 1, 1 });
        int m = list.size();
        float[] x = new float[m], y = new float[m];
        for (int i = 0; i < m; i++) { x[i] = list.get(i)[0]; y[i] = list.get(i)[1]; }
        // monotone cubic (Fritsch-Carlson) so the curve never overshoots between points
        float[] d = new float[m - 1], t = new float[m];
        for (int i = 0; i < m - 1; i++) d[i] = (y[i + 1] - y[i]) / Math.max(1e-5f, x[i + 1] - x[i]);
        t[0] = d[0];
        t[m - 1] = d[m - 2];
        for (int i = 1; i < m - 1; i++) t[i] = d[i - 1] * d[i] <= 0 ? 0 : (d[i - 1] + d[i]) / 2;
        for (int i = 0; i < m - 1; i++) {
            if (d[i] == 0) { t[i] = 0; t[i + 1] = 0; continue; }
            float a = t[i] / d[i], b = t[i + 1] / d[i], s = a * a + b * b;
            if (s > 9) { float tau = 3 / (float) Math.sqrt(s); t[i] = tau * a * d[i]; t[i + 1] = tau * b * d[i]; }
        }
        int seg = 0;
        for (int i = 0; i < 256; i++) {
            float v = i / 255f;
            while (seg < m - 2 && v > x[seg + 1]) seg++;
            float h = Math.max(1e-5f, x[seg + 1] - x[seg]), u = Math.max(0, Math.min(1, (v - x[seg]) / h));
            float h00 = 2 * u * u * u - 3 * u * u + 1, h10 = u * u * u - 2 * u * u + u, h01 = -2 * u * u * u + 3 * u * u, h11 = u * u * u - u * u;
            float r = h00 * y[seg] + h10 * h * t[seg] + h01 * y[seg + 1] + h11 * h * t[seg + 1];
            out[i] = v < x[0] ? y[0] : v > x[m - 1] ? y[m - 1] : r;
            out[i] = Math.max(0, Math.min(1, out[i]));
        }
        return out;
    }

    /** All four curves as the engine's RGBA table: each colour's own curve after the overall one. */
    static byte[] rgba(float[][] curves) {
        float[] all = table(curves[0]), r = table(curves[1]), g = table(curves[2]), b = table(curves[3]);
        byte[] out = new byte[256 * 4];
        for (int i = 0; i < 256; i++) {
            out[i * 4] = (byte) Math.round(at(r, all[i]) * 255);
            out[i * 4 + 1] = (byte) Math.round(at(g, all[i]) * 255);
            out[i * 4 + 2] = (byte) Math.round(at(b, all[i]) * 255);
            out[i * 4 + 3] = (byte) 255;
        }
        return out;
    }

    static float at(float[] t, float v) {
        float f = Math.max(0, Math.min(1, v)) * 255;
        int i = Math.min(254, (int) f);
        return t[i] + (t[i + 1] - t[i]) * (f - i);
    }
}
