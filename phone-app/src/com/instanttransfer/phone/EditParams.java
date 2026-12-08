package com.instanttransfer.phone;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * One photo's edit, as numbers. The original file is never touched: these are kept per shot and
 * applied again whenever the editor opens or a copy is saved.
 */
final class EditParams {
    // light, -1..1 except exposure in EV (-3..3)
    float exposure, contrast, highlights, shadows, whites, blacks;
    // colour
    float temp, tint, vibrance, saturation;
    // effects; dehaze -1..1 (negative adds haze)
    float clarity, sharpen, vignette, grain, dehaze;
    // HDR photo: how many stops brighter the brightest parts may go (0.5..3) and how far down
    // the brightness the glow reaches (0 only the brightest .. 1 down into the mid-tones)
    float hdrStops = 2, hdrReach = 0.5f;
    /** Saved as an HDR photo: 1 yes, 0 no, -1 not chosen (edits from before it was chosen per edit). */
    int hdr = -1;
    // geometry: straighten in degrees, quarter turns clockwise, mirror, crop zoom and pan (-1..1)
    float angle, zoom = 1, panX, panY;
    int quarter;
    boolean flip;
    String aspect = "Original";
    // look (3D LUT) and how strongly
    String look;
    float lookMix = 1;
    // detail: noise reduction for brightness and for colour, 0..1
    float nrLum, nrColor;
    // tone curve: points x0,y0,x1,y1... (0..1) for all channels, then red, green, blue
    float[][] curves = { new float[0], new float[0], new float[0], new float[0] };
    // HSL: for red, orange, yellow, green, aqua, blue, purple, magenta: hue, saturation, luminance (-1..1)
    float[] hsl = new float[24];
    // colour grading: shadows, midtones, highlights as hue (degrees) and amount (0..1); balance -1..1
    float[] grade = new float[6];
    float balance;
    // edit the RAW's full range instead of the JPG
    boolean raw;
    // local adjustments
    List<Mask> masks = new ArrayList<Mask>();
    // depth: lens blur 0..1 with the distance kept sharp (0 far .. 1 near), fog 0..1
    float lensBlur, focus = 0.8f, fog;
    // erase: strokes painted over what to remove, each dabs of x, y, radius (normalised source coordinates)
    List<float[]> erase = new ArrayList<float[]>();
    // saved larger by an AI model: 0 no, 2 twice the size, 1 back to the original's size after a crop
    int larger;

    static final String[] BANDS = { "Red", "Orange", "Yellow", "Green", "Aqua", "Blue", "Purple", "Magenta" };

    /** How many layers an edit can have (two RGBA textures on the GPU). */
    static final int MAX_LAYERS = 8;

    /**
     * One local adjustment: where (brush, linear, radial, sky, a tapped subject, a kind of thing
     * found by the scene model, people's hair, skin, face, clothes or eyes, near or far) and what
     * it changes there. For "Depth" x0 is how far it reaches (0 near .. 1 far).
     */
    static final class Mask {
        String type = "Brush";
        float exposure, contrast, highlights, shadows, temp, tint, saturation, clarity;
        float smooth; // skin smoothing 0..1
        // more of what a layer can change: -1..1, except blur, noise and mono 0..1
        float whites, blacks, vibrance, hue, dehaze, sharpen, blur, noise, hdr, mono;
        // the layer itself: its name (null: from its kind), how much of it applies, hidden
        String name;
        float opacity = 1;
        boolean hidden;
        // where it applies when chosen by taps, merged or kept as found: a stored map (LayerStore), or null
        String ref;
        boolean snap; // brush strokes follow the photo's edges
        // linear: from (x0,y0) to (x1,y1); radial: centre (x0,y0), radii (x1,y1); normalised source coordinates
        float x0 = 0.5f, y0 = 0.3f, x1 = 0.5f, y1 = 0.7f, feather = 0.5f;
        boolean invert;
        // brush dabs: x, y, radius, strength (negative to erase), in normalised source coordinates
        float[] dabs = new float[0];
        // Subject: the found thing's map (512 x 512 over the source, squeezed) for the tap at (x0, y0); not saved
        float[] subject;
        int subjectW = 512, subjectH = 512;
        float subjectX = -1, subjectY = -1;

