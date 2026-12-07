package com.instanttransfer.phone;

/**
 * One-tap edits from a small copy of the photo, on the phone: levels and white balance from its
 * histogram, and a level horizon from its straight edges. Every result is just slider values,
 * so it can be adjusted after.
 */
final class AutoEdit {
    private AutoEdit() {}

    /** Exposure, levels, white balance and a little colour, like the big editors' Auto. */
    static void apply(EditParams p, int[] argb) {
        apply(p, argb, false);
    }

    /**
     * Sets the light and colour sliders for this photo. Each step is measured on the photo as the
     * editor will show it with the steps before it (ToneSim), so they add up to one result instead
     * of each correcting the same problem again. Gentle on purpose: a dark scene stays a dark
     * scene, a sunset stays warm. raw: the editor shows the RAW's linear data.
     */
    static void apply(EditParams p, int[] argb, boolean raw) {
        p.exposure = p.contrast = p.highlights = p.shadows = p.whites = p.blacks = 0;
        p.temp = p.tint = p.vibrance = p.clarity = 0;
        if (argb == null || argb.length == 0) return;
        ToneSim t = new ToneSim(argb, raw);
        whiteBalance(p, t);

        // a faint black point for hazy photos
        t.render(p);
        // what the photo already clips at capture doesn't count; what the RAW's default look
        // clips does (the RAW still holds it, so Auto should bring it back)
        float base = t.pct(0.5f), blown0 = raw ? 0 : t.blownByEdit();
        float bot = t.pct(0.005f);
        if (bot > 0.08f && base > 0.3f) p.blacks = clampf(-(bot - 0.05f) / 0.12f * 0.6f, -0.3f, 0);

        // a touch of contrast for flat light, a touch of colour for dull colours
        float spread = t.pct(0.95f) - t.pct(0.05f);
        p.contrast = spread < 0.45f ? 0.12f : spread < 0.65f ? 0.06f : 0;
        float ms = t.meanSat();
        p.vibrance = ms < 0.15f ? 0.2f : ms < 0.3f ? 0.12f : 0.05f;
        p.clarity = 0.08f;

        // exposure last among the global sliders, so the others can't undo it: the median moves
        // most of the way to a mid grey; dark and bright scenes keep their mood
        float keep = base < 0.08f ? 0.15f : base < 0.15f ? 0.5f : base > 0.8f ? 0 : base > 0.62f ? 0.4f : 0.75f;
        float target = base + (0.46f - base) * keep;
        p.exposure = 0;
        if (Math.abs(target - base) > 0.03f) {
            float lo = -1.5f, hi = 2.5f;
            for (int i = 0; i < 14; i++) {
                p.exposure = (lo + hi) / 2;
                t.render(p);
                if (t.pct(0.5f) < target) lo = p.exposure; else hi = p.exposure;
            }
            p.exposure = clampf((lo + hi) / 2, -1.2f, base < 0.08f ? 1.2f : 2.2f);
        }

        // a white point for photos whose brightest parts still don't reach white
        t.render(p);
        float top = t.pct(0.995f);
        if (top < 0.9f) {
            p.whites = clampf((1 - top / 0.94f) / 0.18f, 0, 0.45f);
            for (int i = 0; i < 5 && p.whites > 0; i++) { // a white point that clips is no white point
                t.render(p);
                if (t.blownByEdit() <= blown0 + 0.001f) break;
                p.whites = Math.max(0, p.whites - 0.1f);
            }
        }

        // highlights: bring back what the edit (or the RAW's range) pushes to white; if that's not
        // enough, give back some exposure
        t.render(p);
        if (t.blownByEdit() > blown0 + 0.002f || (raw && t.blown() > 0.01f) || t.pct(0.99f) > 0.97f) {
            for (float h = -0.1f; h >= -0.7f; h -= 0.1f) {
                p.highlights = h;
                t.render(p);
                if (t.blownByEdit() <= blown0 + 0.002f && (!raw || t.blown() <= 0.008f) && t.pct(0.99f) <= 0.97f) break;
            }
            float floor = raw ? Math.min(p.exposure, 0) - 0.8f : 0;
            for (int i = 0; i < 16 && p.exposure > floor && t.blownByEdit() > blown0 + 0.004f; i++) {
                p.exposure = Math.max(floor, p.exposure - 0.1f);
                t.render(p);
            }
        }

        // shadows: open deep shadows a little, unless most of the photo is meant to be black
        t.render(p);
        int crushed = 0;
        for (int i = 0; i < t.n; i++) if (t.srcY[i] < 0.06f) crushed++;
        if (t.pct(0.1f) < 0.08f && crushed < t.n * 0.2f) {
            for (float s = 0.1f; s <= 0.5f; s += 0.1f) {
                p.shadows = s;
                t.render(p);
                if (t.pct(0.1f) >= 0.09f) break;
            }
        }
        round(p);
    }

