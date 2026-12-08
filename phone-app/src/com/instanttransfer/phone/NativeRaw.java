package com.instanttransfer.phone;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * Phone RAWs (DNG) developed by LibRaw (native/alphalink_raw.cpp): demosaiced, white balanced and
 * in sRGB primaries, in linear light with the highlights kept, plus the lens shading the phone
 * stored in the file. The result is a LinearImage, like the camera's ARW, so the editor works on
 * it the same way.
 */
final class NativeRaw {
    private NativeRaw() {}

    /** Above this many pixels a picture is developed at half size (a 50 MP phone RAW: 12.5 MP). */
    static final int MAX_PIXELS = 26_000_000;

    private static Boolean loaded;

    static synchronized boolean available() {
        if (loaded == null) {
            try {
                System.loadLibrary("alphalink_raw");
                loaded = true;
            } catch (Throwable t) {
                loaded = false;
            }
        }
        return loaded;
    }

    private static native int[] info(ByteBuffer file, int maxPixels);

    private static native float[] develop(ByteBuffer file, ByteBuffer out, boolean half, String[] why);

    /** Develops the RAW in file (a direct or mapped buffer). */
    static RawDeveloper.LinearImage developLinear(ByteBuffer file) throws RawDeveloper.RawException {
        if (!available()) throw new RawDeveloper.RawException("the RAW reader can't run on this phone");
        if (!file.isDirect()) {
            ByteBuffer d = ByteBuffer.allocateDirect(file.remaining());
            d.put(file.duplicate());
            d.flip();
            file = d;
        }
        int[] in = info(file, MAX_PIXELS);
        if (in == null) throw new RawDeveloper.RawException("this kind of DNG isn't supported");
        int w = in[0], h = in[1];
        ByteBuffer out = ByteBuffer.allocateDirect(w * h * 8).order(ByteOrder.nativeOrder());
        String[] why = new String[1];
        float[] r = develop(file, out, in[2] == 1, why);
        if (r == null) throw new RawDeveloper.RawException(why[0] != null && why[0].toLowerCase(java.util.Locale.US).contains("memory")
                ? "not enough memory" : "this kind of DNG isn't supported");
        ShortBuffer sb = out.asShortBuffer();
        RawDeveloper.LinearImage img = new RawDeveloper.LinearImage();
        img.width = w;
        img.height = h;
        img.full = sb;
        // the editor's copy (about 2400 px) and the tiny one for clarity, by averaging
        int pf = Math.max(1, (int) Math.ceil(Math.max(w, h) / 2400.0)), pw = w / pf, ph = h / pf;
        float[] t = halfTable();
        float[] pacc = new float[pw * ph * 3];
        short[] row = new short[w * 4];
        for (int y = 0; y < ph * pf; y++) {
            sb.position(y * w * 4);
            sb.get(row);
            int q0 = (y / pf) * pw * 3;
            for (int x = 0; x < pw * pf; x++) {
                int q = q0 + (x / pf) * 3, i = x * 4;
                pacc[q] += t[row[i] & 0xFFFF];
                pacc[q + 1] += t[row[i + 1] & 0xFFFF];
                pacc[q + 2] += t[row[i + 2] & 0xFFFF];
            }
        }
        sb.position(0);
        float norm = 1f / (pf * pf);
        for (int i = 0; i < pacc.length; i++) pacc[i] *= norm;
        img.previewRgb = pacc;
        img.pw = pw;
        img.ph = ph;
        int bf = Math.max(1, Math.max(pw, ph) / 96), bw = Math.max(1, pw / bf), bh = Math.max(1, ph / bf);
        float[] bacc = new float[bw * bh * 3];
        for (int y = 0; y < bh * bf; y++)
            for (int x = 0; x < bw * bf; x++) {
                int q = (y * pw + x) * 3, k = ((y / bf) * bw + x / bf) * 3;
                bacc[k] += pacc[q]; bacc[k + 1] += pacc[q + 1]; bacc[k + 2] += pacc[q + 2];
            }
        float bn = 1f / (bf * bf);
        for (int i = 0; i < bacc.length; i++) bacc[i] *= bn;
        img.blurRgb = bacc;
        img.bw = bw;
        img.bh = bh;
        img.lensCorrected = r[1] > 0;
        return img;
    }

    private static float[] table;

    /** Half-float bits to float, for every 16-bit value. */
    private static synchronized float[] halfTable() {
        if (table == null) {
            float[] t = new float[65536];
            for (int h = 0; h < 65536; h++) {
                int e = (h >> 10) & 31, m = h & 1023;
                float v = e == 0 ? m / 1024f / 16384f : e == 31 ? 65504f : (float) Math.scalb(1 + m / 1024f, e - 15);
                t[h] = (h & 0x8000) != 0 ? -v : v;
            }
            table = t;
        }
        return table;
    }
}