        JSONObject json() throws Exception {
            JSONObject o = new JSONObject();
            o.put("type", type);
            o.put("a", arr(new float[] { exposure, contrast, highlights, shadows, temp, tint, saturation, clarity }));
            o.put("g", arr(new float[] { x0, y0, x1, y1, feather }));
            o.put("invert", invert);
            o.put("dabs", arr(dabs));
            if (smooth != 0) o.put("smooth", smooth);
            float[] more = more();
            if (!allZero(more)) o.put("b", arr(more));
            if (name != null) o.put("name", name);
            if (opacity != 1) o.put("opacity", opacity);
            if (hidden) o.put("hidden", true);
            if (ref != null) o.put("ref", ref);
            if (snap) o.put("snap", true);
            return o;
        }

        float[] more() { return new float[] { whites, blacks, vibrance, hue, dehaze, sharpen, blur, noise, hdr, mono }; }

        /** Changes nothing where it applies (only where: a new layer, or one just found). */
        boolean neutral() {
            return exposure == 0 && contrast == 0 && highlights == 0 && shadows == 0 && temp == 0 && tint == 0
                    && saturation == 0 && clarity == 0 && smooth == 0 && allZero(more());
        }

        /** The settings of another layer (not where it applies). */
        void settingsFrom(Mask o) {
            exposure = o.exposure; contrast = o.contrast; highlights = o.highlights; shadows = o.shadows;
            temp = o.temp; tint = o.tint; saturation = o.saturation; clarity = o.clarity; smooth = o.smooth;
            whites = o.whites; blacks = o.blacks; vibrance = o.vibrance; hue = o.hue; dehaze = o.dehaze;
            sharpen = o.sharpen; blur = o.blur; noise = o.noise; hdr = o.hdr; mono = o.mono;
        }

        Mask copy() {
            try { Mask m = of(json()); m.subject = subject; m.subjectW = subjectW; m.subjectH = subjectH; m.subjectX = subjectX; m.subjectY = subjectY; return m; }
            catch (Exception e) { return new Mask(); }
        }

        static Mask of(JSONObject o) {
            Mask m = new Mask();
            m.type = o.optString("type", "Brush");
            float[] a = floats(o.optJSONArray("a"), 8);
            m.exposure = a[0]; m.contrast = a[1]; m.highlights = a[2]; m.shadows = a[3];
            m.temp = a[4]; m.tint = a[5]; m.saturation = a[6]; m.clarity = a[7];
            float[] g = floats(o.optJSONArray("g"), 5);
            m.x0 = g[0]; m.y0 = g[1]; m.x1 = g[2]; m.y1 = g[3]; m.feather = g[4];
            m.invert = o.optBoolean("invert");
            m.dabs = floats(o.optJSONArray("dabs"), -1);
            m.smooth = (float) o.optDouble("smooth", 0);
            float[] b = floats(o.optJSONArray("b"), 10);
            m.whites = b[0]; m.blacks = b[1]; m.vibrance = b[2]; m.hue = b[3]; m.dehaze = b[4];
            m.sharpen = b[5]; m.blur = b[6]; m.noise = b[7]; m.hdr = b[8]; m.mono = b[9];
            m.name = o.has("name") ? o.optString("name") : null;
            m.opacity = (float) o.optDouble("opacity", 1);
            m.hidden = o.optBoolean("hidden");
            m.ref = o.has("ref") ? o.optString("ref") : null;
            m.snap = o.optBoolean("snap");
            return m;
        }
    }

    static JSONArray arr(float[] v) throws Exception {
        JSONArray a = new JSONArray();
        for (float f : v) a.put((double) f);
        return a;
    }

    static float[] floats(JSONArray a, int n) {
        int len = a == null ? 0 : a.length();
        float[] out = new float[n < 0 ? len : n];
        for (int i = 0; i < Math.min(len, out.length); i++) out[i] = (float) a.optDouble(i, 0);
        return out;
    }

    static final String[] ASPECTS = { "Original", "1:1", "4:5", "3:2", "16:9", "9:16" };

    EditParams copy() {
        try { return of(json()); } catch (Exception e) { return new EditParams(); }
    }

    boolean isNeutral() {
        return exposure == 0 && contrast == 0 && highlights == 0 && shadows == 0 && whites == 0 && blacks == 0
                && temp == 0 && tint == 0 && vibrance == 0 && saturation == 0 && clarity == 0 && sharpen == 0
                && vignette == 0 && grain == 0 && dehaze == 0 && angle == 0 && quarter == 0 && !flip && zoom == 1
                && "Original".equals(aspect) && look == null && nrLum == 0 && nrColor == 0 && !hasCurve()
                && allZero(hsl) && allZero(grade) && masks.isEmpty() && lensBlur == 0 && fog == 0 && erase.isEmpty() && larger == 0;
    }

