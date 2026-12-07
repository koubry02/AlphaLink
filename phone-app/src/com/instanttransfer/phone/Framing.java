package com.instanttransfer.phone;

import java.util.ArrayList;
import java.util.List;

/**
 * Crop suggestions: where the photo's interest is (people and faces, what's near, what stands
 * out), then the crops that keep all of it, cut through none of it, and put it on a third. Each
 * suggestion is an aspect, a zoom and a pan, so it stays adjustable in Crop.
 */
final class Framing {
    private Framing() {}

    /** One suggested crop. */
    static final class Crop {
        String aspect;
        float zoom, panX, panY, score;
    }

    /**
     * Interest over a small copy of the photo (w x h, as stored, 0..1 each pixel).
     * @param px the copy's pixels
     * @param scene the scene model's kinds (512 x 512, squeezed), or null
     * @param depth how near each part is (518 x 518, squeezed, 1 nearest), or null
     * @param faces boxes of faces over the copy (cx, cy, size each), or null
     */
    static float[] interest(int[] px, int w, int h, byte[] scene, float[] depth, float[] faces) {
        float[] g = MaskPainter.gray(px);
        float[] m = new float[w * h];
        // what stands out: local contrast, spread a little
        for (int y = 1; y < h - 1; y++)
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                m[i] = Math.abs(g[i + 1] - g[i - 1]) + Math.abs(g[i + w] - g[i - w]);
            }
        float mx = 1e-6f;
        for (float v : m) mx = Math.max(mx, v);
        for (int i = 0; i < m.length; i++) m[i] = 0.35f * Math.min(1, m[i] / mx * 2);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (scene != null) {
                    int k = scene[Math.min(511, y * 512 / h) * 512 + Math.min(511, x * 512 / w)];
                    // people most; things (cars, tables, chairs...) some; sky, walls, ground, roads not
                    if (k == 13) m[i] += 1.0f;
                    else if (k == 21 || k == 16 || k == 20 || k == 23 || k == 24 || k == 31 || k == 8) m[i] += 0.35f;
                    else if (k == 3 || k == 1 || k == 6 || k == 4 || k == 7 || k == 12 || k == 14 || k == 30 || k == 10) m[i] *= 0.4f;
                }
                if (depth != null) m[i] += 0.6f * Math.max(0, depth[Math.min(517, y * 518 / h) * 518 + Math.min(517, x * 518 / w)] - 0.5f) * 2;
            }
        if (faces != null)
            for (int f = 0; f + 2 < faces.length; f += 3) {
                float cx = faces[f], cy = faces[f + 1], r = Math.max(2, faces[f + 2] * 0.7f);
                for (int y = Math.max(0, (int) (cy - r)); y < Math.min(h, (int) (cy + r)); y++)
                    for (int x = Math.max(0, (int) (cx - r)); x < Math.min(w, (int) (cx + r)); x++)
                        if (Math.hypot(x - cx, y - cy) < r) m[y * w + x] += 2f;
            }
        return m;
    }

    /** The best few crops for the photo (most interest kept, none cut, on a third), best first. */
    static List<Crop> suggest(float[] m, int w, int h, EditParams now, int srcW, int srcH) {
        String[] aspects = { now.aspect, "Original", "4:5", "1:1", "3:2", "16:9" };
        float[] zooms = { 1f, 1.15f, 1.3f, 1.5f, 1.75f };
        double total = 0;
        for (float v : m) total += v;
        if (total <= 0) return new ArrayList<Crop>();
        List<Crop> all = new ArrayList<Crop>();
        EditParams e = now.copy();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (String asp : aspects) {
            if (!seen.add(asp)) continue;
            for (float z : zooms)
                for (int py = -3; py <= 3; py++)
                    for (int pxi = -3; pxi <= 3; pxi++) {
                        if (z == 1 && (pxi != 0 || py != 0) && asp.equals("Original")) continue; // nothing to move
                        e.aspect = asp; e.zoom = z; e.panX = pxi / 3f; e.panY = py / 3f;
                        float[] g = e.geometry(srcW, srcH);
                        Crop c = new Crop();
                        c.aspect = asp; c.zoom = z; c.panX = e.panX; c.panY = e.panY;
                        c.score = score(m, w, h, g, srcW, srcH, total) - 0.12f * (z - 1) - (asp.equals(now.aspect) ? 0 : 0.03f);
                        all.add(c);
                    }
        }
        java.util.Collections.sort(all, new java.util.Comparator<Crop>() {
            public int compare(Crop x, Crop y) { return Float.compare(y.score, x.score); }
        });
        // three that differ: another aspect, or clearly another place or size
        List<Crop> out = new ArrayList<Crop>();
        for (Crop c : all) {
            boolean near = false;
            for (Crop o : out)
                near |= o.aspect.equals(c.aspect) && Math.abs(o.zoom - c.zoom) < 0.2f && Math.abs(o.panX - c.panX) < 0.5f && Math.abs(o.panY - c.panY) < 0.5f;
            if (!near) out.add(c);
            if (out.size() == 3) break;
        }
        return out;
    }

    private static float score(float[] m, int w, int h, float[] g, int srcW, int srcH, double total) {
        int n = 20;
        double inside = 0, cx = 0, cy = 0;
        for (int j = 0; j < n; j++)
            for (int i = 0; i < n; i++) {
                float u = (i + 0.5f) / n, v = (j + 0.5f) / n;
                float val = at(m, w, h, g, srcW, srcH, u, v);
                inside += val; cx += val * u; cy += val * v;
            }
        if (inside <= 0) return -9;
        cx /= inside; cy /= inside;
        double kept = inside / (n * n) * (g[0] * g[1]) / ((double) srcW * srcH) * (w * h) / total;
        // interest on the edge: something cut in two
        double edge = 0;
        int k = 0;
        for (int i = 0; i < n; i++) {
            float u = (i + 0.5f) / n;
            edge += at(m, w, h, g, srcW, srcH, u, 0.02f) + at(m, w, h, g, srcW, srcH, u, 0.98f)
                    + at(m, w, h, g, srcW, srcH, 0.02f, u) + at(m, w, h, g, srcW, srcH, 0.98f, u);
            k += 4;
        }
        double meanIn = inside / (n * n);
        edge = edge / k / Math.max(1e-4, meanIn);
        // the centre of interest on a third (or the middle, which suits one centred thing too)
        double best = 9;
        for (float tx : new float[] { 1 / 3f, 0.5f, 2 / 3f })
            for (float ty : new float[] { 1 / 3f, 0.5f, 2 / 3f }) {
                double d = Math.hypot(cx - tx, cy - ty) + ((tx == 0.5f && ty == 0.5f) ? 0.06 : 0);
                best = Math.min(best, d);
            }
        return (float) (Math.min(1, kept) - 0.25 * edge - 0.8 * best);
    }

    /** Interest at a point of the crop (u, v 0..1), through its geometry to the photo. */
    private static float at(float[] m, int w, int h, float[] g, int srcW, int srcH, float u, float v) {
        float ox = (u - 0.5f) * g[0], oy = (v - 0.5f) * g[1];
        float sx = g[2] * ox + g[3] * oy + g[6], sy = g[4] * ox + g[5] * oy + g[7];
        int x = (int) (sx / srcW * w), y = (int) (sy / srcH * h);
        if (x < 0 || y < 0 || x >= w || y >= h) return 0;
        return m[y * w + x];
    }
}
