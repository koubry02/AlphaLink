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

    /**
     * @param sky the sky's likelihood over the photo (sw x sh, 0..1), or null if not worked out
     */
    static byte[] paint(EditParams p, int mw, int mh, float[] sky, int sw, int sh) {
        byte[] out = new byte[mw * mh * 4];
        for (int i = 0; i < p.masks.size() && i < 4; i++) {
            EditParams.Mask m = p.masks.get(i);
            float[] ch = new float[mw * mh];
            if (m.type.equals("Linear")) linear(m, ch, mw, mh);
            else if (m.type.equals("Radial")) radial(m, ch, mw, mh);
            else if (m.type.equals("Sky")) skyInto(sky, sw, sh, ch, mw, mh);
            else if (m.type.equals("Subject")) skyInto(m.subject, 512, 512, ch, mw, mh);
            else brush(m, ch, mw, mh);
            if (m.invert) for (int k = 0; k < ch.length; k++) ch[k] = 1 - ch[k];
            for (int k = 0; k < ch.length; k++) out[k * 4 + i] = (byte) Math.round(Math.max(0, Math.min(1, ch[k])) * 255);
        }
        return out;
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