    /**
     * White balance from the near-neutral parts of the photo (greys, whites, skin-free midtones).
     * Photos with no such parts (a sunset, a forest) are left as they are. Corrects about half:
     * a warm room stays a little warm.
     */
    private static void whiteBalance(EditParams p, ToneSim t) {
        double sr = 0, sg = 0, sb = 0, ar = 0, ag = 0, ab = 0;
        int count = 0, warmSat = 0;
        for (int i = 0; i < t.n; i++) {
            float r = t.r[i], g = t.g[i], b = t.b[i];
            float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            float ys = t.srcY[i];
            if (mx <= 0) continue;
            float xs = ToneSim.srgb(mx), ns = ToneSim.srgb(mn), s = (xs - ns) / xs; // as the eye sees it
            if (s > 0.35f && r >= g && g >= b) warmSat++;
            ar += r; ag += g; ab += b;
            if (ys < 0.12f || ys > 0.95f || s > 0.25f) continue; // near-neutral, not black, not blown
            sr += r; sg += g; sb += b; count++;
        }
        float temp, tint;
        if (count >= t.n * 0.04f && sr > 0 && sg > 0 && sb > 0) {
            double rr = sr / count, gg = sg / count, bb = sb / count;
            temp = (float) (Math.log(bb / rr) / 0.7 * 0.55);
            tint = (float) (Math.log(gg / Math.sqrt(rr * bb)) / 0.25 * 0.45);
            if (temp < 0 && warmSat > t.n * 0.2f) temp *= 0.4f; // golden light is usually the point
            // a few grey-ish pixels (a pale sky over a forest) say little about the light
            float trust = clampf((count / (float) t.n - 0.1f) / 0.3f, 0.15f, 1);
            temp *= trust; tint *= trust;
        } else if (warmSat > t.n * 0.5f && t.srcMedian() < 0.35f && ar > 0 && ab > 0) {
            // a dim room lit orange by bulbs, with nothing grey to go by: take a little of it out
            temp = (float) (Math.log(ab / ar) / 0.7 * 0.22);
            tint = 0;
        } else return;
        if (Math.abs(temp) < 0.04f) temp = 0;
        if (Math.abs(tint) < 0.04f) tint = 0;
        p.temp = clampf(temp, -0.45f, 0.45f);
        p.tint = clampf(tint, -0.3f, 0.3f);
    }

