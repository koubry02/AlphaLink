package com.instanttransfer.phone;

import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.List;

/**
 * Shots that look alike, taken moments apart: several tries at the same picture. Like a burst,
 * they're shown as one stack. Each shot gets a 64-bit picture fingerprint (a difference hash
 * of its thumbnail: is each of 8x8 spots brighter than the one to its right), kept as "dh:ID".
 * Two fingerprints a few bits apart are the same scene.
 */
final class Similar {
    private Similar() {}

    /** Shots at most this far apart in time can be one stack. */
    static final long GAP_MS = 12000;
    /** Fingerprints at most this many bits apart look alike. */
    private static final int ALIKE_BITS = 12;

    private static volatile boolean running;

    static long hash(Bitmap b) {
        Bitmap s = Bitmap.createScaledBitmap(b, 9, 8, true);
        long h = 0;
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++) {
                h <<= 1;
                if (luma(s.getPixel(x, y)) > luma(s.getPixel(x + 1, y))) h |= 1;
            }
        if (s != b) s.recycle();
        return h;
    }

    private static int luma(int c) {
        return ((c >> 16 & 255) * 299 + (c >> 8 & 255) * 587 + (c & 255) * 114) / 1000;
    }

    static boolean known(Store s, Photo p) { return s.str("dh:" + p.id) != null; }

    /** True if both have fingerprints and they look alike. */
    static boolean alike(Store s, Photo a, Photo b) {
        String x = s.str("dh:" + a.id), y = s.str("dh:" + b.id);
        if (x == null || y == null || x.length() == 0 || y.length() == 0) return false;
        try {
            return Long.bitCount(Long.parseUnsignedLong(x, 16) ^ Long.parseUnsignedLong(y, 16)) <= ALIKE_BITS;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * Fingerprints the shots that could be in a stack (taken within GAP_MS of a neighbour, same
     * camera) and don't have one yet, in the background; then the library regroups once.
     */
    static void scan(final MainActivity a, List<Photo> all) {
        if (running || !a.store.opt("bursts")) return;
        List<Photo> sorted = new ArrayList<Photo>(all);
        java.util.Collections.sort(sorted, new java.util.Comparator<Photo>() {
            public int compare(Photo x, Photo y) { return x.time < y.time ? -1 : x.time > y.time ? 1 : 0; }
        });
        final List<Photo> todo = new ArrayList<Photo>();
        for (int i = 0; i < sorted.size(); i++) {
            Photo p = sorted.get(i);
            if (known(a.store, p)) continue;
            boolean near = (i > 0 && close(sorted.get(i - 1), p)) || (i + 1 < sorted.size() && close(p, sorted.get(i + 1)));
            if (near) todo.add(p);
        }
        if (todo.isEmpty()) return;
        running = true;
        Thread t = new Thread(new Runnable() {
            public void run() {
                int done = 0;
                try {
                    for (Photo p : todo) {
                        Bitmap b = a.thumbs.thumbNow(p);
                        if (b == null) continue; // not at hand now: next time
                        a.store.setStr("dh:" + p.id, Long.toHexString(hash(b)));
                        done++;
                    }
                } catch (Throwable ignored) {
                } finally {
                    running = false;
                }
                if (done > 0) a.runOnUiThread(new Runnable() { public void run() { a.refreshGrid(); } });
            }
        }, "similar");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static boolean close(Photo x, Photo y) {
        return x.cam.equals(y.cam) && Math.abs(x.time - y.time) <= GAP_MS;
    }
}
