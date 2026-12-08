package com.instanttransfer.phone;

import android.content.Context;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Where a layer applies, when it isn't drawn from numbers: picked by taps, merged from two layers,
 * or kept as found. A map of 0..255 over the photo as stored (not turned), kept on the phone in
 * its own small compressed file named by its contents, so undo, redo and saved edits just point at
 * one. A map that changes is a new file; the old one stays for the edits that still use it.
 */
final class LayerStore {
    private LayerStore() {}

    /** A map and its size. */
    static final class Map {
        final float[] v;
        final int w, h;
        Map(float[] v, int w, int h) { this.v = v; this.w = w; this.h = h; }
    }

    private static final java.util.Map<String, Map> cache = new java.util.LinkedHashMap<String, Map>(16, 0.75f, true) {
        protected boolean removeEldestEntry(java.util.Map.Entry<String, Map> e) { return size() > 16; }
    };

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "layers");
        d.mkdirs();
        return d;
    }

    /** Keeps a map (w x h, 0..1) and returns its name. */
    static String put(Context c, float[] v, int w, int h) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) Math.round(Math.max(0, Math.min(1, v[i])) * 255);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(b);
        String id = Long.toHexString(crc.getValue()) + Integer.toHexString(java.util.Arrays.hashCode(b)) + "_" + w + "x" + h;
        float[] q = new float[v.length];
        for (int i = 0; i < q.length; i++) q[i] = (b[i] & 255) / 255f; // as it will read back
        synchronized (cache) { cache.put(id, new Map(q, w, h)); }
        File f = new File(dir(c), id + ".bin");
        if (!f.exists()) try {
            File tmp = new File(dir(c), id + ".tmp");
            DataOutputStream o = new DataOutputStream(new DeflaterOutputStream(new FileOutputStream(tmp)));
            try { o.writeInt(w); o.writeInt(h); o.write(b); } finally { o.close(); }
            if (!tmp.renameTo(f)) tmp.delete();
        } catch (Exception e) {
            android.util.Log.w("AlphaLink", "layer map", e);
        }
        return id;
    }

    /** A kept map, or null if it's gone. Reads the file the first time (quick: a few hundred KB). */
    static Map get(Context c, String id) {
        if (id == null) return null;
        synchronized (cache) { Map m = cache.get(id); if (m != null) return m; }
        File f = new File(dir(c), id + ".bin");
        if (!f.exists()) return null;
        try {
            DataInputStream in = new DataInputStream(new InflaterInputStream(new FileInputStream(f)));
            try {
                int w = in.readInt(), h = in.readInt();
                if (w <= 0 || h <= 0 || w * h > 8000000) return null;
                byte[] b = new byte[w * h];
                in.readFully(b);
                float[] v = new float[b.length];
                for (int i = 0; i < v.length; i++) v[i] = (b[i] & 255) / 255f;
                Map m = new Map(v, w, h);
                synchronized (cache) { cache.put(id, m); }
                return m;
            } finally { in.close(); }
        } catch (Exception e) {
            android.util.Log.w("AlphaLink", "layer map " + id, e);
            return null;
        }
    }

    /**
     * Removes kept maps no edit points at any more. used: every stored value that may name one
     * (edits and their history); a map is kept if its name appears in any.
     */
    static void sweep(Context c, Iterable<String> used) {
        File[] fs = dir(c).listFiles();
        if (fs == null || fs.length == 0) return;
        StringBuilder all = new StringBuilder();
        for (String s : used) if (s != null && s.contains("\"ref\"")) all.append(s).append('\n');
        String text = all.toString();
        long now = System.currentTimeMillis();
        for (File f : fs) {
            String n = f.getName();
            if (now - f.lastModified() < 24L * 3600 * 1000) continue; // an editor may have it open, not saved yet
            String id = n.endsWith(".bin") ? n.substring(0, n.length() - 4) : n.endsWith(".tmp") ? null : n;
            if (id == null || !text.contains(id)) f.delete();
        }
    }
}