    static boolean allZero(float[] v) {
        for (float f : v) if (f != 0) return false;
        return true;
    }

    boolean hasCurve() {
        for (float[] c : curves) if (c.length > 0) return true;
        return false;
    }

    /** The colour and light part only (what a preset carries). */
    void copyLookFrom(EditParams o) {
        nrLum = o.nrLum; nrColor = o.nrColor; balance = o.balance;
        hsl = o.hsl.clone(); grade = o.grade.clone();
        curves = new float[][] { o.curves[0].clone(), o.curves[1].clone(), o.curves[2].clone(), o.curves[3].clone() };
        exposure = o.exposure; contrast = o.contrast; highlights = o.highlights; shadows = o.shadows;
        whites = o.whites; blacks = o.blacks; temp = o.temp; tint = o.tint; vibrance = o.vibrance;
        saturation = o.saturation; clarity = o.clarity; sharpen = o.sharpen; vignette = o.vignette;
        grain = o.grain; dehaze = o.dehaze; look = o.look; lookMix = o.lookMix;
    }

    JSONObject json() throws Exception {
        JSONObject o = new JSONObject();
        o.put("exposure", exposure); o.put("contrast", contrast); o.put("highlights", highlights);
        o.put("shadows", shadows); o.put("whites", whites); o.put("blacks", blacks);
        o.put("temp", temp); o.put("tint", tint); o.put("vibrance", vibrance); o.put("saturation", saturation);
        o.put("clarity", clarity); o.put("sharpen", sharpen); o.put("vignette", vignette); o.put("grain", grain);
        if (dehaze != 0) o.put("dehaze", dehaze);
        if (hdr >= 0) o.put("hdr", hdr);
        if (hdrStops != 2) o.put("hdrStops", hdrStops);
        if (hdrReach != 0.5f) o.put("hdrReach", hdrReach);
        o.put("angle", angle); o.put("zoom", zoom); o.put("panX", panX); o.put("panY", panY);
        o.put("quarter", quarter); o.put("flip", flip); o.put("aspect", aspect);
        if (look != null) o.put("look", look);
        o.put("lookMix", lookMix);
        o.put("nrLum", nrLum); o.put("nrColor", nrColor);
        JSONArray cv = new JSONArray();
        for (float[] c : curves) cv.put(arr(c));
        o.put("curves", cv);
        o.put("hsl", arr(hsl));
        o.put("grade", arr(grade));
        o.put("balance", balance);
        o.put("raw", raw);
        JSONArray ms = new JSONArray();
        for (Mask m : masks) ms.put(m.json());
        o.put("masks", ms);
        if (lensBlur != 0 || fog != 0) { o.put("lensBlur", lensBlur); o.put("focus", focus); o.put("fog", fog); }
        if (!erase.isEmpty()) {
            JSONArray er = new JSONArray();
            for (float[] st : erase) er.put(arr(st));
            o.put("erase", er);
        }
        if (larger != 0) o.put("larger", larger);
        return o;
    }

