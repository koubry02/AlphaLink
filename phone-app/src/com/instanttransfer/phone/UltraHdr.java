package com.instanttransfer.phone;

import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * HDR photos (Ultra HDR JPEG): a normal JPG plus a small gain map that tells HDR screens how much
 * brighter each part may go. Android 14+ writes it through Bitmap.setGainmap; every other viewer
 * just sees the normal JPG. The map lifts the brightest parts of each picture up to two stops
 * (skies, lights, reflections, white walls); shadows, mid-tones and faces stay as edited.
 */
final class UltraHdr {
    private UltraHdr() {}

    static final float MAX_RATIO = 4f; // two stops, unless the edit asks for more or less

    /**
     * The edit's HDR settings, carried in the gain map's blue channel (every pixel the same) so
     * the map alone says how to write it, even later for a copy made larger: half-stops 1..6 in
     * the high four bits, reach 0..15 in the low four. 0 means the defaults.
     */
    static float code(float stops, float reach) {
        int st = Math.max(1, Math.min(6, Math.round(stops * 2))), r = Math.max(0, Math.min(15, Math.round(reach * 15)));
        return (st << 4 | r) / 255f;
    }

    static float stopsOf(int b) { return b == 0 ? 2f : ((b >> 4) & 15) / 2f; }
    static float reachOf(int b) { return b == 0 ? 0.5f : (b & 15) / 15f; }

    /** Where the glow starts and is full, for brightness 0..1 with the picture's own brightest at hi. */
    static float lowFor(float hi, float reach) {
        return Math.max(0.7f - 0.5f * reach, hi - (0.1f + 0.4f * reach));
    }

    static boolean supported() {
        return android.os.Build.VERSION.SDK_INT >= 34;
    }

    /**
     * Rewrites the finished JPG at f (already carrying its Exif) as an Ultra HDR JPEG of the same
     * picture, keeping the Exif. Returns false and leaves f alone when it can't.
     */
    static boolean write(Bitmap picture, File f) { return write(picture, null, f); }

    /**
     * gain: a map made from the RAW (0 = as edited, 1 = MAX_RATIO brighter), or null. Either way
     * the picture's own bright parts are added. The file is read back to check the phone finds
     * the gain map; when it doesn't, f goes back to the normal JPG and this returns false.
     */
    static boolean write(Bitmap picture, Bitmap gain, File f) {
        if (!supported()) return false;
        byte[] plain = null;
        try {
            plain = read(f);
            int b = gain == null ? 0 : gain.getPixel(0, 0) & 255;
            float stops = stopsOf(b), reach = reachOf(b), ratio = (float) Math.pow(2, stops);
            Bitmap map = gainMap(picture, gain, stops, reach);
            if (gain != null) gain.recycle();
            attach(picture, map, ratio);

            ByteArrayOutputStream hdr = new ByteArrayOutputStream();
            picture.compress(Bitmap.CompressFormat.JPEG, 95, hdr);
            Bitmap.class.getMethod("setGainmap", Class.forName("android.graphics.Gainmap")).invoke(picture, (Object) null);
            map.recycle();
            byte[] out = hdr.toByteArray();
            byte[] exif = exifSegment(plain);
            FileOutputStream o = new FileOutputStream(f);
            try {
                // the Exif goes right after the start marker; the gain map's offsets count from its
                // own header (MPF), so moving it along doesn't break them
                o.write(out, 0, 2);
                if (exif != null) o.write(exif);
                o.write(out, 2, out.length - 2);
            } finally {
                o.close();
            }
            if (!hasGainmap(f)) throw new Exception("the saved file has no gain map");
            return true;
        } catch (Throwable t) {
            android.util.Log.w("AlphaLink", "HDR photo: " + t);
            if (plain != null) try { // back to the normal JPG
                FileOutputStream o = new FileOutputStream(f);
                try { o.write(plain); } finally { o.close(); }
            } catch (Exception ignored) {}
            return false;
        }
    }

    static final float EPS = 1f / 64; // keeps near-black pixels from turning into noise

    /** Gives picture the gain map (Android 14+), up to ratio times brighter: how it's saved, and shown. */
    static void attach(Bitmap picture, Bitmap map, float ratio) throws Exception {
        Class<?> gm = Class.forName("android.graphics.Gainmap");
        Object g = gm.getConstructor(Bitmap.class).newInstance(map);
        gm.getMethod("setRatioMin", float.class, float.class, float.class).invoke(g, 1f, 1f, 1f);
        gm.getMethod("setRatioMax", float.class, float.class, float.class).invoke(g, ratio, ratio, ratio);
        gm.getMethod("setGamma", float.class, float.class, float.class).invoke(g, 1f, 1f, 1f);
        gm.getMethod("setEpsilonSdr", float.class, float.class, float.class).invoke(g, EPS, EPS, EPS);
        gm.getMethod("setEpsilonHdr", float.class, float.class, float.class).invoke(g, EPS, EPS, EPS);
        gm.getMethod("setMinDisplayRatioForHdrTransition", float.class).invoke(g, 1f);
        gm.getMethod("setDisplayRatioForFullHdr", float.class).invoke(g, ratio);
        Bitmap.class.getMethod("setGainmap", gm).invoke(picture, g);
    }

    /**
     * The edit as an HDR picture to show (Android 14+): sdr with its gain map from the editor's
     * gain pass (stops and reach in its first pixel), as write() would save it. Null if it can't.
     */
    static Bitmap forScreen(Bitmap sdr, Bitmap scene) {
        if (!supported()) return null;
        try {
            int b = scene == null ? 0 : scene.getPixel(0, 0) & 255;
            float stops = stopsOf(b), reach = reachOf(b);
            attach(sdr, gainMap(sdr, scene, stops, reach), (float) Math.pow(2, stops));
            return sdr;
        } catch (Throwable t) {
            android.util.Log.w("AlphaLink", "HDR preview: " + t);
            return null;
        }
    }

