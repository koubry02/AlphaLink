package com.instanttransfer.phone;

/**
 * One-tap edits from a small copy of the photo, on the phone: levels and white balance from its
 * histogram, and a level horizon from its straight edges. Every result is just slider values,
 * so it can be adjusted after.
 */
final class AutoEdit {
    private AutoEdit() {}

    private static float lin(float v) {
        return v <= 0.04045f ? v / 12.92f : (float) Math.pow((v + 0.055f) / 1.055f, 2.4f);
    }

    /** Exposure, levels, white balance and a little colour, like the big editors' Auto. */
    static void apply(EditParams p, int[] argb) {
        int[] hist = new int[256];
        double sr = 0, sg = 0, sb = 0;
        int mids = 0, clipped = 0, n = argb.length;
        for (int q : argb) {
            int r = q >> 16 & 0xFF, g = q >> 8 & 0xFF, b = q & 0xFF;
            int l = (int) (0.2126f * r + 0.7152f * g + 0.0722f * b);
            hist[Math.min(255, l)]++;
            if (l > 250) clipped++;
            if (l > 50 && l < 205) { // grey-world on the midtones only: skies and shadows don't vote
                sr += lin(r / 255f); sg += lin(g / 255f); sb += lin(b / 255f);
                mids++;
            }
        }
        float lo = pct(hist, n, 0.005f), med = pct(hist, n, 0.5f), hi = pct(hist, n, 0.995f);
        // exposure: bring the median toward a middle grey, gently
        float target = 0.42f, m = Math.max(0.02f, med / 255f);
        float ev = (float) (Math.log(lin(target) / lin(m)) / Math.log(2));
        p.exposure = clampf(ev * 0.7f, -1.5f, 1.5f);
        // levels: whites and blacks to the ends of the histogram
        p.whites = clampf((250 - hi) / 60f, -0.4f, 0.6f);
        p.blacks = clampf((lo - 6) / 40f, -0.3f, 0.6f);
        // a lot of clipped sky: hold the highlights; dark photo: open the shadows
        float clipFrac = clipped / (float) n;
        p.highlights = clampf(-clipFrac * 6f - (p.exposure > 0 ? p.exposure * 0.3f : 0), -0.8f, 0);
        p.shadows = clampf((0.35f - pct(hist, n, 0.2f) / 255f) * 1.2f, 0, 0.6f);
        p.contrast = 0.1f;
        if (mids > 100) {
            double r = sr / mids, g = sg / mids, b = sb / mids;
            // temperature from red against blue, tint from green against both; halfway only
            p.temp = clampf((float) Math.log(b / r) * 0.9f, -0.6f, 0.6f);
            p.tint = clampf((float) Math.log(g / Math.sqrt(r * b)) * 1.2f, -0.4f, 0.4f);
        }
        p.vibrance = 0.2f;
        p.clarity = 0.1f;
    }

