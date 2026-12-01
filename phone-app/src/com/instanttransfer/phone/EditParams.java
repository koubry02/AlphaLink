package com.instanttransfer.phone;

import org.json.JSONObject;

/**
 * One photo's edit, as numbers. The original file is never touched: these are kept per shot and
 * applied again whenever the editor opens or a copy is saved.
 */
final class EditParams {
    // light, -1..1 except exposure in EV (-3..3)
    float exposure, contrast, highlights, shadows, whites, blacks;
    // colour
    float temp, tint, vibrance, saturation;
    // effects
    float clarity, sharpen, vignette, grain;
    // geometry: straighten in degrees, quarter turns clockwise, mirror, crop zoom and pan (-1..1)
    float angle, zoom = 1, panX, panY;
    int quarter;
    boolean flip;
    String aspect = "Original";
    // look (3D LUT) and how strongly
    String look;
    float lookMix = 1;

    static final String[] ASPECTS = { "Original", "1:1", "4:5", "3:2", "16:9", "9:16" };

    EditParams copy() {
        try { return of(json()); } catch (Exception e) { return new EditParams(); }
    }

    boolean isNeutral() {
        return exposure == 0 && contrast == 0 && highlights == 0 && shadows == 0 && whites == 0 && blacks == 0
                && temp == 0 && tint == 0 && vibrance == 0 && saturation == 0 && clarity == 0 && sharpen == 0
                && vignette == 0 && grain == 0 && angle == 0 && quarter == 0 && !flip && zoom == 1
                && "Original".equals(aspect) && look == null;
    }

    /** The colour and light part only (what a preset carries). */
    void copyLookFrom(EditParams o) {
        exposure = o.exposure; contrast = o.contrast; highlights = o.highlights; shadows = o.shadows;
        whites = o.whites; blacks = o.blacks; temp = o.temp; tint = o.tint; vibrance = o.vibrance;
        saturation = o.saturation; clarity = o.clarity; sharpen = o.sharpen; vignette = o.vignette;
        grain = o.grain; look = o.look; lookMix = o.lookMix;
    }

    JSONObject json() throws Exception {
        JSONObject o = new JSONObject();
        o.put("exposure", exposure); o.put("contrast", contrast); o.put("highlights", highlights);
        o.put("shadows", shadows); o.put("whites", whites); o.put("blacks", blacks);
        o.put("temp", temp); o.put("tint", tint); o.put("vibrance", vibrance); o.put("saturation", saturation);
        o.put("clarity", clarity); o.put("sharpen", sharpen); o.put("vignette", vignette); o.put("grain", grain);
        o.put("angle", angle); o.put("zoom", zoom); o.put("panX", panX); o.put("panY", panY);
        o.put("quarter", quarter); o.put("flip", flip); o.put("aspect", aspect);
        if (look != null) o.put("look", look);
        o.put("lookMix", lookMix);
        return o;
    }

    static EditParams of(JSONObject o) {
        EditParams p = new EditParams();
        p.exposure = f(o, "exposure"); p.contrast = f(o, "contrast"); p.highlights = f(o, "highlights");
        p.shadows = f(o, "shadows"); p.whites = f(o, "whites"); p.blacks = f(o, "blacks");
        p.temp = f(o, "temp"); p.tint = f(o, "tint"); p.vibrance = f(o, "vibrance"); p.saturation = f(o, "saturation");
        p.clarity = f(o, "clarity"); p.sharpen = f(o, "sharpen"); p.vignette = f(o, "vignette"); p.grain = f(o, "grain");
        p.angle = f(o, "angle"); p.zoom = (float) o.optDouble("zoom", 1); p.panX = f(o, "panX"); p.panY = f(o, "panY");
        p.quarter = o.optInt("quarter"); p.flip = o.optBoolean("flip"); p.aspect = o.optString("aspect", "Original");
        p.look = o.has("look") ? o.optString("look") : null;
        p.lookMix = (float) o.optDouble("lookMix", 1);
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
