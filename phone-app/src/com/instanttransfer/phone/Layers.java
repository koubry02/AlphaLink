package com.instanttransfer.phone;

import java.util.ArrayList;
import java.util.List;

/**
 * Working with where layers apply: the parts of a photo found as layers, what a tap adds or
 * takes away, and a layer turned into Erase strokes. Maps are 0..1, row by row.
 */
final class Layers {
    private Layers() {}

    /** A layer found in the photo: its kind, name, and its own map over the mask (null: its kind's). */
    static final class Found {
        final String type, name;
        final boolean invert;
        final float[] map;
        Found(String type, String name, boolean invert, float[] map) { this.type = type; this.name = name; this.invert = invert; this.map = map; }
    }

    /**
     * The photo's parts, largest first within each kind: each person (when there are several),
     * the background behind people, the sky, then plants, water, buildings, mountains, roads
     * and ground where they cover enough of the photo.
     */
    static List<Found> find(Finder f, int mw, int mh) {
        List<Found> out = new ArrayList<Found>();
        byte[] scene = f.scene();
        int n = scene.length;
        List<int[]> people = Finder.people(scene, 512);
        if (people.size() == 1) out.add(new Found("People", "Person", false, null));
        else for (int i = 0; i < people.size(); i++) {
            int[] b = people.get(i);
            // the person's own pixels in their box (a little bigger), joined to the largest piece there
            int pad = 6;
            float[] m = new float[n];
            for (int y = Math.max(0, b[1] - pad); y < Math.min(512, b[3] + pad); y++)
                for (int x = Math.max(0, b[0] - pad); x < Math.min(512, b[2] + pad); x++)
                    if (scene[y * 512 + x] == 13) m[y * 512 + x] = 1;
            out.add(new Found("People", "Person " + (i + 1), false, MaskPainter.resample(f.refine(m), f.w, f.h, mw, mh)));
        }
        if (!people.isEmpty()) out.add(new Found("People", "Background", true, null));
        String[] kinds = { "Sky", "Plants", "Water", "Buildings", "Mountains", "Road", "Ground" };
        for (String k : kinds) {
            int[] cls = Ai.classesOf(k);
            int cnt = 0;
            for (byte v : scene) for (int q : cls) if (v == q) { cnt++; break; }
            if (cnt * 100 >= n * 3) out.add(new Found(k, k, false, null));
        }
        return out;
    }

    /**
     * What a tap makes of a layer now (mw x mh): with add, the first candidate (cw x ch, likeliest
     * first) that's mostly new joins it; without, the smallest that's mostly in it leaves it. The
     * patch of like colour is the last resort. null when no candidate fits.
     */
    static float[] pick(List<float[]> cands, float[] colour, int cw, int ch, float[] now, int mw, int mh, boolean add) {
        List<float[]> all = new ArrayList<float[]>();
        for (float[] c : cands) all.add(MaskPainter.resample(c, cw, ch, mw, mh));
        float[] col = colour == null ? null : MaskPainter.resample(colour, cw, ch, mw, mh);
        float[] got = add ? addOf(all, now) : removeOf(all, now);
        if (got == null && col != null) {
            List<float[]> one = new ArrayList<float[]>();
            one.add(col);
            got = add ? addOf(one, now) : removeOf(one, now);
        }
        return got;
    }

    private static float[] addOf(List<float[]> cands, float[] now) {
        for (float[] c : cands) {
            double sum = 0, fresh = 0;
            for (int i = 0; i < c.length; i++) { sum += c[i]; fresh += Math.max(0, c[i] - now[i]); }
            if (sum < 4 || fresh < sum * 0.25) continue;
            float[] o = now.clone();
            for (int i = 0; i < o.length; i++) o[i] = Math.max(o[i], c[i]);
            return o;
        }
        return null;
    }