    private static float pct(int[] hist, int n, float f) {
        int want = (int) (n * f), acc = 0;
        for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc >= want) return i; }
        return 255;
    }

    private static float clampf(float v, float a, float b) {
        return v < a ? a : v > b ? b : v;
    }

    /**
     * How many degrees to turn the photo clockwise to level it, from its long straight edges
     * (horizons, buildings). 0 when nothing clear is found. Works on a small grey copy.
     */
    static float straighten(int[] argb, int w, int h) {
        float[] y = new float[w * h];
        for (int i = 0; i < y.length; i++) {
            int q = argb[i];
            y[i] = 0.2126f * (q >> 16 & 0xFF) + 0.7152f * (q >> 8 & 0xFF) + 0.0722f * (q & 0xFF);
        }
        final int BINS = 241; // -12..+12 degrees in 0.1 degree steps
        double[] hor = new double[BINS], ver = new double[BINS];
        for (int r = 1; r < h - 1; r++)
            for (int c = 1; c < w - 1; c++) {
                int i = r * w + c;
                float gx = (y[i - w + 1] + 2 * y[i + 1] + y[i + w + 1]) - (y[i - w - 1] + 2 * y[i - 1] + y[i + w - 1]);
                float gy = (y[i + w - 1] + 2 * y[i + w] + y[i + w + 1]) - (y[i - w - 1] + 2 * y[i - w] + y[i - w + 1]);
                double mag = Math.hypot(gx, gy);
                if (mag < 60) continue;
                // edge direction is across the gradient
                double a = Math.toDegrees(Math.atan2(gy, gx)) + 90; // edge angle, y down
                while (a > 90) a -= 180;
                while (a <= -90) a += 180;
                if (Math.abs(a) <= 12) add(hor, a, mag);                              // near horizontal
                else if (Math.abs(Math.abs(a) - 90) <= 12) add(ver, a > 0 ? a - 90 : a + 90, mag); // near vertical
            }
        double[] best = peak(hor), bestV = peak(ver);
        // a clear horizon wins; otherwise verticals (buildings), which are weaker evidence
        double[] use = best[1] >= bestV[1] * 0.8 ? best : bestV;
        if (use[1] <= 0) return 0;
        float tilt = (float) use[0]; // the edges lean this many degrees, clockwise in screen terms
        if (Math.abs(tilt) < 0.2f) return 0;
        return -tilt; // turn the photo the other way to level it
    }

    private static void add(double[] bins, double a, double mag) {
        int k = (int) Math.round((a + 12) * 10);
        if (k >= 0 && k < bins.length) bins[k] += mag;
    }

    /** Smoothed peak: {angle, strength relative to the rest}. */
    private static double[] peak(double[] b) {
        double total = 0;
        for (double v : b) total += v;
        if (total <= 0) return new double[] { 0, 0 };
        double best = -1;
        int at = 0;
        for (int i = 0; i < b.length; i++) {
            double s = 0;
            for (int k = -3; k <= 3; k++) { int j = i + k; if (j >= 0 && j < b.length) s += b[j] * (4 - Math.abs(k)); }
            if (s > best) { best = s; at = i; }
        }
        double strength = best / (total * 16.0 / b.length * 7); // compared with an even spread
        if (strength < 4) return new double[] { 0, 0 };
        return new double[] { at / 10.0 - 12, strength };
    }

    // ---------------------------------------------------------------- learning your style

    private static float[] features(int[] px) {
        int[] hist = new int[256];
        float sat = 0;
        for (int q : px) {
            int r = q >> 16 & 0xFF, g = q >> 8 & 0xFF, b = q & 0xFF;
            hist[Math.min(255, (int) (0.2126f * r + 0.7152f * g + 0.0722f * b))]++;
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            sat += mx > 0 ? (mx - mn) / (float) mx : 0;
        }
        EditParams a = new EditParams();
        apply(a, px);
        return new float[] { pct(hist, px.length, 0.5f) / 255f, pct(hist, px.length, 0.05f) / 255f, pct(hist, px.length, 0.95f) / 255f,
                sat / px.length, a.temp, a.tint };
    }

    private static float[] sliders(EditParams p) {
        return new float[] { p.exposure, p.contrast, p.highlights, p.shadows, p.whites, p.blacks, p.temp, p.tint, p.vibrance, p.saturation, p.clarity };
    }

    /** Remembers how you changed Auto's choice on this photo (kept on the phone, last 200 photos). */
    static void learn(Store s, int[] px, EditParams auto, EditParams mine) {
        try {
            float[] f = features(px), a = sliders(auto), m = sliders(mine);
            float moved = 0;
            for (int i = 0; i < a.length; i++) moved += Math.abs(m[i] - a[i]);
            if (moved < 0.05f) return;
            org.json.JSONArray all = new org.json.JSONArray(s.str("learn") == null ? "[]" : s.str("learn"));
            org.json.JSONObject o = new org.json.JSONObject();
            float[] d = new float[a.length];
            for (int i = 0; i < a.length; i++) d[i] = m[i] - a[i];
            o.put("f", EditParams.arr(f));
            o.put("d", EditParams.arr(d));
            all.put(o);
            org.json.JSONArray keep = new org.json.JSONArray();
            for (int i = Math.max(0, all.length() - 200); i < all.length(); i++) keep.put(all.get(i));
            s.setStr("learn", keep.toString());
        } catch (Exception ignored) {}
    }

    /**
     * Auto, then nudged the way you usually change it on photos like this one (the five most
     * similar you edited). Returns how many of your edits it drew on, 0 when there aren't enough.
     */
    static int applyLearned(Store s, EditParams p, int[] px) {
        try {
            org.json.JSONArray all = new org.json.JSONArray(s.str("learn") == null ? "[]" : s.str("learn"));
            if (all.length() < 3) return 0;
            float[] f = features(px);
            final int K = Math.min(5, all.length());
            float[] bestD = new float[K];
            int[] bestI = new int[K];
            java.util.Arrays.fill(bestD, Float.MAX_VALUE);
            for (int i = 0; i < all.length(); i++) {
                float[] g = EditParams.floats(all.getJSONObject(i).optJSONArray("f"), 6);
                float d = 0;
                for (int k = 0; k < 6; k++) d += (f[k] - g[k]) * (f[k] - g[k]);
                for (int k = 0; k < K; k++) if (d < bestD[k]) {
                    for (int j = K - 1; j > k; j--) { bestD[j] = bestD[j - 1]; bestI[j] = bestI[j - 1]; }
                    bestD[k] = d; bestI[k] = i; break;
                }
            }
            float[] sum = new float[11];
            float wsum = 0;
            for (int k = 0; k < K; k++) {
                float w = 1f / (0.01f + bestD[k]);
                float[] d = EditParams.floats(all.getJSONObject(bestI[k]).optJSONArray("d"), 11);
                for (int i = 0; i < 11; i++) sum[i] += d[i] * w;
                wsum += w;
            }
            float t = 0.8f / wsum;
            p.exposure += sum[0] * t; p.contrast += sum[1] * t; p.highlights += sum[2] * t; p.shadows += sum[3] * t;
            p.whites += sum[4] * t; p.blacks += sum[5] * t; p.temp += sum[6] * t; p.tint += sum[7] * t;
            p.vibrance += sum[8] * t; p.saturation += sum[9] * t; p.clarity += sum[10] * t;
            return K;
        } catch (Exception e) {
            return 0;
        }
    }
}