    /** Slider values the way the sliders show them (whole steps of 1 on a 100 scale). */
    private static void round(EditParams p) {
        p.exposure = Math.round(p.exposure * 20) / 20f;
        p.highlights = Math.round(p.highlights * 100) / 100f;
        p.shadows = Math.round(p.shadows * 100) / 100f;
        p.whites = Math.round(p.whites * 100) / 100f;
        p.blacks = Math.round(p.blacks * 100) / 100f;
        p.temp = Math.round(p.temp * 100) / 100f;
        p.tint = Math.round(p.tint * 100) / 100f;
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

    /** Where your changes to Auto are kept. A new name when Auto itself changes, so old lessons don't skew the new one. */
    private static final String LEARN = "learn.v2";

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

    /** True when the light and colour sliders differ between the two edits. */
    static boolean toneChanged(EditParams a, EditParams b) {
        if (a == null || b == null) return true;
        float[] x = sliders(a), y = sliders(b);
        for (int i = 0; i < x.length; i++) if (Math.abs(x[i] - y[i]) > 0.01f) return true;
        return false;
    }

    /** Remembers how you changed Auto's choice on this photo (kept on the phone, last 200 photos). */
    static void learn(Store s, int[] px, EditParams auto, EditParams mine) {
        try {
            float[] f = features(px), a = sliders(auto), m = sliders(mine);
            float moved = 0;
            for (int i = 0; i < a.length; i++) moved += Math.abs(m[i] - a[i]);
            if (moved < 0.05f) return;
            if (s.str("learn") != null) s.setStr("learn", null); // lessons for the old Auto
            org.json.JSONArray all = new org.json.JSONArray(s.str(LEARN) == null ? "[]" : s.str(LEARN));
            org.json.JSONObject o = new org.json.JSONObject();
            float[] d = new float[a.length];
            for (int i = 0; i < a.length; i++) d[i] = m[i] - a[i];
            o.put("f", EditParams.arr(f));
            o.put("d", EditParams.arr(d));
            all.put(o);
            org.json.JSONArray keep = new org.json.JSONArray();
            for (int i = Math.max(0, all.length() - 200); i < all.length(); i++) keep.put(all.get(i));
            s.setStr(LEARN, keep.toString());
        } catch (Exception ignored) {}
    }

    /**
     * Auto, then nudged the way you usually change it on photos like this one (the five most
     * similar you edited). Returns how many of your edits it drew on, 0 when there aren't enough.
     */
    static int applyLearned(Store s, EditParams p, int[] px) {
        try {
            org.json.JSONArray all = new org.json.JSONArray(s.str(LEARN) == null ? "[]" : s.str(LEARN));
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

    // ---------------------------------------------------------------- the finish you give photos

    /** Your looks, vignettes, grain, grading and colour mixes, against the photos they went on. */
    private static final String STYLE = "style.v1";

    static boolean hasFinish(EditParams p) {
        return p.look != null || p.vignette != 0 || p.grain != 0 || !EditParams.allZero(p.grade) || !EditParams.allZero(p.hsl);
    }

    /** Remembers the finish of an edit you made (last 200). */
    static void learnFinish(Store s, int[] px, EditParams mine) {
        if (!hasFinish(mine)) return;
        try {
            org.json.JSONArray all = new org.json.JSONArray(s.str(STYLE) == null ? "[]" : s.str(STYLE));
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("f", EditParams.arr(features(px)));
            if (mine.look != null) { o.put("look", mine.look); o.put("mix", mine.lookMix); }
            o.put("v", EditParams.arr(new float[] { mine.vignette, mine.grain, mine.balance }));
            o.put("grade", EditParams.arr(mine.grade));
            o.put("hsl", EditParams.arr(mine.hsl));
            all.put(o);
            org.json.JSONArray keep = new org.json.JSONArray();
            for (int i = Math.max(0, all.length() - 200); i < all.length(); i++) keep.put(all.get(i));
            s.setStr(STYLE, keep.toString());
        } catch (Exception ignored) {}
    }

    /** How many of your edits Match my style can draw on. */
    static int learned(Store s) {
        try {
            return new org.json.JSONArray(s.str(LEARN) == null ? "[]" : s.str(LEARN)).length()
                    + new org.json.JSONArray(s.str(STYLE) == null ? "[]" : s.str(STYLE)).length();
        } catch (Exception e) {
            return 0;
        }
    }

    /** Forgets everything learned from your edits. */
    static void forget(Store s) {
        s.setStr(LEARN, null);
        s.setStr(STYLE, null);
    }

    /**
     * Match my style: Auto, your usual changes to it on photos like this, and the finish you give
     * them: the look most of the most similar ones got (when most agree), and their vignette,
     * grain, grading and colour mix, averaged. Returns how many edits it drew on.
     */
    static int applyStyle(Store s, EditParams p, int[] px, boolean linear) {
        apply(p, px, linear);
        int n = applyLearned(s, p, px);
        try {
            org.json.JSONArray all = new org.json.JSONArray(s.str(STYLE) == null ? "[]" : s.str(STYLE));
            if (all.length() < 2) return n;
            float[] f = features(px);
            final int K = Math.min(5, all.length());
            Integer[] idx = new Integer[all.length()];
            final float[] dist = new float[all.length()];
            for (int i = 0; i < all.length(); i++) {
                idx[i] = i;
                float[] g = EditParams.floats(all.getJSONObject(i).optJSONArray("f"), 6);
                for (int k = 0; k < 6; k++) dist[i] += (f[k] - g[k]) * (f[k] - g[k]);
            }
            java.util.Arrays.sort(idx, new java.util.Comparator<Integer>() { public int compare(Integer x, Integer y) { return Float.compare(dist[x], dist[y]); } });
            java.util.Map<String, Integer> looks = new java.util.HashMap<String, Integer>();
            java.util.Map<String, Float> mixes = new java.util.HashMap<String, Float>();
            float[] v = new float[3], grade = new float[6], hsl = new float[24], strongest = new float[3];
            float ws = 0;
            for (int k = 0; k < K; k++) {
                org.json.JSONObject o = all.getJSONObject(idx[k]);
                float w = 1f / (0.01f + dist[idx[k]]);
                ws += w;
                String l = o.optString("look", null);
                if (l != null && o.has("look")) {
                    looks.put(l, (looks.containsKey(l) ? looks.get(l) : 0) + 1);
                    mixes.put(l, (mixes.containsKey(l) ? mixes.get(l) : 0) + (float) o.optDouble("mix", 1));
                }
                float[] a = EditParams.floats(o.optJSONArray("v"), 3), gr = EditParams.floats(o.optJSONArray("grade"), 6), h = EditParams.floats(o.optJSONArray("hsl"), 24);
                for (int i = 0; i < 3; i++) v[i] += a[i] * w;
                for (int i = 0; i < 24; i++) hsl[i] += h[i] * w;
                // grading hues don't average like numbers: the strongest one's hue, the mean amount
                for (int z = 0; z < 3; z++) {
                    grade[z * 2 + 1] += gr[z * 2 + 1] * w;
                    if (gr[z * 2 + 1] > 0 && gr[z * 2 + 1] * w > strongest[z]) { strongest[z] = gr[z * 2 + 1] * w; grade[z * 2] = gr[z * 2]; }
                }
            }
            String best = null;
            int bestN = 0;
            for (java.util.Map.Entry<String, Integer> e : looks.entrySet()) if (e.getValue() > bestN) { bestN = e.getValue(); best = e.getKey(); }
            if (best != null && bestN * 2 > K) { p.look = best; p.lookMix = mixes.get(best) / bestN; }
            float t = 0.8f / ws;
            p.vignette = v[0] * t; p.grain = v[1] * t; p.balance = v[2] * t;
            for (int i = 0; i < 24; i++) p.hsl[i] = hsl[i] * t;
            for (int z = 0; z < 3; z++) { p.grade[z * 2] = grade[z * 2]; p.grade[z * 2 + 1] = grade[z * 2 + 1] * t; }
            return n + K;
        } catch (Exception e) {
            return n;
        }
    }
}