    private static float[] removeOf(List<float[]> cands, float[] now) {
        float[] best = null;
        double bestSum = Double.MAX_VALUE;
        for (float[] c : cands) {
            double sum = 0, in = 0;
            for (int i = 0; i < c.length; i++) { sum += c[i]; in += Math.min(c[i], now[i]); }
            if (sum < 4 || in < sum * 0.3) continue;
            if (sum < bestSum) { bestSum = sum; best = c; }
        }
        if (best == null) return null;
        float[] o = now.clone();
        for (int i = 0; i < o.length; i++) o[i] *= 1 - best[i];
        return o;
    }

    /**
     * Erase strokes (x, y, radius of the long side, 0..1) that cover where a map applies, a little
     * wider: one stroke for each separate part, largest first, up to six.
     */
    static List<float[]> strokes(float[] area, int w, int h) {
        int n = w * h;
        boolean[] on = new boolean[n];
        for (int i = 0; i < n; i++) on[i] = area[i] > 0.35f;
        int[] label = new int[n], stack = new int[n];
        List<int[]> comps = new ArrayList<int[]>(); // label, size
        int next = 0;
        for (int s = 0; s < n; s++) {
            if (!on[s] || label[s] != 0) continue;
            next++;
            int sp = 0, size = 0;
            stack[sp++] = s;
            label[s] = next;
            while (sp > 0) {
                int i = stack[--sp], x = i % w, y = i / w;
                size++;
                for (int d = 0; d < 4; d++) {
                    int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = y + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                    int j = ny * w + nx;
                    if (on[j] && label[j] == 0) { label[j] = next; stack[sp++] = j; }
                }
            }
            if (size >= Math.max(12, n / 5000)) comps.add(new int[] { next, size });
        }
        java.util.Collections.sort(comps, new java.util.Comparator<int[]>() { public int compare(int[] a, int[] b) { return b[1] - a[1]; } });
        while (comps.size() > 6) comps.remove(comps.size() - 1);
        List<float[]> out = new ArrayList<float[]>();
        int side = Math.max(w, h);
        for (int[] c : comps) {
            int id = c[0];
            float rp = Math.max(3, Math.min(24, (float) Math.sqrt(c[1]) / 5));
            int grow = 2; // a little wider than the part: its edge goes too
            int step = Math.max(2, Math.round(rp * 1.3f)); // a cell's half diagonal is under the radius: covered
            int x0 = w, y0 = h, x1 = 0, y1 = 0;
            for (int i = 0; i < n; i++) if (label[i] == id) { int x = i % w, y = i / w; x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y); }
            x0 = Math.max(0, x0 - grow); y0 = Math.max(0, y0 - grow); x1 = Math.min(w - 1, x1 + grow); y1 = Math.min(h - 1, y1 + grow);
            List<Float> dabs = new ArrayList<Float>();
            for (int cy = y0; cy <= y1; cy += step)
                for (int cx = x0; cx <= x1; cx += step) {
                    // the part's pixels in this cell, grown: their middle gets a dab
                    float sx = 0, sy = 0;
                    int k = 0;
                    for (int y = cy; y < Math.min(cy + step, y1 + 1); y++)
                        for (int x = cx; x < Math.min(cx + step, x1 + 1); x++) {
                            if (!near(label, id, x, y, w, h, grow)) continue;
                            sx += x; sy += y; k++;
                        }
                    if (k == 0) continue;
                    dabs.add((sx / k + 0.5f) / w); dabs.add((sy / k + 0.5f) / h); dabs.add(rp / side);
                }
            float[] st = new float[dabs.size()];
            for (int i = 0; i < st.length; i++) st[i] = dabs.get(i);
            if (st.length > 0) out.add(st);
        }
        return out;
    }

    private static boolean near(int[] label, int id, int x, int y, int w, int h, int r) {
        for (int dy = -r; dy <= r; dy++) {
            int yy = y + dy;
            if (yy < 0 || yy >= h) continue;
            for (int dx = -r; dx <= r; dx++) {
                int xx = x + dx;
                if (xx >= 0 && xx < w && label[yy * w + xx] == id) return true;
            }
        }
        return false;
    }
}
