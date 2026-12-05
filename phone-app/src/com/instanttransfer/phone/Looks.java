package com.instanttransfer.phone;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Looks: colour grades as 3D lookup tables. AlphaLink's own looks are computed here from a few
 * numbers each (so they carry no one else's licence); more can be imported as .cube or HaldCLUT
 * files. Every look gets a plain description measured from what it does to colours.
 */
final class Looks {
    static final int N = 33; // grid points per axis

    static final String[] CATEGORIES = { "Film", "Black and white", "Cinematic", "Warm", "Cool", "Vintage",
            "Moody", "Bright and airy", "Nature", "Portrait", "Food", "Creative", "Imported" };

    static final class Look {
        String name, category, description;
        String[] goodFor = new String[0];
        List<String> tags = new ArrayList<String>();
        boolean imported;
        String pack; // downloaded pack it came from, or null
        byte[] rgba; // N*N*N*4, red fastest
        int size = N;
    }

    /** The numbers behind one of AlphaLink's own looks. */
    private static final class Recipe {
        float contrast, fade, sat, warm, tint, roll;   // roll: highlight softening 0..1
        float[] shadow = { 0, 0, 0 }, high = { 0, 0, 0 }; // split toning, added colour
        boolean mono;
        float[] mix = { 0.30f, 0.59f, 0.11f };          // black-and-white channel mix
        float[] monoTint = { 0, 0, 0 };
        float greens = 1, blues = 1, reds = 1, skin = 1; // hue-band saturation
        float greenShift;                                // move greens toward yellow (+) or cyan (-)
        float crush;                                     // deeper blacks
    }

    private static final Map<String, Recipe> RECIPES = new LinkedHashMap<String, Recipe>();
    private static final Map<String, String> CAT = new LinkedHashMap<String, String>();
    private static final Map<String, String[]> GOOD = new LinkedHashMap<String, String[]>();

    private static Recipe r(String name, String cat, String[] good) {
        Recipe x = new Recipe();
        RECIPES.put(name, x);
        CAT.put(name, cat);
        GOOD.put(name, good);
        return x;
    }

    private static final String[] PEOPLE = { "portraits", "people" }, LAND = { "landscapes", "travel" },
            CITY = { "city", "street" }, NIGHT = { "night", "city" }, SUN = { "sunsets", "beach" }, ANY = { "most shots" };

    static {
        Recipe x;
        x = r("Soft Film", "Film", new String[] { "portraits", "travel" }); x.contrast = 0.1f; x.fade = 0.05f; x.sat = -0.1f; x.warm = 0.04f; x.roll = 0.4f; x.high = new float[] { 0.02f, 0.015f, 0 };
        x = r("Warm Film 400", "Film", PEOPLE); x.contrast = 0.15f; x.fade = 0.04f; x.warm = 0.08f; x.roll = 0.3f; x.shadow = new float[] { -0.01f, 0.01f, 0.0f }; x.greenShift = 0.04f;
        x = r("Cool Film", "Film", CITY); x.contrast = 0.12f; x.fade = 0.04f; x.sat = -0.15f; x.warm = -0.06f; x.shadow = new float[] { -0.01f, 0.0f, 0.02f };
        x = r("Vivid Slide", "Film", LAND); x.contrast = 0.35f; x.sat = 0.3f; x.blues = 1.15f; x.crush = 0.03f;
        x = r("Chrome", "Film", CITY); x.contrast = 0.28f; x.sat = -0.12f; x.crush = 0.03f; x.reds = 1.12f; x.high = new float[] { 0.01f, 0.01f, 0 };
        x = r("Expired", "Vintage", new String[] { "everyday", "film feel" }); x.contrast = 0.05f; x.fade = 0.09f; x.sat = -0.1f; x.shadow = new float[] { -0.02f, 0.01f, 0.03f }; x.high = new float[] { 0.03f, 0.0f, 0.02f };
        x = r("Faded Print", "Vintage", ANY); x.contrast = -0.15f; x.fade = 0.12f; x.sat = -0.25f; x.warm = 0.03f;
        x = r("Seventies", "Vintage", SUN); x.contrast = 0.05f; x.fade = 0.08f; x.warm = 0.1f; x.high = new float[] { 0.04f, 0.03f, -0.02f }; x.greenShift = 0.08f; x.sat = -0.05f;
        x = r("Instant", "Vintage", PEOPLE); x.contrast = -0.1f; x.fade = 0.07f; x.shadow = new float[] { -0.02f, 0.01f, 0.03f }; x.high = new float[] { 0.04f, 0.025f, 0 }; x.roll = 0.6f;
        x = r("Cross Process", "Creative", new String[] { "street", "bold colour" }); x.contrast = 0.25f; x.sat = 0.2f; x.shadow = new float[] { 0, 0, 0.06f }; x.high = new float[] { 0.02f, 0.05f, -0.06f };
        x = r("Mono", "Black and white", ANY); x.mono = true; x.contrast = 0.1f;
        x = r("Mono Contrast", "Black and white", CITY); x.mono = true; x.contrast = 0.4f; x.crush = 0.04f;
        x = r("Mono Soft", "Black and white", PEOPLE); x.mono = true; x.contrast = -0.05f; x.fade = 0.08f; x.roll = 0.5f;
        x = r("Mono Red Filter", "Black and white", new String[] { "skies", "landscapes" }); x.mono = true; x.mix = new float[] { 0.75f, 0.25f, 0.0f }; x.contrast = 0.2f;
        x = r("Sepia", "Black and white", new String[] { "old-time feel", "portraits" }); x.mono = true; x.monoTint = new float[] { 0.08f, 0.03f, -0.06f }; x.fade = 0.04f;
        x = r("Cyanotype", "Black and white", new String[] { "architecture", "graphic shots" }); x.mono = true; x.monoTint = new float[] { -0.07f, 0.0f, 0.09f }; x.contrast = 0.15f;
        x = r("Noir", "Moody", NIGHT); x.mono = true; x.contrast = 0.55f; x.crush = 0.08f;
        x = r("Teal and Orange", "Cinematic", new String[] { "travel", "people outdoors" }); x.contrast = 0.2f; x.shadow = new float[] { -0.04f, 0.01f, 0.05f }; x.high = new float[] { 0.05f, 0.02f, -0.04f }; x.skin = 1.1f;
        x = r("Night Blue", "Cinematic", NIGHT); x.contrast = 0.2f; x.warm = -0.08f; x.shadow = new float[] { -0.02f, 0.0f, 0.05f }; x.crush = 0.03f; x.sat = -0.1f;
        x = r("Bleach Bypass", "Cinematic", CITY); x.contrast = 0.45f; x.sat = -0.45f; x.crush = 0.03f;
        x = r("Muted Green", "Cinematic", LAND); x.contrast = 0.12f; x.fade = 0.03f; x.greens = 0.7f; x.greenShift = -0.06f; x.sat = -0.08f;
        x = r("Golden Hour", "Warm", SUN); x.contrast = 0.12f; x.warm = 0.14f; x.high = new float[] { 0.04f, 0.02f, -0.03f }; x.sat = 0.08f;
        x = r("Sunset Warm", "Warm", SUN); x.contrast = 0.18f; x.warm = 0.18f; x.reds = 1.15f; x.sat = 0.12f;
        x = r("Nordic", "Cool", new String[] { "snow", "sea", "minimal" }); x.contrast = 0.05f; x.fade = 0.05f; x.warm = -0.07f; x.sat = -0.3f; x.roll = 0.3f;
        x = r("Arctic", "Cool", new String[] { "snow", "winter" }); x.contrast = 0.15f; x.warm = -0.14f; x.high = new float[] { -0.02f, 0.0f, 0.03f }; x.sat = -0.1f;
        x = r("Moody", "Moody", new String[] { "overcast days", "city" }); x.contrast = 0.25f; x.sat = -0.25f; x.crush = 0.04f; x.shadow = new float[] { -0.02f, 0.0f, 0.03f }; x.roll = 0.3f;
        x = r("Airy", "Bright and airy", new String[] { "interiors", "daylight portraits" }); x.contrast = -0.15f; x.fade = 0.06f; x.sat = -0.1f; x.warm = 0.02f; x.roll = 0.5f;
        x = r("Pastel", "Bright and airy", new String[] { "flowers", "spring" }); x.contrast = -0.2f; x.fade = 0.1f; x.sat = -0.2f; x.high = new float[] { 0.03f, 0.0f, 0.02f };
        x = r("Punch", "Creative", ANY); x.contrast = 0.35f; x.sat = 0.25f; x.crush = 0.02f;
        x = r("Forest", "Nature", new String[] { "forests", "parks" }); x.contrast = 0.15f; x.greens = 1.2f; x.greenShift = 0.05f; x.warm = 0.04f;
        x = r("Ocean", "Nature", new String[] { "sea", "sky" }); x.contrast = 0.15f; x.blues = 1.25f; x.sat = 0.05f; x.warm = -0.03f;
        x = r("Skin Soft", "Portrait", PEOPLE); x.contrast = -0.05f; x.fade = 0.03f; x.warm = 0.04f; x.skin = 0.9f; x.roll = 0.5f;
        x = r("Portrait Warm", "Portrait", PEOPLE); x.contrast = 0.1f; x.warm = 0.07f; x.skin = 1.05f; x.sat = -0.05f;
        x = r("Food", "Food", new String[] { "food", "markets" }); x.contrast = 0.2f; x.warm = 0.06f; x.sat = 0.2f; x.reds = 1.15f;
        x = r("Duotone Dusk", "Creative", new String[] { "graphic shots", "posters" }); x.mono = true; x.contrast = 0.2f; x.shadow = new float[] { 0.02f, -0.04f, 0.10f }; x.high = new float[] { 0.10f, 0.04f, -0.04f };
    }

    // ---------------------------------------------------------------- computing a look

    private static float clamp(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }

    private static float[] apply(Recipe x, float r, float g, float b) {
        float l = 0.2126f * r + 0.7152f * g + 0.0722f * b;
        if (x.mono) {
            float m = x.mix[0] * r + x.mix[1] * g + x.mix[2] * b;
            r = g = b = m;
            l = m;
        } else {
            // hue bands: greens, blues, reds/skin
            float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b)), d = mx - mn;
            float hue = 0;
            if (d > 1e-4f) {
                if (mx == r) hue = ((g - b) / d) % 6f;
                else if (mx == g) hue = (b - r) / d + 2f;
                else hue = (r - g) / d + 4f;
                hue *= 60f;
                if (hue < 0) hue += 360;
            }
            float band = 1;
            band *= mixBand(hue, 115, 50, x.greens);
            band *= mixBand(hue, 215, 45, x.blues);
            band *= mixBand(hue, 355, 25, x.reds) * mixBand(hue, 5, 20, x.reds);
            band *= mixBand(hue, 28, 18, x.skin);
            float s = (1 + x.sat) * band;
            r = l + (r - l) * s; g = l + (g - l) * s; b = l + (b - l) * s;
            if (x.greenShift != 0) { // greens toward yellow or cyan
                float w = (float) Math.exp(-Math.pow((hue - 115) / 45f, 2)) * d;
                r += x.greenShift * w * 0.6f;
                b -= x.greenShift * w * 0.6f;
            }
        }
        // warmth and tint
        r += x.warm * 0.5f; b -= x.warm * 0.5f; g += x.tint * 0.3f;
        // tone: contrast around the middle, highlight roll-off, crushed or faded blacks
        float[] c = { r, g, b };
        for (int i = 0; i < 3; i++) {
            float v = clamp(c[i]);
            if (x.contrast > 0) v = v + (v * v * (3 - 2 * v) - v) * x.contrast * 1.6f;
            else v = 0.5f + (v - 0.5f) * (1 + x.contrast);
            if (x.roll > 0 && v > 0.7f) { float t = (v - 0.7f) / 0.3f; v = 0.7f + 0.3f * (t - x.roll * 0.35f * t * t); }
            if (x.crush > 0) v = clamp((v - x.crush) / (1 - x.crush));
            v = x.fade + v * (1 - x.fade);
            c[i] = v;
        }
        // split toning: colour in the shadows and highlights
        float lum = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2];
        float ws = (1 - lum) * (1 - lum), wh = lum * lum;
        for (int i = 0; i < 3; i++) {
            c[i] += x.shadow[i] * ws * 2f + x.high[i] * wh * 2f;
            if (x.mono) c[i] += x.monoTint[i] * (float) Math.sin(Math.PI * lum) * 1.2f;
            c[i] = clamp(c[i]);
        }
        return c;
    }

    /** Saturation multiplier near a hue (degrees), fading out over width. */
    private static float mixBand(float hue, float center, float width, float amount) {
        if (amount == 1) return 1;
        float dh = Math.abs(hue - center);
        if (dh > 180) dh = 360 - dh;
        float w = (float) Math.exp(-(dh * dh) / (2 * width * width));
        return 1 + (amount - 1) * w;
    }

    private static byte[] table(Recipe x) {
        byte[] t = new byte[N * N * N * 4];
        int i = 0;
        for (int bz = 0; bz < N; bz++)
            for (int gy = 0; gy < N; gy++)
                for (int rx = 0; rx < N; rx++) {
                    float[] c = apply(x, rx / (N - 1f), gy / (N - 1f), bz / (N - 1f));
                    t[i++] = (byte) Math.round(c[0] * 255);
                    t[i++] = (byte) Math.round(c[1] * 255);
                    t[i++] = (byte) Math.round(c[2] * 255);
                    t[i++] = (byte) 255;
                }
        return t;
    }

    // ---------------------------------------------------------------- the library

    private static final Map<String, Look> cache = new LinkedHashMap<String, Look>();

    /** All looks: AlphaLink's own first, then imported ones. */
    static synchronized List<Look> all(Context c) {
        if (cache.isEmpty()) {
            for (Map.Entry<String, Recipe> e : RECIPES.entrySet()) {
                Look l = new Look();
                l.name = e.getKey();
                l.category = CAT.get(e.getKey());
                l.goodFor = GOOD.get(e.getKey());
                cache.put(l.name, l);
            }
            loadImported(c);
        }
        return new ArrayList<Look>(cache.values());
    }

    static synchronized Look get(Context c, String name) {
        if (name == null) return null;
        all(c);
        Look l = cache.get(name);
        if (l != null) ensure(c, l);
        return l;
    }

    /** Builds the table (and description) the first time a look is used. */
    static synchronized void ensure(Context c, Look l) {
        if (l.rgba == null) {
            if (l.imported) {
                try {
                    File z = new File(dir(c), safe(l.name) + ".lutz");
                    l.rgba = z.exists() ? gunzip(read(z)) : read(new File(dir(c), safe(l.name) + ".lut"));
                } catch (Exception e) { l.rgba = identity(); }
            } else {
                l.rgba = table(RECIPES.get(l.name));
            }
        }
        if (l.description == null) describe(l);
    }

    static byte[] identity() {
        Recipe x = new Recipe();
        return table(x);
    }

    // ---------------------------------------------------------------- describing a look

    /** Looks up a colour in a table (trilinear), 0..1 in and out. */
    static float[] sample(byte[] t, int n, float r, float g, float b) {
        float fr = clamp(r) * (n - 1), fg = clamp(g) * (n - 1), fb = clamp(b) * (n - 1);
        int r0 = Math.min(n - 2, (int) fr), g0 = Math.min(n - 2, (int) fg), b0 = Math.min(n - 2, (int) fb);
        float dr = fr - r0, dg = fg - g0, db = fb - b0;
        float[] out = new float[3];
        for (int k = 0; k < 3; k++) {
            float c000 = v(t, n, r0, g0, b0, k), c100 = v(t, n, r0 + 1, g0, b0, k), c010 = v(t, n, r0, g0 + 1, b0, k), c110 = v(t, n, r0 + 1, g0 + 1, b0, k);
            float c001 = v(t, n, r0, g0, b0 + 1, k), c101 = v(t, n, r0 + 1, g0, b0 + 1, k), c011 = v(t, n, r0, g0 + 1, b0 + 1, k), c111 = v(t, n, r0 + 1, g0 + 1, b0 + 1, k);
            float c00 = c000 + (c100 - c000) * dr, c10 = c010 + (c110 - c010) * dr, c01 = c001 + (c101 - c001) * dr, c11 = c011 + (c111 - c011) * dr;
            float c0 = c00 + (c10 - c00) * dg, c1 = c01 + (c11 - c01) * dg;
            out[k] = c0 + (c1 - c0) * db;
        }
        return out;
    }

    private static float v(byte[] t, int n, int r, int g, int b, int k) {
        return (t[((b * n + g) * n + r) * 4 + k] & 0xFF) / 255f;
    }

    private static String tone(float[] c) {
        float r = c[0], g = c[1], b = c[2];
        float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        if (mx - mn < 0.035f) return null;
        if (b > r + 0.02f && b >= g - 0.01f) return g > r + 0.01f ? "teal" : "blue";
        if (r > b + 0.02f && g > b + 0.02f && Math.abs(r - g) < 0.03f) return "yellow";
        if (r > b + 0.02f) return r > g + 0.03f ? (b > g ? "magenta" : "warm") : "golden";
        if (g > r && g > b) return "green";
        return null;
    }

    /** Measures what a look does to greys and colours and says it in plain words. */
    static void describe(Look l) {
        int n = l.size;
        float[] black = sample(l.rgba, n, 0, 0, 0), white = sample(l.rgba, n, 1, 1, 1);
        float[] lo = sample(l.rgba, n, 0.4f, 0.4f, 0.4f), hi = sample(l.rgba, n, 0.6f, 0.6f, 0.6f);
        float[] sh = sample(l.rgba, n, 0.18f, 0.18f, 0.18f), hl = sample(l.rgba, n, 0.82f, 0.82f, 0.82f), mid = sample(l.rgba, n, 0.5f, 0.5f, 0.5f);
        float contrast = (lum(hi) - lum(lo)) / 0.2f;
        float fade = lum(black);
        float softTop = 1 - lum(white);
        float warmth = (mid[0] - mid[2]);
        // saturation: how much colour a set of colourful patches keeps
        float[][] patches = { { 0.8f, 0.2f, 0.2f }, { 0.2f, 0.7f, 0.25f }, { 0.2f, 0.35f, 0.8f }, { 0.85f, 0.6f, 0.4f }, { 0.8f, 0.75f, 0.2f } };
        float in = 0, out = 0;
        for (float[] p : patches) {
            float[] o = sample(l.rgba, n, p[0], p[1], p[2]);
            in += chroma(p);
            out += chroma(o);
        }
        float sat = out / in;
        // black and white (toned or not): colours of equal brightness come out the same
        float spread = 0;
        for (float[] p : patches) {
            float y = lum(p);
            float[] o = sample(l.rgba, n, p[0], p[1], p[2]), gr = sample(l.rgba, n, y, y, y);
            spread += Math.abs(o[0] - gr[0]) + Math.abs(o[1] - gr[1]) + Math.abs(o[2] - gr[2]);
        }
        List<String> t = new ArrayList<String>();
        StringBuilder d = new StringBuilder();
        float outChroma = 0;
        for (float[] p : patches) outChroma += chroma(sample(l.rgba, n, p[0], p[1], p[2]));
        boolean mono = spread / patches.length < 0.12f || outChroma / patches.length < 0.04f;
        if (mono) {
            String tint = tone(mid);
            d.append(tint == null ? "Black and white" : tint.equals("warm") || tint.equals("golden") || tint.equals("yellow") ? "Warm-toned black and white" : tint.equals("blue") || tint.equals("teal") ? "Cool-toned black and white" : "Toned black and white");
            t.add("black and white");
        } else {
            String w = warmth > 0.03f ? "Warm" : warmth < -0.03f ? "Cool" : "Neutral";
            d.append(w);
            t.add(w.toLowerCase(Locale.ROOT));
        }
        if (fade > 0.06f) { d.append(", faded"); t.add("faded"); t.add("matte"); }
        if (contrast > 1.25f) { d.append(", punchy contrast"); t.add("punchy"); }
        else if (contrast < 0.9f) { d.append(", soft contrast"); t.add("soft"); }
        if (!mono) {
            if (sat > 1.15f) { d.append(", rich colour"); t.add("vivid"); }
            else if (sat < 0.8f) { d.append(", muted colour"); t.add("muted"); }
        }
        d.append(".");
        // shadow and highlight colour, apart from the overall warmth
        float[] cast = { mid[0] - lum(mid), mid[1] - lum(mid), mid[2] - lum(mid) };
        String st = tone(new float[] { sh[0] - lum(sh) - cast[0] + 0.5f, sh[1] - lum(sh) - cast[1] + 0.5f, sh[2] - lum(sh) - cast[2] + 0.5f });
        String ht = tone(new float[] { hl[0] - lum(hl) - cast[0] + 0.5f, hl[1] - lum(hl) - cast[1] + 0.5f, hl[2] - lum(hl) - cast[2] + 0.5f });
        if (Math.abs(warmth) > 0.05f) st = ht = null; // a strong overall cast: its own words say enough
        if (!mono && st != null && ht != null && !st.equals(ht)) { d.append(" ").append(cap(st)).append(" shadows, ").append(ht).append(" highlights."); t.add(st + "-" + ht); }
        else if (!mono && st != null) { d.append(" ").append(cap(st)).append(" shadows."); t.add(st + " shadows"); }
        else if (!mono && ht != null) { d.append(" ").append(cap(ht)).append(" highlights."); }
        if (softTop > 0.06f) { d.append(" Gentle highlights."); t.add("gentle highlights"); }
        if (l.goodFor != null && l.goodFor.length > 0) d.append(" Good for ").append(join(l.goodFor)).append(".");
        l.description = d.toString();
        l.tags = t;
        if (l.category == null || l.category.equals("Imported")) l.category = mono ? "Black and white" : fade > 0.08f ? "Vintage" : warmth > 0.05f ? "Warm" : warmth < -0.05f ? "Cool" : "Imported";
    }

    private static float[] minus(float[] c, float g) { return new float[] { c[0] - g + 0.5f, c[1] - g + 0.5f, c[2] - g + 0.5f }; }
    private static float lum(float[] c) { return 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]; }
    private static float chroma(float[] c) { return Math.max(c[0], Math.max(c[1], c[2])) - Math.min(c[0], Math.min(c[1], c[2])); }
    private static String cap(String s) { return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1); }

    private static String join(String[] a) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length; i++) b.append(i == 0 ? "" : i == a.length - 1 ? " and " : ", ").append(a[i]);
        return b.toString();
    }

    // ---------------------------------------------------------------- suggestions

    /**
     * Ranks looks for a photo from simple measures of a small copy: brightness, colourfulness,
     * and how much sky, greenery, skin and warm light it has. On the phone, no network.
     */
    static List<Look> suggest(Context c, int[] argb, int w, int h, int count) {
        float lumSum = 0, satSum = 0;
        int sky = 0, green = 0, skin = 0, warm = 0, n = 0;
        for (int i = 0; i < argb.length; i += 3) {
            int p = argb[i];
            float r = (p >> 16 & 0xFF) / 255f, g = (p >> 8 & 0xFF) / 255f, b = (p & 0xFF) / 255f;
            float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            lumSum += 0.2126f * r + 0.7152f * g + 0.0722f * b;
            satSum += mx > 0 ? (mx - mn) / mx : 0;
            if (b > r + 0.08f && b > g && mx > 0.35f) sky++;
            if (g > r + 0.04f && g > b + 0.04f) green++;
            if (r > g && g > b && r - b > 0.1f && r - b < 0.45f && mx > 0.35f && (mx - mn) / mx < 0.6f) skin++;
            if (r > b + 0.15f) warm++;
            n++;
        }
        final float L = lumSum / n, S = satSum / n, fSky = sky / (float) n, fGreen = green / (float) n, fSkin = skin / (float) n, fWarm = warm / (float) n;
        List<Look> all = all(c);
        final Map<String, Float> score = new LinkedHashMap<String, Float>();
        for (Look l : all) {
            String good = l.goodFor == null ? "" : join(l.goodFor);
            float s = 0;
            if (L < 0.25f && (good.contains("night") || l.category.equals("Moody"))) s += 2;
            if (fSky > 0.15f && (good.contains("sky") || good.contains("sea") || good.contains("landscape"))) s += 1.5f + fSky * 3;
            if (fGreen > 0.15f && (good.contains("forest") || good.contains("park") || good.contains("landscape"))) s += 1.5f + fGreen * 3;
            if (fSkin > 0.06f && (good.contains("portrait") || good.contains("people"))) s += 2 + fSkin * 6;
            if (fWarm > 0.35f && (good.contains("sunset") || good.contains("beach") || good.contains("food"))) s += 1 + fWarm;
            if (S < 0.15f && l.category.equals("Black and white")) s += 1.2f;
            if (L > 0.6f && l.category.equals("Bright and airy")) s += 1.2f;
            if (l.category.equals("Film")) s += 0.6f; // a safe choice for most shots
            score.put(l.name, s);
        }
        List<Look> sorted = new ArrayList<Look>(all);
        java.util.Collections.sort(sorted, new java.util.Comparator<Look>() {
            public int compare(Look a, Look b) { return Float.compare(score.get(b.name), score.get(a.name)); }
        });
        return sorted.subList(0, Math.min(count, sorted.size()));
    }

    // ---------------------------------------------------------------- importing

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "looks");
        d.mkdirs();
        return d;
    }

    private static String safe(String n) { return n.replaceAll("[^A-Za-z0-9 _.-]", "_"); }

    private static void loadImported(Context c) {
        try {
            File idx = new File(dir(c), "index.json");
            if (!idx.exists()) return;
            JSONArray a = new JSONArray(new String(read(idx), "UTF-8"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Look l = new Look();
                l.name = o.getString("name");
                l.category = o.optString("category", "Imported");
                l.imported = true;
                l.pack = o.has("pack") ? o.optString("pack") : null;
                if (o.has("description")) {
                    l.description = o.optString("description");
                    org.json.JSONArray tg = o.optJSONArray("tags");
                    if (tg != null) for (int k = 0; k < tg.length(); k++) l.tags.add(tg.optString(k));
                }
                cache.put(l.name, l);
            }
        } catch (Exception ignored) {}
    }

    private static void saveIndex(Context c) throws Exception {
        JSONArray a = new JSONArray();
        for (Look l : cache.values()) {
            if (!l.imported) continue;
            JSONObject o = new JSONObject();
            o.put("name", l.name);
            o.put("category", l.category);
            if (l.pack != null) o.put("pack", l.pack);
            if (l.description != null) {
                o.put("description", l.description);
                org.json.JSONArray tg = new org.json.JSONArray();
                for (String t : l.tags) tg.put(t);
                o.put("tags", tg);
            }
            a.put(o);
        }
        FileOutputStream f = new FileOutputStream(new File(dir(c), "index.json"));
        try { f.write(a.toString().getBytes("UTF-8")); } finally { f.close(); }
    }

    /**
     * Imports a .cube file or a HaldCLUT image. The look is resampled to AlphaLink's grid and kept
     * on the phone. Returns the new look, or throws with a reason to show.
     */
    static synchronized Look importFile(Context c, InputStream in, String fileName) throws Exception {
        String base = fileName == null ? "Imported look" : fileName.replaceAll("\\.[A-Za-z]+$", "").replace('_', ' ').trim();
        byte[] t;
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".tif")) t = fromHald(in);
        else t = fromCube(in);
        Look l = new Look();
        all(c);
        String name = base.length() == 0 ? "Imported look" : base;
        for (int k = 2; cache.containsKey(name); k++) name = base + " " + k;
        l.name = name;
        l.imported = true;
        l.category = "Imported";
        l.rgba = t;
        describe(l);
        FileOutputStream f = new FileOutputStream(new File(dir(c), safe(name) + ".lut"));
        try { f.write(t); } finally { f.close(); }
        cache.put(name, l);
        saveIndex(c);
        return l;
    }

    static synchronized void remove(Context c, String name) {
        Look l = cache.get(name);
        if (l == null || !l.imported) return;
        cache.remove(name);
        new File(dir(c), safe(name) + ".lut").delete();
        new File(dir(c), safe(name) + ".lutz").delete();
        try { saveIndex(c); } catch (Exception ignored) {}
    }

    /** Adds a look from a downloaded pack: compressed on disk, described once, then offline. */
    static synchronized Look addFromPack(Context c, String name, byte[] table, String category, String pack, boolean save) throws Exception {
        all(c);
        if (cache.containsKey(name)) name = name + " (" + pack + ")";
        Look l = new Look();
        l.name = name;
        l.imported = true;
        l.pack = pack;
        l.category = category;
        l.rgba = table;
        describe(l);
        if (category != null) l.category = category;
        FileOutputStream f = new FileOutputStream(new File(dir(c), safe(name) + ".lutz"));
        try {
            java.util.zip.GZIPOutputStream z = new java.util.zip.GZIPOutputStream(f);
            z.write(table);
            z.finish();
        } finally { f.close(); }
        l.rgba = null; // read again when used
        cache.put(name, l);
        if (save) saveIndex(c);
        return l;
    }

    static synchronized void saveIndexNow(Context c) {
        try { saveIndex(c); } catch (Exception ignored) {}
    }

    /** Removes every look of a pack. */
    static synchronized int removePack(Context c, String pack) {
        all(c);
        java.util.List<String> names = new ArrayList<String>();
        for (Look l : cache.values()) if (pack.equals(l.pack)) names.add(l.name);
        for (String n : names) {
            cache.remove(n);
            new File(dir(c), safe(n) + ".lutz").delete();
        }
        try { saveIndex(c); } catch (Exception ignored) {}
        return names.size();
    }

    static synchronized int countPack(Context c, String pack) {
        int n = 0;
        for (Look l : all(c)) if (pack.equals(l.pack)) n++;
        return n;
    }

    private static byte[] gunzip(byte[] b) throws Exception {
        java.util.zip.GZIPInputStream z = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(b));
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(N * N * N * 4);
        byte[] buf = new byte[65536];
        int n;
        while ((n = z.read(buf)) > 0) o.write(buf, 0, n);
        return o.toByteArray();
    }

    /** .cube: LUT_3D_SIZE n, then n³ lines of r g b with red changing fastest. */
    static byte[] fromCube(InputStream in) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        int n = 0;
        float[] data = null;
        float[] dmin = { 0, 0, 0 }, dmax = { 1, 1, 1 };
        int k = 0;
        String line;
        while ((line = r.readLine()) != null) {
            line = line.trim();
            if (line.length() == 0 || line.startsWith("#")) continue;
            String up = line.toUpperCase(Locale.ROOT);
            if (up.startsWith("LUT_3D_SIZE")) { n = Integer.parseInt(line.split("\\s+")[1]); data = new float[n * n * n * 3]; continue; }
            if (up.startsWith("LUT_1D_SIZE")) throw new Exception("1D tables aren't looks. Choose a 3D .cube file");
            if (up.startsWith("DOMAIN_MIN")) { String[] p = line.split("\\s+"); for (int i = 0; i < 3; i++) dmin[i] = Float.parseFloat(p[i + 1]); continue; }
            if (up.startsWith("DOMAIN_MAX")) { String[] p = line.split("\\s+"); for (int i = 0; i < 3; i++) dmax[i] = Float.parseFloat(p[i + 1]); continue; }
            if (Character.isLetter(line.charAt(0))) continue; // TITLE and other keywords
            if (data == null) throw new Exception("Not a 3D .cube file");
            String[] p = line.split("\\s+");
            if (p.length < 3 || k >= data.length) continue;
            for (int i = 0; i < 3; i++) data[k++] = (Float.parseFloat(p[i]) - dmin[i]) / (dmax[i] - dmin[i]);
        }
        if (data == null || k < data.length) throw new Exception("The .cube file is incomplete");
        return resample(data, n);
    }

    /** HaldCLUT: an image of level L holds an (L²)³ table, red fastest, row by row. */
    static byte[] fromHald(InputStream in) throws Exception {
        android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeStream(in);
        if (b == null) throw new Exception("Couldn't read the image");
        int w = b.getWidth();
        int level = (int) Math.round(Math.cbrt(w));
        if (level * level * level != w || b.getHeight() != w) throw new Exception("Not a HaldCLUT image (it should be square, with a side of L³)");
        int n = level * level;
        int[] px = new int[w * w];
        b.getPixels(px, 0, w, 0, 0, w, w);
        float[] data = new float[n * n * n * 3];
        for (int i = 0; i < n * n * n; i++) {
            int p = px[i];
            data[i * 3] = (p >> 16 & 0xFF) / 255f;
            data[i * 3 + 1] = (p >> 8 & 0xFF) / 255f;
            data[i * 3 + 2] = (p & 0xFF) / 255f;
        }
        return resample(data, n);
    }

    private static byte[] resample(float[] d, int n) {
        byte[] src = new byte[n * n * n * 4];
        for (int i = 0; i < n * n * n; i++) {
            src[i * 4] = (byte) Math.round(clamp(d[i * 3]) * 255);
            src[i * 4 + 1] = (byte) Math.round(clamp(d[i * 3 + 1]) * 255);
            src[i * 4 + 2] = (byte) Math.round(clamp(d[i * 3 + 2]) * 255);
            src[i * 4 + 3] = (byte) 255;
        }
        if (n == N) return src;
        byte[] t = new byte[N * N * N * 4];
        int i = 0;
        for (int bz = 0; bz < N; bz++)
            for (int gy = 0; gy < N; gy++)
                for (int rx = 0; rx < N; rx++) {
                    float[] c = sample(src, n, rx / (N - 1f), gy / (N - 1f), bz / (N - 1f));
                    t[i++] = (byte) Math.round(c[0] * 255);
                    t[i++] = (byte) Math.round(c[1] * 255);
                    t[i++] = (byte) Math.round(c[2] * 255);
                    t[i++] = (byte) 255;
                }
        return t;
    }

    private static byte[] read(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[(int) f.length()];
            int off = 0, k;
            while (off < b.length && (k = in.read(b, off, b.length - off)) > 0) off += k;
            return b;
        } finally {
            in.close();
        }
    }

    // ---------------------------------------------------------------- favourites and groups

    static boolean isFavourite(Store s, String name) {
        String f = s.str("favLooks");
        if (f == null || name == null) return false;
        for (String n : f.split("\\|")) if (n.equals(name)) return true;
        return false;
    }

    /** Adds or removes a favourite; returns whether it is one now. */
    static boolean toggleFavourite(Store s, String name) {
        boolean was = isFavourite(s, name);
        StringBuilder b = new StringBuilder();
        String f = s.str("favLooks");
        if (f != null) for (String n : f.split("\\|")) if (n.length() > 0 && !n.equals(name)) b.append(b.length() > 0 ? "|" : "").append(n);
        if (!was) b.insert(0, b.length() > 0 ? name + "|" : name);
        s.setStr("favLooks", b.length() == 0 ? null : b.toString());
        return !was;
    }

    /** Looks named in a stored list ("favLooks", "recentLooks"), in its order. */
    static List<Look> listed(Context c, String list) {
        List<Look> out = new ArrayList<Look>();
        if (list != null) for (String n : list.split("\\|")) { Look l = get(c, n); if (l != null && !out.contains(l)) out.add(l); }
        return out;
    }

    /** One category's looks: AlphaLink's own first, then downloaded and imported ones. */
    static List<Look> inCategory(Context c, String cat) {
        List<Look> out = new ArrayList<Look>();
        for (Look l : all(c)) if (cat.equals(l.category)) out.add(l);
        return out;
    }

    /** A look applied on the CPU to small pixels (for the look strip's previews). */
    static int[] preview(Look l, int[] argb) {
        int[] out = new int[argb.length];
        for (int i = 0; i < argb.length; i++) {
            int p = argb[i];
            float[] c = sample(l.rgba, l.size, (p >> 16 & 0xFF) / 255f, (p >> 8 & 0xFF) / 255f, (p & 0xFF) / 255f);
            out[i] = 0xFF000000 | Math.round(c[0] * 255) << 16 | Math.round(c[1] * 255) << 8 | Math.round(c[2] * 255);
        }
        return out;
    }

    // ---------------------------------------------------------------- a look from a picture

    /**
     * Builds a look that gives the photo (src) the tones and colours of a reference picture: the
     * brightness spread is matched curve to curve, and the colour of the shadows, midtones and
     * highlights is moved to the reference's, with its colourfulness. Plain statistics, on the
     * phone; the result is an ordinary look that works on any photo.
     */
    static byte[] fromPicture(int[] src, int[] ref) {
        float[][] a = stats(src), b = stats(ref);
        // brightness: map src's histogram onto ref's (CDF matching), softened
        float[] cdfA = a[0], cdfB = b[0];
        final float[] curve = new float[256];
        int j = 0;
        for (int i = 0; i < 256; i++) {
            while (j < 255 && cdfB[j] < cdfA[i]) j++;
            curve[i] = (i * 0.45f + j * 0.55f) / 255f;
        }
        for (int pass = 0; pass < 3; pass++) { // smooth the mapping so it can't band
            float[] t = curve.clone();
            for (int i = 2; i < 254; i++) curve[i] = (t[i - 2] + t[i - 1] * 2 + t[i] * 3 + t[i + 1] * 2 + t[i + 2]) / 9f;
        }
        for (int i = 1; i < 256; i++) curve[i] = Math.max(curve[i], curve[i - 1]); // never reverses
        // colour per zone (shadows, midtones, highlights): mean opponent colour and spread
        final float[] meanA = a[1], meanB = b[1], spreadA = a[2], spreadB = b[2];
        byte[] t = new byte[N * N * N * 4];
        int k = 0;
        for (int bz = 0; bz < N; bz++)
            for (int gy = 0; gy < N; gy++)
                for (int rx = 0; rx < N; rx++) {
                    float r = rx / (N - 1f), g = gy / (N - 1f), bl = bz / (N - 1f);
                    float y = 0.2126f * r + 0.7152f * g + 0.0722f * bl;
                    float cb = bl - y, cr = r - y;
                    float ny = Curves.at(curve, y);
                    float[] w = zones(y);
                    float ncb = 0, ncr = 0;
                    for (int z = 0; z < 3; z++) {
                        float sc = Math.max(0.5f, Math.min(2f, spreadB[z] / Math.max(0.01f, spreadA[z])));
                        ncb += w[z] * ((cb - meanA[z * 2]) * sc + meanB[z * 2]);
                        ncr += w[z] * ((cr - meanA[z * 2 + 1]) * sc + meanB[z * 2 + 1]);
                    }
                    // back from luma and two opponent channels to RGB
                    float R = ny + ncr, B = ny + ncb, G = (ny - 0.2126f * R - 0.0722f * B) / 0.7152f;
                    t[k++] = (byte) Math.round(clamp(R) * 255);
                    t[k++] = (byte) Math.round(clamp(G) * 255);
                    t[k++] = (byte) Math.round(clamp(B) * 255);
                    t[k++] = (byte) 255;
                }
        return t;
    }

    private static float[] zones(float y) {
        float s = 1 - smooth(0.15f, 0.5f, y), h = smooth(0.5f, 0.85f, y), m = Math.max(0, 1 - s - h);
        return new float[] { s, m, h };
    }

    private static float smooth(float e0, float e1, float x) {
        float t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** {brightness CDF[256], zone means {cb,cr}x3, zone colour spreads x3} */
    private static float[][] stats(int[] px) {
        float[] hist = new float[256], mean = new float[6], spread = new float[3], wsum = new float[3];
        for (int q : px) {
            float r = (q >> 16 & 0xFF) / 255f, g = (q >> 8 & 0xFF) / 255f, b = (q & 0xFF) / 255f;
            float y = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            hist[Math.min(255, (int) (y * 255))]++;
            float[] w = zones(y);
            for (int z = 0; z < 3; z++) { mean[z * 2] += w[z] * (b - y); mean[z * 2 + 1] += w[z] * (r - y); wsum[z] += w[z]; }
        }
        for (int z = 0; z < 3; z++) { mean[z * 2] /= Math.max(1, wsum[z]); mean[z * 2 + 1] /= Math.max(1, wsum[z]); }
        for (int q : px) {
            float r = (q >> 16 & 0xFF) / 255f, g = (q >> 8 & 0xFF) / 255f, b = (q & 0xFF) / 255f;
            float y = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            float[] w = zones(y);
            for (int z = 0; z < 3; z++) {
                float dcb = (b - y) - mean[z * 2], dcr = (r - y) - mean[z * 2 + 1];
                spread[z] += w[z] * (float) Math.sqrt(dcb * dcb + dcr * dcr);
            }
        }
        for (int z = 0; z < 3; z++) spread[z] /= Math.max(1, wsum[z]);
        float[] cdf = new float[256];
        float acc = 0;
        for (int i = 0; i < 256; i++) { acc += hist[i]; cdf[i] = acc / px.length; }
        return new float[][] { cdf, mean, spread };
    }

    /** Saves a made look like an imported one. */
    static synchronized Look addMade(Context c, String name, byte[] table) throws Exception {
        all(c);
        String base = name;
        for (int k = 2; cache.containsKey(name); k++) name = base + " " + k;
        Look l = new Look();
        l.name = name;
        l.imported = true;
        l.category = "Imported";
        l.rgba = table;
        describe(l);
        FileOutputStream f = new FileOutputStream(new File(dir(c), safe(name) + ".lut"));
        try { f.write(table); } finally { f.close(); }
        cache.put(name, l);
        saveIndex(c);
        return l;
    }
}
