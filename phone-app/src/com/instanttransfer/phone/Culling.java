package com.instanttransfer.phone;

import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Checks shots for blur and closed eyes, on the phone and offline, and gives each a score out of
 * 100. Works from whatever is at hand: the JPG, the RAW's own preview, or the developed RAW.
 * Kept per shot: "sharp:ID" (measure), "eyes:ID" (1 closed, 0 open, absent unknown), and from
 * those, judged within each shoot: "cull:ID" ("blur", "eyes", "blur,eyes" or "") and "score:ID".
 */
final class Culling {
    private Culling() {}

    private static volatile boolean running;

    /** A picture of the shot to look at, about maxSide: the JPG, the RAW's preview, else the developed RAW. Blocks. */
    static Bitmap picture(MainActivity a, Photo p, int maxSide) {
        Bitmap b = a.thumbs.previewNow(p, maxSide);
        if (b != null || !RawLoader.reachable(a, p)) return b;
        try { // last resort, slow: develop the RAW
            RawDeveloper.LinearImage li = RawLoader.linearNow(a, p);
            return li.preview.copy(Bitmap.Config.ARGB_8888, false);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Can be looked at without the camera. */
    static boolean onPhone(MainActivity a, Photo p) {
        return a.store.anyImported(p);
    }

    static boolean measured(Store s, Photo p) {
        return s.str("sharp:" + p.id) != null;
    }

    /** Measures one shot. faces: also look for closed eyes. False when there was nothing to look at. */
    static boolean measure(MainActivity a, Photo p, boolean faces) {
        Bitmap b = picture(a, p, 1280);
        if (b == null) return false;
        try {
            a.store.setStr("sharp:" + p.id, String.valueOf(Ai.sharpness(b)));
            if (faces) try {
                List<Ai.Face> fs = Ai.faces(a, b);
                float big = 0.08f * Math.max(b.getWidth(), b.getHeight());
                boolean closed = false, any = false;
                for (Ai.Face fc : fs) if (fc.size >= big && fc.score > 0) { any = true; closed |= fc.eyesClosed(); }
                a.store.setStr("eyes:" + p.id, closed ? "1" : any ? "0" : "-");
            } catch (Throwable ignored) {
                a.store.setStr("eyes:" + p.id, "?"); // tried; not again
            }
        } finally {
            b.recycle();
        }
        return true;
    }

    static float sharp(Store s, String id) {
        try { return Float.parseFloat(s.str("sharp:" + id)); } catch (Exception e) { return -1; }
    }

    static boolean eyesClosed(Store s, String id) {
        return "1".equals(s.str("eyes:" + id));
    }

    /** -1 when not checked yet. */
    static int score(Store s, String id) {
        try { return Integer.parseInt(s.str("score:" + id)); } catch (Exception e) { return -1; }
    }

    static boolean blurry(Store s, String id) {
        String c = s.str("cull:" + id);
        return c != null && c.contains("blur");
    }

    static boolean eyes(Store s, String id) {
        String c = s.str("cull:" + id);
        return c != null && c.contains("eyes");
    }

    /** In words, for the viewer's details. */
    static String describe(Store s, String id) {
        int sc = score(s, id);
        if (sc < 0) return null;
        String e = s.str("eyes:" + id);
        return "Score " + sc + " of 100 · " + (blurry(s, id) ? "blurry" : "sharp")
                + ("1".equals(e) ? ", eyes closed" : "0".equals(e) ? ", eyes open" : "");
    }

    /**
     * Judges every measured shot against its own shoot (a new one after a two-hour break) and its
     * burst: blurry when well below the shoot's sharpest frames, or below the best of its burst.
     */
    static void judge(Store s, List<Photo> all, Collection<List<Photo>> bursts) {
        List<Photo> m = new ArrayList<Photo>();
        for (Photo p : all) if (sharp(s, p.id) >= 0) m.add(p);
        Collections.sort(m, new Comparator<Photo>() {
            public int compare(Photo x, Photo y) { return x.time < y.time ? -1 : x.time > y.time ? 1 : 0; }
        });
        Map<String, Float> burstBest = new HashMap<String, Float>();
        for (List<Photo> st : bursts) {
            float max = 0;
            for (Photo p : st) max = Math.max(max, sharp(s, p.id));
            if (st.size() >= 2) for (Photo p : st) burstBest.put(p.id, max);
        }
        int i = 0;
        while (i < m.size()) {
            int j = i + 1;
            while (j < m.size() && m.get(j).time - m.get(j - 1).time < 2 * 3600_000L) j++;
            List<Float> v = new ArrayList<Float>();
            for (int k = i; k < j; k++) v.add(sharp(s, m.get(k).id));
            Collections.sort(v);
            float median = v.get(v.size() / 2), top = Math.max(1, v.get(Math.min(v.size() - 1, (int) (v.size() * 0.9f)))); // near the sharpest, not one lucky frame
            for (int k = i; k < j; k++) {
                Photo p = m.get(k);
                float sh = sharp(s, p.id);
                Float bb = burstBest.get(p.id);
                boolean blur = sh < 20 || (bb != null ? sh < 0.5f * bb : v.size() >= 5 && sh < 0.3f * median);
                boolean closed = eyesClosed(s, p.id);
                float rel = Math.min(1f, sh / (0.8f * (bb != null ? Math.max(bb, 1) : top)));
                float abs = Math.min(1f, sh / 150f);
                float sc = 100f * (0.65f * (float) Math.sqrt(rel) + 0.35f * (float) Math.sqrt(abs));
                if (closed) sc *= 0.5f;
                if (blur) sc = Math.min(sc, 35f);
                s.setStr("cull:" + p.id, (blur ? "blur" : "") + (closed ? (blur ? ",eyes" : "eyes") : ""));
                s.setStr("score:" + p.id, String.valueOf(Math.round(Math.max(0, Math.min(100, sc)))));
            }
            i = j;
        }
    }

    /** True when heavy work may run now: Battery saver off, or the phone is charging. */
    static boolean mayRun(MainActivity a) {
        if (!a.store.opt("batterySaver")) return true;
        Intent b = a.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return b != null && b.getIntExtra("plugged", 0) != 0;
    }

    /**
     * Checks shots on the phone that haven't been yet, newest first, in the background, then
     * refreshes the library. With "Check new shots" on; waits for charging with Battery saver.
     */
    static void auto(final MainActivity a, final List<Photo> all, final Collection<List<Photo>> bursts) {
        if (running || !a.store.opt("autoCheck") || !mayRun(a)) return;
        final List<Photo> todo = new ArrayList<Photo>();
        // also shots checked before the face model arrived: their eyes weren't looked at
        boolean eyesToo = Ai.have(a, Ai.FACES) || Updates.internet(a) != null;
        for (Photo p : all)
            if (onPhone(a, p) && (!measured(a.store, p) || (eyesToo && a.store.str("eyes:" + p.id) == null))) todo.add(p);
        if (todo.isEmpty()) return;
        Collections.sort(todo, new Comparator<Photo>() {
            public int compare(Photo x, Photo y) { return x.time > y.time ? -1 : x.time < y.time ? 1 : 0; }
        });
        running = true;
        final List<Photo> everyone = new ArrayList<Photo>(all);
        final List<List<Photo>> bs = new ArrayList<List<Photo>>(bursts);
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    boolean faces = Ai.fetch(a, Ai.FACES) == null;
                    int done = 0;
                    for (Photo p : todo) {
                        if (!a.store.opt("autoCheck") || !mayRun(a)) break;
                        if (!faces && measured(a.store, p)) continue; // only here for its eyes, and the face model isn't there
                        if (measure(a, p, faces)) done++;
                        else a.store.setStr("sharp:" + p.id, null);
                        if (done > 0 && done % 8 == 0) { judge(a.store, everyone, bs); a.runOnUiThread(new Runnable() { public void run() { a.refreshGrid(); } }); }
                        if (done >= 300) break; // the rest next time
                    }
                    if (done > 0) {
                        judge(a.store, everyone, bs);
                        a.runOnUiThread(new Runnable() { public void run() { a.refreshGrid(); } });
                    }
                } finally {
                    running = false;
                }
            }
        }, "auto-check");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    static boolean busy() { return running; }
    static void setBusy(boolean b) { running = b; }
}