    static EditParams of(JSONObject o) {
        EditParams p = new EditParams();
        p.exposure = f(o, "exposure"); p.contrast = f(o, "contrast"); p.highlights = f(o, "highlights");
        p.shadows = f(o, "shadows"); p.whites = f(o, "whites"); p.blacks = f(o, "blacks");
        p.temp = f(o, "temp"); p.tint = f(o, "tint"); p.vibrance = f(o, "vibrance"); p.saturation = f(o, "saturation");
        p.clarity = f(o, "clarity"); p.sharpen = f(o, "sharpen"); p.vignette = f(o, "vignette"); p.grain = f(o, "grain");
        p.dehaze = f(o, "dehaze");
        p.hdr = o.optInt("hdr", -1);
        p.hdrStops = (float) o.optDouble("hdrStops", 2);
        p.hdrReach = (float) o.optDouble("hdrReach", 0.5);
        p.angle = f(o, "angle"); p.zoom = (float) o.optDouble("zoom", 1); p.panX = f(o, "panX"); p.panY = f(o, "panY");
        p.quarter = o.optInt("quarter"); p.flip = o.optBoolean("flip"); p.aspect = o.optString("aspect", "Original");
        p.look = o.has("look") ? o.optString("look") : null;
        p.lookMix = (float) o.optDouble("lookMix", 1);
        p.nrLum = f(o, "nrLum"); p.nrColor = f(o, "nrColor");
        JSONArray cv = o.optJSONArray("curves");
        for (int i = 0; i < 4; i++) p.curves[i] = floats(cv == null ? null : cv.optJSONArray(i), -1);
        p.hsl = floats(o.optJSONArray("hsl"), 24);
        p.grade = floats(o.optJSONArray("grade"), 6);
        p.balance = f(o, "balance");
        p.raw = o.optBoolean("raw");
        JSONArray ms = o.optJSONArray("masks");
        if (ms != null) for (int i = 0; i < ms.length() && i < MAX_LAYERS; i++) p.masks.add(Mask.of(ms.optJSONObject(i)));
        p.lensBlur = f(o, "lensBlur");
        p.focus = (float) o.optDouble("focus", 0.8);
        p.fog = f(o, "fog");
        JSONArray er = o.optJSONArray("erase");
        if (er != null) for (int i = 0; i < er.length(); i++) p.erase.add(floats(er.optJSONArray(i), -1));
        p.larger = o.optInt("larger");
        return p;
    }

    private static float f(JSONObject o, String k) { return (float) o.optDouble(k, 0); }

    /** Width / height of the crop, given the turned source's aspect. */
    float cropAspect(float sourceAspect) {
        if (aspect == null || aspect.equals("Original")) return sourceAspect;
        String[] p = aspect.split(":");
        return Float.parseFloat(p[0]) / Float.parseFloat(p[1]);
    }

    /**
     * Geometry for drawing: from a point of the output (pixels, centred, y down) to the source
     * (pixels from its top-left). Returns {cropW, cropH, m00, m01, m10, m11, cx, cy} where
     * source = m * out + c, matrix in rows.
     */
    float[] geometry(int srcW, int srcH) {
        int q = ((quarter % 4) + 4) % 4;
        float dw = q % 2 == 1 ? srcH : srcW, dh = q % 2 == 1 ? srcW : srcH; // display size after quarter turns
        double t = Math.toRadians(angle), c = Math.abs(Math.cos(t)), s = Math.abs(Math.sin(t));
        float r = cropAspect(dw / dh);
        // largest centred rectangle of aspect r inside the straightened picture
        double h = Math.min(dw / (r * c + s), dh / (r * s + c));
        h /= Math.max(1f, zoom);
        double w = r * h;
        // display -> source: undo straighten, then mirror, then the quarter turns
        double ct = Math.cos(t), st = Math.sin(t);
        double a00 = ct, a01 = st, a10 = -st, a11 = ct; // inverse of a clockwise turn by t (y down)
        if (flip) { a00 = -a00; a01 = -a01; }
        double b00 = a00, b01 = a01, b10 = a10, b11 = a11;
        for (int i = 0; i < q; i++) { // inverse of a clockwise quarter: (x, y) -> (y, -x)
            double n00 = b10, n01 = b11, n10 = -b00, n11 = -b01;
            b00 = n00; b01 = n01; b10 = n10; b11 = n11;
        }
        // pan: move the crop's centre within the room left over, in display pixels
        double roomX = Math.max(0, (dw - w * c - h * s) / 2), roomY = Math.max(0, (dh - w * s - h * c) / 2);
        double ox = panX * roomX, oy = panY * roomY;
        double cx = 0, cy = 0;
        for (int tries = 0; tries < 30; tries++) { // keep every corner of the crop on the picture
            cx = srcW / 2.0 + b00 * ox + b01 * oy;
            cy = srcH / 2.0 + b10 * ox + b11 * oy;
            boolean inside = true;
            for (int k = 0; k < 4 && inside; k++) {
                double px = (k % 2 == 0 ? -w : w) / 2, py = (k < 2 ? -h : h) / 2;
                double sx = b00 * px + b01 * py + cx, sy = b10 * px + b11 * py + cy;
                inside = sx >= -0.5 && sy >= -0.5 && sx <= srcW + 0.5 && sy <= srcH + 0.5;
            }
            if (inside) break;
            ox *= 0.85;
            oy *= 0.85;
        }
        return new float[] { (float) w, (float) h, (float) b00, (float) b01, (float) b10, (float) b11, (float) cx, (float) cy };
    }
}