    /** Whether this screen can show HDR (Android 14+ tells): the editor then shows the glow itself. */
    static boolean hdrScreen(android.view.Display d) {
        if (d == null || android.os.Build.VERSION.SDK_INT < 34) return false;
        try { return (Boolean) d.getClass().getMethod("isHdrSdrRatioAvailable").invoke(d); } catch (Throwable t) { return false; }
    }

    /** How much brighter than white this screen can show now (1: not an HDR screen, or not now). */
    static float headroom(android.view.Display d) {
        if (d == null || android.os.Build.VERSION.SDK_INT < 34) return 1;
        try {
            if (!(Boolean) d.getClass().getMethod("isHdrSdrRatioAvailable").invoke(d)) return 1;
            return (Float) d.getClass().getMethod("getHdrSdrRatio").invoke(d);
        } catch (Throwable t) { return 1; }
    }

    /** Reads the file back as the gallery will, small: true when the phone finds the gain map. */
    private static boolean hasGainmap(File f) throws Exception {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inSampleSize = 16;
        Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
        if (b == null) return false;
        try { return (Boolean) Bitmap.class.getMethod("hasGainmap").invoke(b); } finally { b.recycle(); }
    }

    /**
     * A quarter-size grey map: 0 keeps a pixel as it is, 1 lets it go MAX_RATIO times brighter.
     * The brightest parts of this picture glow, whatever its exposure: the ramp runs over the top
     * 0.3 of brightness below its own highlights (never below 0.45, so mid-tones and skin stay put).
     * scene: the RAW's own map (light the edit rolled off), or null; the larger of the two wins.
     */
    static Bitmap gainMap(Bitmap src, Bitmap scene) { return gainMap(src, scene, 2, 0.5f); }

    /**
     * scene: the map made with the edit (red: the RAW's light the edit rolled off, as part of two
     * stops; green: the layers' glow, 128 none), or null. stops: how far the brightest may go;
     * reach: how far down the brightness the glow starts.
     */
    static Bitmap gainMap(Bitmap src, Bitmap scene, float stops, float reach) {
        int w = Math.max(1, src.getWidth() / 4), h = Math.max(1, src.getHeight() / 4);
        Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        if (small != src) small.recycle();
        int[] sc = null;
        if (scene != null) {
            Bitmap s2 = scene.getWidth() == w && scene.getHeight() == h ? scene : Bitmap.createScaledBitmap(scene, w, h, true);
            sc = new int[w * h];
            s2.getPixels(sc, 0, w, 0, 0, w, h);
            if (s2 != scene) s2.recycle();
        }
        ramp(px, sc, stops, reach);
        Bitmap map = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        map.setPixels(px, 0, w, 0, 0, w, h);
        return map;
    }

    /** The map's values, in place: px in (the picture), grey gain out. Plain Java, for tests. */
    static void ramp(int[] px, int[] scene) { ramp(px, scene, 2, 0.5f); }

    static void ramp(int[] px, int[] scene, float stops, float reach) {
        int[] hist = new int[256];
        float[] v = new float[px.length];
        for (int i = 0; i < px.length; i++) {
            int c = px[i], r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            // mostly brightness; a little of the brightest channel, so a deep blue sky or a sunset counts
            float y = (0.75f * (0.2126f * r + 0.7152f * g + 0.0722f * b) + 0.25f * Math.max(r, Math.max(g, b))) / 255f;
            v[i] = y;
            hist[Math.min(255, (int) (y * 255))]++;
        }
        int top = 255;
        for (int n = 0, stop = px.length / 200; top > 0; top--) if ((n += hist[top]) > stop) break; // 99.5th percentile
        float hi = Math.max(0.6f, top / 255f), lo = Math.min(hi - 0.05f, lowFor(hi, reach));
        for (int i = 0; i < px.length; i++) {
            float t = Math.max(0f, Math.min(1f, (v[i] - lo) / (hi - lo)));
            float gv = t * t * (3 - 2 * t);
            if (scene != null) {
                int sc = scene[i];
                gv = Math.max(gv, Math.min(1f, ((sc >> 16) & 255) / 255f * 2f / stops)); // the RAW's light: up to two stops of it
                gv += (((sc >> 8) & 255) - 128) / 127f; // a layer's glow, more or less
            }
            int g = Math.round(Math.max(0f, Math.min(1f, gv)) * 255);
            px[i] = 0xFF000000 | g << 16 | g << 8 | g;
        }
    }

    /** The APP1 Exif segment (marker included) of a JPG, or null. */
    private static byte[] exifSegment(byte[] j) {
        int i = 2;
        while (i + 4 < j.length && (j[i] & 0xFF) == 0xFF) {
            int m = j[i + 1] & 0xFF, len = ((j[i + 2] & 0xFF) << 8) | (j[i + 3] & 0xFF);
            if (m == 0xDA) break;
            if (m == 0xE1 && i + 10 < j.length && j[i + 4] == 'E' && j[i + 5] == 'x' && j[i + 6] == 'i' && j[i + 7] == 'f') {
                byte[] seg = new byte[len + 2];
                System.arraycopy(j, i, seg, 0, seg.length);
                return seg;
            }
            i += 2 + len;
        }
        return null;
    }

    private static byte[] read(File f) throws Exception {
        byte[] b = new byte[(int) f.length()];
        FileInputStream in = new FileInputStream(f);
        try {
            int n = 0;
            while (n < b.length) {
                int r = in.read(b, n, b.length - n);
                if (r < 0) break;
                n += r;
            }
        } finally {
            in.close();
        }
        return b;
    }
}
