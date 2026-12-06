package com.instanttransfer.phone;

import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * HDR photos (Ultra HDR JPEG): a normal JPG plus a small gain map that tells HDR screens how much
 * brighter each part may go. Android 14+ writes it through Bitmap.setGainmap; every other viewer
 * just sees the normal JPG. The map lifts the bright parts of the picture up to two stops
 * (skies, lights, reflections); shadows and mid-tones stay as edited.
 */
final class UltraHdr {
    private UltraHdr() {}

    static final float MAX_RATIO = 4f; // two stops

    static boolean supported() {
        return android.os.Build.VERSION.SDK_INT >= 34;
    }

    /**
     * Rewrites the finished JPG at f (already carrying its Exif) as an Ultra HDR JPEG of the same
     * picture, keeping the Exif. Returns false and leaves f alone when it can't.
     */
    static boolean write(Bitmap picture, File f) { return write(picture, null, f); }

    /**
     * gain: a map made from the RAW (0 = as edited, 1 = MAX_RATIO brighter), or null to work one
     * out from the picture's bright parts.
     */
    static boolean write(Bitmap picture, Bitmap gain, File f) {
        if (!supported()) return false;
        try {
            Bitmap map = gain != null ? gain : gainMap(picture);
            Class<?> gm = Class.forName("android.graphics.Gainmap");
            Object g = gm.getConstructor(Bitmap.class).newInstance(map);
            gm.getMethod("setRatioMin", float.class, float.class, float.class).invoke(g, 1f, 1f, 1f);
            gm.getMethod("setRatioMax", float.class, float.class, float.class).invoke(g, MAX_RATIO, MAX_RATIO, MAX_RATIO);
            gm.getMethod("setGamma", float.class, float.class, float.class).invoke(g, 1f, 1f, 1f);
            gm.getMethod("setEpsilonSdr", float.class, float.class, float.class).invoke(g, 0f, 0f, 0f);
            gm.getMethod("setEpsilonHdr", float.class, float.class, float.class).invoke(g, 0f, 0f, 0f);
            gm.getMethod("setMinDisplayRatioForHdrTransition", float.class).invoke(g, 1f);
            gm.getMethod("setDisplayRatioForFullHdr", float.class).invoke(g, MAX_RATIO);
            Bitmap.class.getMethod("setGainmap", gm).invoke(picture, g);

            ByteArrayOutputStream hdr = new ByteArrayOutputStream();
            picture.compress(Bitmap.CompressFormat.JPEG, 95, hdr);
            Bitmap.class.getMethod("setGainmap", gm).invoke(picture, (Object) null);
            map.recycle();
            byte[] out = hdr.toByteArray();
            byte[] exif = exifSegment(read(f));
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
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** A quarter-size grey map: 0 keeps a pixel as it is, 1 lets it go MAX_RATIO times brighter. */
    private static Bitmap gainMap(Bitmap src) {
        int w = Math.max(1, src.getWidth() / 4), h = Math.max(1, src.getHeight() / 4);
        Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        if (small != src) small.recycle();
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            float y = (0.2126f * ((c >> 16) & 255) + 0.7152f * ((c >> 8) & 255) + 0.0722f * (c & 255)) / 255f;
            float t = Math.max(0f, Math.min(1f, (y - 0.55f) / 0.43f));
            int v = Math.round(t * t * (3 - 2 * t) * 255);
            px[i] = 0xFF000000 | v << 16 | v << 8 | v;
        }
        Bitmap map = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        map.setPixels(px, 0, w, 0, 0, w, h);
        return map;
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
