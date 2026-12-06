package com.instanttransfer.phone;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Develops a Sony ARW into full-resolution pixels, in plain Java (no Android types, so it can be
 * tested on a desktop JVM).
 *
 * Colour and tone come from the camera's own embedded preview; the fine detail the preview is too
 * small to hold comes from the real sensor data. The result looks like the camera's JPEG, there is
 * no colour matrix to get wrong, and nothing is invented: added detail is interpolated from actual
 * RAW samples.
 *
 * Decoding follows dcraw's sony_arw2_load_raw (cRAW: 11-bit base values, 7-bit deltas,
 * 11-to-14-bit tone curve from tag 0x7010). Uncompressed 12/14-bit ARW is handled too.
 */
public final class RawDeveloper {
    /** Receives finished rows of 0xAARRGGBB pixels, top to bottom. */
    public interface RowSink {
        void begin(int width, int height);
        void rows(int y, int count, int[] argb, int width);
    }

    /** Decodes a JPEG into ARGB pixels; size goes into wh[0], wh[1]. */
    public interface JpegDecoder {
        int[] decode(byte[] jpeg, int[] wh);
    }

    public static class RawException extends Exception {
        public RawException(String m) { super(m); }
    }

    private static final int TAG_WIDTH = 0x0100, TAG_HEIGHT = 0x0101, TAG_BPS = 0x0102, TAG_COMPRESSION = 0x0103;
    private static final int TAG_STRIP_OFFSETS = 0x0111, TAG_STRIP_BYTES = 0x0117, TAG_SUBIFDS = 0x014A;
    private static final int TAG_JPEG_OFFSET = 0x0201, TAG_JPEG_LENGTH = 0x0202;
    private static final int TAG_CFA = 0x828E, TAG_TONE_CURVE = 0x7010, TAG_BLACK = 0x7310, TAG_WB = 0x7313;
    private static final int TAG_WHITE = 0xC61D, TAG_CROP_ORIGIN = 0xC61F, TAG_CROP_SIZE = 0xC620;

    // ---------------------------------------------------------------- TIFF

    private static class Ifd {
        final java.util.Map<Integer, long[]> tags = new java.util.HashMap<Integer, long[]>();

        long get(int tag, long def) {
            long[] v = tags.get(tag);
            return v == null || v.length == 0 ? def : v[0];
        }
    }

    private static int typeSize(int type) {
        switch (type) {
            case 1: case 2: case 6: case 7: return 1;
            case 3: case 8: return 2;
            case 4: case 9: case 11: return 4;
            case 5: case 10: case 12: return 8;
            default: return 1;
        }
    }

    private static long[] values(ByteBuffer b, int type, int count, int at) {
        int n = Math.min(count, 64);
        long[] out = new long[n];
        for (int i = 0; i < n; i++) {
            switch (type) {
                case 3: out[i] = b.getShort(at + 2 * i) & 0xFFFF; break;
                case 8: out[i] = b.getShort(at + 2 * i); break;
                case 4: out[i] = b.getInt(at + 4 * i) & 0xFFFFFFFFL; break;
                case 9: out[i] = b.getInt(at + 4 * i); break;
                case 5: case 10: {
                    long num = b.getInt(at + 8 * i) & 0xFFFFFFFFL, den = b.getInt(at + 8 * i + 4) & 0xFFFFFFFFL;
                    out[i] = den == 0 ? 0 : num / den;
                    break;
                }
                default: out[i] = b.get(at + i) & 0xFF;
            }
        }
        return out;
    }

    /** Reads every IFD reachable from the header: the main chain plus SubIFDs. */
    private static List<Ifd> readIfds(ByteBuffer b) throws RawException {
        if (b.limit() < 8) throw new RawException("File too short");
        int order = b.getShort(0);
        if (order == 0x4949) b.order(ByteOrder.LITTLE_ENDIAN);
        else if (order == 0x4D4D) b.order(ByteOrder.BIG_ENDIAN);
        else throw new RawException("Not a TIFF/ARW file");
        List<Ifd> out = new ArrayList<Ifd>();
        List<Long> todo = new ArrayList<Long>();
        todo.add(b.getInt(4) & 0xFFFFFFFFL);
        java.util.Set<Long> seen = new java.util.HashSet<Long>();
        while (!todo.isEmpty() && out.size() < 32) {
            long off = todo.remove(0);
            if (off <= 0 || off + 2 > b.limit() || !seen.add(off)) continue;
            int n = b.getShort((int) off) & 0xFFFF;
            if (n == 0 || n > 1000 || off + 2 + 12L * n + 4 > b.limit()) continue;
            Ifd ifd = new Ifd();
            for (int i = 0; i < n; i++) {
                int e = (int) off + 2 + 12 * i;
                int tag = b.getShort(e) & 0xFFFF, type = b.getShort(e + 2) & 0xFFFF;
                int count = b.getInt(e + 4);
                if (count <= 0) continue;
                int bytes = typeSize(type) * count;
                int at = bytes <= 4 ? e + 8 : b.getInt(e + 8);
                if (at < 0 || at + Math.min(bytes, 64 * 8) > b.limit()) continue;
                ifd.tags.put(tag, values(b, type, count, at));
            }
            out.add(ifd);
            long[] subs = ifd.tags.get(TAG_SUBIFDS);
            if (subs != null) for (long s : subs) todo.add(s);
            long next = b.getInt((int) off + 2 + 12 * n) & 0xFFFFFFFFL;
            if (next != 0) todo.add(next);
        }
        return out;
    }

    /** Largest embedded JPEG (the ~1616 px preview), or null. */
    public static byte[] largestPreview(ByteBuffer b) throws RawException {
        byte[] best = null;
        for (Ifd ifd : readIfds(b)) {
            long off = ifd.get(TAG_JPEG_OFFSET, 0), len = ifd.get(TAG_JPEG_LENGTH, 0);
            if (off <= 0 || len < 1024 || off + len > b.limit()) continue;
            if ((b.get((int) off) & 0xFF) != 0xFF || (b.get((int) off + 1) & 0xFF) != 0xD8) continue;
            if (best == null || len > best.length) {
                best = new byte[(int) len];
                ByteBuffer d = b.duplicate();
                d.position((int) off);
                d.get(best);
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- develop

    /** The sensor data as the camera recorded it, with what a DNG needs to describe it. */
    static final class RawData {
        short[] px;
        int rawW, rawH, black, white, x0, y0, w, h;
        int[] cfa;
        long[] exifIfd; // {offset} of the ARW's Exif IFD, or null
    }

    /** Decodes the sensor data only (no colour): same values LibRaw gets, plus crop and layout. */
    static RawData decodeRaw(ByteBuffer file) throws RawException {
        List<Ifd> ifds = readIfds(file);
        Ifd raw = null;
        for (Ifd i : ifds) {
            long c = i.get(TAG_COMPRESSION, 0), wd = i.get(TAG_WIDTH, 0);
            if ((c == 1 || c == 32767) && wd > 1000 && i.get(TAG_STRIP_OFFSETS, 0) > 0)
                if (raw == null || i.get(TAG_STRIP_BYTES, 0) > raw.get(TAG_STRIP_BYTES, 0)) raw = i;
        }
        if (raw == null) throw new RawException("No RAW image data found in this file");
        RawData d = new RawData();
        d.rawW = (int) raw.get(TAG_WIDTH, 0);
        d.rawH = (int) raw.get(TAG_HEIGHT, 0);
        int offset = (int) raw.get(TAG_STRIP_OFFSETS, 0);
        long bytes = raw.get(TAG_STRIP_BYTES, 0);
        int bps = (int) raw.get(TAG_BPS, 12);
        boolean craw = raw.get(TAG_COMPRESSION, 0) == 32767 && bytes == (long) d.rawW * d.rawH;
        if (!craw && bytes < (long) d.rawW * d.rawH * 2)
            throw new RawException("This RAW variant isn't supported (" + bps + "-bit, " + bytes + " bytes)");
        d.px = new short[d.rawW * d.rawH];
        if (craw) decodeCraw(file, offset, d.rawW, d.rawH, toneCurve(raw.tags.get(TAG_TONE_CURVE)), d.px);
        else decodePlain(file, offset, d.rawW, d.rawH, bps, d.px);
        long[] blackTag = raw.tags.get(TAG_BLACK);
        d.black = blackTag != null ? (int) ((blackTag[0] + blackTag[blackTag.length - 1]) / 2) : (craw ? 512 : (128 << Math.max(0, bps - 12)));
        d.white = (int) raw.get(TAG_WHITE, craw ? 16383 : (1 << bps) - 1);
        d.x0 = 0; d.y0 = 0; d.w = d.rawW; d.h = d.rawH;
        if (d.rawW == 6048) d.w = d.rawW - 24; // dcraw's crop for this sensor: the last 24 columns are not image
        d.cfa = new int[] { 0, 1, 1, 2 };
        long[] cfaTag = raw.tags.get(TAG_CFA);
        if (cfaTag != null && cfaTag.length == 4) for (int i = 0; i < 4; i++) d.cfa[i] = (int) cfaTag[i];
        // shot in 16:9 or 1:1: crop to the band the camera's own preview shows
        byte[] prev = largestPreview(file);
        int[] pwh = prev == null ? null : jpegSize(prev);
        if (pwh != null && pwh[0] > 0 && pwh[1] > 0) {
            float ra = (float) d.w / d.h, pa = (float) pwh[0] / pwh[1];
            if (pa > ra * 1.01f) { int nh = Math.round(d.w / pa) & ~1; d.y0 += ((d.h - nh) / 2) & ~1; d.h = nh; }
            else if (pa < ra * 0.99f) { int nw = Math.round(d.h * pa) & ~1; d.x0 += ((d.w - nw) / 2) & ~1; d.w = nw; }
        }
        for (Ifd i : ifds) {
            long e = i.get(0x8769, 0);
            if (e > 0) { d.exifIfd = new long[] { e }; break; }
        }
        return d;
    }

    /** Width and height from a JPEG's frame header, without decoding it. */
    static int[] jpegSize(byte[] j) {
        int i = 2;
        while (i + 9 < j.length) {
            if ((j[i] & 0xFF) != 0xFF) return null;
            int m = j[i + 1] & 0xFF, len = ((j[i + 2] & 0xFF) << 8) | (j[i + 3] & 0xFF);
            if (m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC)
                return new int[] { ((j[i + 7] & 0xFF) << 8) | (j[i + 8] & 0xFF), ((j[i + 5] & 0xFF) << 8) | (j[i + 6] & 0xFF) };
            i += 2 + len;
        }
        return null;
    }

    public static void develop(ByteBuffer file, JpegDecoder jpeg, RowSink sink) throws RawException {
        List<Ifd> ifds = readIfds(file);
        Ifd raw = null;
        for (Ifd i : ifds) {
            long c = i.get(TAG_COMPRESSION, 0), w = i.get(TAG_WIDTH, 0);
            if ((c == 1 || c == 32767) && w > 1000 && i.get(TAG_STRIP_OFFSETS, 0) > 0)
                if (raw == null || i.get(TAG_STRIP_BYTES, 0) > raw.get(TAG_STRIP_BYTES, 0)) raw = i;
        }
        if (raw == null) throw new RawException("No RAW image data found in this file");

        int rawW = (int) raw.get(TAG_WIDTH, 0), rawH = (int) raw.get(TAG_HEIGHT, 0);
        int offset = (int) raw.get(TAG_STRIP_OFFSETS, 0);
        long bytes = raw.get(TAG_STRIP_BYTES, 0);
        int bps = (int) raw.get(TAG_BPS, 12);
        boolean craw = raw.get(TAG_COMPRESSION, 0) == 32767 && bytes == (long) rawW * rawH;
        boolean plain16 = !craw && bytes >= (long) rawW * rawH * 2;
        if (!craw && !plain16)
            throw new RawException("This RAW variant isn't supported (" + bps + "-bit, " + bytes + " bytes)");

        // values land in a 14-bit-like range (dcraw's 12-bit output before its final >> 2)
        int[] curve = toneCurve(raw.tags.get(TAG_TONE_CURVE));
        short[] px = new short[rawW * rawH];
        if (craw) decodeCraw(file, offset, rawW, rawH, curve, px);
        else decodePlain(file, offset, rawW, rawH, bps, px);

        long[] blackTag = raw.tags.get(TAG_BLACK);
        int black = blackTag != null ? (int) ((blackTag[0] + blackTag[blackTag.length - 1]) / 2) : (craw ? 512 : (128 << Math.max(0, bps - 12)));
        if (!craw && bps == 12 && blackTag == null) black = 128;
        int white = (int) raw.get(TAG_WHITE, craw ? 16383 : (1 << bps) - 1);

        // crop: DefaultCrop tags when present, else dcraw's rule for 6048-wide Sony sensors
        long[] co = raw.tags.get(TAG_CROP_ORIGIN), cs = raw.tags.get(TAG_CROP_SIZE);
        int x0 = 0, y0 = 0, w = rawW, h = rawH;
        if (co != null && cs != null && co.length >= 2 && cs.length >= 2) {
            x0 = (int) co[0]; y0 = (int) co[1]; w = (int) cs[0]; h = (int) cs[1];
        } else if (rawW == 6048) {
            w = rawW - 24;
        }
        x0 = Math.max(0, Math.min(x0, rawW - 2)); y0 = Math.max(0, Math.min(y0, rawH - 2));
        w = Math.min(w, rawW - x0); h = Math.min(h, rawH - y0);

        // Bayer layout: CFAPattern2 when present, else RGGB (0=R 1=G 2=B)
        int[] cfa = { 0, 1, 1, 2 };
        long[] cfaTag = raw.tags.get(TAG_CFA);
        if (cfaTag != null && cfaTag.length == 4) for (int i = 0; i < 4; i++) cfa[i] = (int) cfaTag[i];

        // camera preview: colour, tone and white balance reference
        byte[] prevJpeg = largestPreview(file);
        if (prevJpeg == null) throw new RawException("No preview in this RAW to take colour from");
        int[] pwh = new int[2];
        int[] prev = jpeg.decode(prevJpeg, pwh);
        if (prev == null) throw new RawException("Couldn't read the RAW's preview");
        int pw = pwh[0], ph = pwh[1];

        // The camera stores the whole sensor even when shooting 16:9 (or 1:1): the preview then
        // shows only a centred band. Develop just that band, so preview and RAW line up.
        float rawAspect = (float) w / h, prevAspect = (float) pw / ph;
        if (prevAspect > rawAspect * 1.01f) {
            int nh = Math.round(w / prevAspect) & ~1;
            y0 += ((h - nh) / 2) & ~1;
            h = nh;
        } else if (prevAspect < rawAspect * 0.99f) {
            int nw = Math.round(h * prevAspect) & ~1;
            x0 += ((w - nw) / 2) & ~1;
            w = nw;
        }

        long[] wbTag = raw.tags.get(TAG_WB);
        if (wbTag == null) wbTag = SonyRaw.whiteBalance(file); // as shot, from Sony's encrypted block
        float[] gains = whiteBalance(wbTag, px, rawW, x0, y0, w, h, cfa, black, white, prev, pw, ph);
        // The camera corrects lens distortion in its preview but not in the RAW: measure the
        // difference on this very photo, then sample the preview where each RAW pixel really is.
        Lens lens = register(lowLuma(px, rawW, x0, y0, w, h, cfa, black, white, gains, pw, ph, Lens.NONE), prev, pw, ph);
        float[] low = lowLuma(px, rawW, x0, y0, w, h, cfa, black, white, gains, pw, ph, lens);
        render(px, rawW, x0, y0, w, h, cfa, black, white, gains, low, prev, pw, ph, lens, sink);
    }

    static int[] toneCurve(long[] tag) {
        int[] curve = new int[0x10000];
        for (int i = 0; i < curve.length; i++) curve[i] = i;
        long[] t = tag != null && tag.length == 4 ? tag : new long[] { 8000, 10400, 12900, 14100 };
        int[] sc = { 0, 0, 0, 0, 0, 4095 };
        for (int c = 0; c < 4; c++) sc[c + 1] = (int) (t[c] >> 2 & 0xfff);
        for (int i = 0; i < 5; i++)
            for (int j = sc[i] + 1; j <= sc[i + 1]; j++)
                curve[j] = curve[j - 1] + (1 << i);
        return curve;
    }

    /** Port of dcraw's sony_arw2_load_raw, without the final >> 2. */
    static void decodeCraw(ByteBuffer b, int offset, int rawW, int rawH, int[] curve, short[] out) {
        ByteBuffer d = b.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int[] pix = new int[16];
        int lim = d.limit();
        for (int row = 0; row < rawH; row++) {
            int base = offset + row * rawW;
            int dp = base;
            for (int col = 0; col < rawW - 30; dp += 16) {
                int val = d.getInt(dp);
                int max = 0x7ff & val, min = 0x7ff & val >>> 11;
                int imax = 0x0f & val >>> 22, imin = 0x0f & val >>> 26;
                int sh = 0;
                while (sh < 4 && (0x80 << sh) <= max - min) sh++;
                int bit = 30;
                for (int i = 0; i < 16; i++) {
                    if (i == imax) pix[i] = max;
                    else if (i == imin) pix[i] = min;
                    else {
                        int at = dp + (bit >> 3);
                        int two = (d.get(at) & 0xFF) | (at + 1 < lim ? (d.get(at + 1) & 0xFF) << 8 : 0);
                        int v = ((two >> (bit & 7) & 0x7f) << sh) + min;
                        pix[i] = v > 0x7ff ? 0x7ff : v;
                        bit += 7;
                    }
                }
                int rowBase = row * rawW;
                for (int i = 0; i < 16; i++, col += 2)
                    out[rowBase + col] = (short) curve[pix[i] << 1];
                col -= (col & 1) != 0 ? 1 : 31;
            }
        }
    }

    static void decodePlain(ByteBuffer b, int offset, int rawW, int rawH, int bps, short[] out) {
        ByteBuffer d = b.duplicate().order(b.order());
        int n = rawW * rawH;
        for (int i = 0; i < n; i++)
            out[i] = (short) (d.getShort(offset + 2 * i) & 0xFFFF);
    }

    private static int color(int[] cfa, int r, int c) {
        return cfa[((r & 1) << 1) | (c & 1)];
    }

    /** As-shot white balance from tag 0x7313 when readable, else matched to the camera preview. */
    private static float[] whiteBalance(long[] tag, short[] px, int stride, int x0, int y0, int w, int h, int[] cfa,
                                        int black, int white, int[] prev, int pw, int ph) {
        if (tag != null && tag.length == 4 && tag[1] > 0 && tag[0] > 0 && tag[3] > 0) {
            float g = (tag[1] + tag[2]) / 2f;
            return new float[] { tag[0] / g, 1f, tag[3] / g };
        }
        // Average each colour over unclipped samples, and the preview's linearised channels.
        double[] sum = new double[3];
        long[] cnt = new long[3];
        for (int y = 0; y < h; y += 8)
            for (int x = 0; x < w; x += 8)
                for (int dy = 0; dy < 2; dy++)
                    for (int dx = 0; dx < 2; dx++) {
                        int r = y0 + y + dy, c = x0 + x + dx;
                        int v = (px[r * stride + c] & 0xFFFF);
                        if (v >= white - 64) continue;
                        int k = color(cfa, r, c);
                        sum[k] += Math.max(0, v - black);
                        cnt[k]++;
                    }
        double[] p = new double[3];
        for (int i = 0; i < prev.length; i += 3) {
            int c = prev[i];
            p[0] += lin((c >> 16) & 0xFF);
            p[1] += lin((c >> 8) & 0xFF);
            p[2] += lin(c & 0xFF);
        }
        double rr = sum[0] / Math.max(1, cnt[0]), gg = sum[1] / Math.max(1, cnt[1]), bb = sum[2] / Math.max(1, cnt[2]);
        if (rr <= 0 || gg <= 0 || bb <= 0 || p[1] <= 0) return new float[] { 2f, 1f, 1.6f };
        return new float[] { (float) ((p[0] / p[1]) / (rr / gg)), 1f, (float) ((p[2] / p[1]) / (bb / gg)) };
    }

    private static double lin(int v8) {
        double v = v8 / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** Linear RAW luminance (white-balanced, 0..~1) at one Bayer quad. */
    private static float quadLuma(short[] px, int stride, int r, int c, int[] cfa, int black, float range, float[] g) {
        float s0 = 0, s1 = 0, s2 = 0;
        int n1 = 0;
        for (int dy = 0; dy < 2; dy++)
            for (int dx = 0; dx < 2; dx++) {
                int k = color(cfa, r + dy, c + dx);
                float v = ((px[(r + dy) * stride + c + dx] & 0xFFFF) - black) / range;
                if (k == 0) s0 = v; else if (k == 2) s2 = v; else { s1 += v; n1++; }
            }
        return 0.25f * g[0] * s0 + 0.5f * (n1 > 0 ? s1 / n1 : 0) + 0.25f * g[2] * s2;
    }

    /**
     * RAW luminance averaged over each preview pixel's footprint: what the preview "sees" at its
     * own resolution. The ratio of full-resolution RAW luminance to this is the detail the preview lost.
     */
    private static float[] lowLuma(short[] px, int stride, int x0, int y0, int w, int h, int[] cfa, int black, int white,
                                   float[] g, int pw, int ph, Lens lens) {
        float range = white - black;
        float[] sum = new float[pw * ph];
        int[] cnt = new int[pw * ph];
        float[] m = new float[2];
        for (int y = 0; y + 1 < h; y += 2) {
            float v = (y + 1f) * ph / h;
            for (int x = 0; x + 1 < w; x += 2) {
                lens.map((x + 1f) * pw / w, v, m);
                int qx = (int) m[0], py = (int) m[1];
                if (qx < 0 || py < 0 || qx >= pw || py >= ph) continue;
                sum[py * pw + qx] += quadLuma(px, stride, y0 + y, x0 + x, cfa, black, range, g);
                cnt[py * pw + qx]++;
            }
        }
        for (int i = 0; i < sum.length; i++) sum[i] = cnt[i] > 0 ? sum[i] / cnt[i] : -1;
        // preview pixels no RAW sample fell into (the stretched edges): borrow from a neighbour
        for (int pass = 0; pass < 4; pass++)
            for (int i = 0; i < sum.length; i++)
                if (sum[i] < 0) {
                    int x = i % pw, y = i / pw;
                    float t = 0; int n = 0;
                    if (x > 0 && sum[i - 1] >= 0) { t += sum[i - 1]; n++; }
                    if (x + 1 < pw && sum[i + 1] >= 0) { t += sum[i + 1]; n++; }
                    if (y > 0 && sum[i - pw] >= 0) { t += sum[i - pw]; n++; }
                    if (y + 1 < ph && sum[i + pw] >= 0) { t += sum[i + pw]; n++; }
                    if (n > 0) sum[i] = t / n;
                }
        for (int i = 0; i < sum.length; i++) if (sum[i] < 0) sum[i] = 0;
        return sum;
    }

    /**
     * Where a RAW position (in preview pixel units) shows up in the preview: a radial model
     * preview = raw + shift + (raw - centre) * (a r^2 + b r^4), r relative to the half diagonal.
     */
    static final class Lens {
        static final Lens NONE = new Lens(1, 1, 0, 0, 0, 0);
        final float cx, cy, sx, sy, a, b, inv;
        Lens(int pw, int ph, float sx, float sy, float a, float b) {
            cx = pw / 2f; cy = ph / 2f; this.sx = sx; this.sy = sy; this.a = a; this.b = b;
            inv = 1f / (cx * cx + cy * cy);
        }
        void map(float u, float v, float[] out) {
            if (this == NONE) { out[0] = u; out[1] = v; return; }
            float dx = u - cx, dy = v - cy, r2 = (dx * dx + dy * dy) * inv, k = a * r2 + b * r2 * r2;
            out[0] = u + sx + dx * k;
            out[1] = v + sy + dy * k;
        }
    }

    /**
     * Fits the Lens model by matching patches of the preview against the RAW seen at preview
     * resolution, on a 9 x 5 grid: coarse search at half size, then refined at full size.
     */
    static Lens register(float[] rawLow, int[] prev, int pw, int ph) {
        float[] P = new float[pw * ph], Q = new float[pw * ph];
        for (int i = 0; i < P.length; i++) {
            int c = prev[i];
            P[i] = (0.299f * (c >> 16 & 0xFF) + 0.587f * (c >> 8 & 0xFF) + 0.114f * (c & 0xFF)) / 255f;
            Q[i] = (float) Math.sqrt(Math.max(0, rawLow[i])); // roughly perceptual, like the preview
        }
        int hw = pw / 2, hh = ph / 2;
        float[] P2 = half(P, pw, ph), Q2 = half(Q, pw, ph);
        final int GX = 9, GY = 5, CP = 20, CS = 14, FP = 36, FS = 3;
        double[][] ata = new double[4][4];
        double[] atb = new double[4];
        int used = 0;
        float cx = pw / 2f, cy = ph / 2f, inv = 1f / (cx * cx + cy * cy);
        for (int gy = 0; gy < GY; gy++)
            for (int gx = 0; gx < GX; gx++) {
                int marginX = CP + CS + 2, marginY = CP + CS + 2;
                int x2 = marginX + (hw - 2 * marginX) * gx / (GX - 1), y2 = marginY + (hh - 2 * marginY) * gy / (GY - 1);
                float[] best = match(P2, Q2, hw, hh, x2, y2, CP, 0, 0, CS);
                if (best == null) continue;
                int fx = x2 * 2, fy = y2 * 2;
                float[] fine = match(P, Q, pw, ph, fx, fy, FP, (int) best[1] * 2, (int) best[2] * 2, FS);
                if (fine == null || fine[0] > 0.5f || fine[3] < 0.03f) continue; // poor match or flat patch
                // preview content at (fx,fy) sits in the RAW at (fx+dx, fy+dy): raw -> preview moves by -d
                float rx = fx + fine[1], ry = fy + fine[2];
                float dx = rx - cx, dy = ry - cy, r2 = (dx * dx + dy * dy) * inv;
                double[][] rows = { { 1, 0, dx * r2, dx * r2 * r2 }, { 0, 1, dy * r2, dy * r2 * r2 } };
                double[] t = { -fine[1], -fine[2] };
                for (int k = 0; k < 2; k++)
                    for (int i = 0; i < 4; i++) {
                        atb[i] += rows[k][i] * t[k];
                        for (int j = 0; j < 4; j++) ata[i][j] += rows[k][i] * rows[k][j];
                    }
                used++;
            }
        if (used < 8) return Lens.NONE;
        double[] p = solve(ata, atb);
        if (p == null || Math.abs(p[2]) > 0.3 || Math.abs(p[3]) > 0.3 || Math.abs(p[0]) > 20 || Math.abs(p[1]) > 20)
            return Lens.NONE;
        return new Lens(pw, ph, (float) p[0], (float) p[1], (float) p[2], (float) p[3]);
    }

    private static float[] half(float[] a, int w, int h) {
        int hw = w / 2, hh = h / 2;
        float[] o = new float[hw * hh];
        for (int y = 0; y < hh; y++)
            for (int x = 0; x < hw; x++) {
                int i = 2 * y * w + 2 * x;
                o[y * hw + x] = 0.25f * (a[i] + a[i + 1] + a[i + w] + a[i + w + 1]);
            }
        return o;
    }

    /** Best offset of a's patch around (x,y) inside b: {error, dx, dy, patch contrast}, or null. */
    private static float[] match(float[] a, float[] b, int w, int h, int x, int y, int r, int ox, int oy, int s) {
        if (x - r < 0 || y - r < 0 || x + r >= w || y + r >= h) return null;
        int n = (2 * r + 1) * (2 * r + 1);
        float ma = 0, va = 0;
        for (int yy = -r; yy <= r; yy++) for (int xx = -r; xx <= r; xx++) ma += a[(y + yy) * w + x + xx];
        ma /= n;
        for (int yy = -r; yy <= r; yy++) for (int xx = -r; xx <= r; xx++) { float d = a[(y + yy) * w + x + xx] - ma; va += d * d; }
        float sa = (float) Math.sqrt(va / n);
        if (sa < 1e-4f) return null;
        float bestE = Float.MAX_VALUE; int bx = 0, by = 0;
        for (int dy = oy - s; dy <= oy + s; dy++)
            for (int dx = ox - s; dx <= ox + s; dx++) {
                int cx = x + dx, cy = y + dy;
                if (cx - r < 0 || cy - r < 0 || cx + r >= w || cy + r >= h) continue;
                float mb = 0, vb = 0, cov = 0;
                for (int yy = -r; yy <= r; yy++) for (int xx = -r; xx <= r; xx++) mb += b[(cy + yy) * w + cx + xx];
                mb /= n;
                for (int yy = -r; yy <= r; yy++)
                    for (int xx = -r; xx <= r; xx++) {
                        float db = b[(cy + yy) * w + cx + xx] - mb, da = a[(y + yy) * w + x + xx] - ma;
                        vb += db * db; cov += da * db;
                    }
                if (vb < 1e-8f) continue;
                float e = 2f - 2f * cov / (float) Math.sqrt(va * vb); // squared distance of standardised patches
                if (e < bestE) { bestE = e; bx = dx; by = dy; }
            }
        return bestE == Float.MAX_VALUE ? null : new float[] { bestE, bx, by, sa };
    }

    private static double[] solve(double[][] m, double[] v) {
        int n = v.length;
        double[][] a = new double[n][n + 1];
        for (int i = 0; i < n; i++) { System.arraycopy(m[i], 0, a[i], 0, n); a[i][n] = v[i]; }
        for (int c = 0; c < n; c++) {
            int p = c;
            for (int r = c + 1; r < n; r++) if (Math.abs(a[r][c]) > Math.abs(a[p][c])) p = r;
            double[] t = a[c]; a[c] = a[p]; a[p] = t;
            if (Math.abs(a[c][c]) < 1e-12) return null;
            for (int r = 0; r < n; r++) {
                if (r == c) continue;
                double f = a[r][c] / a[c][c];
                for (int k = c; k <= n; k++) a[r][k] -= f * a[c][k];
            }
        }
        double[] x = new double[n];
        for (int i = 0; i < n; i++) x[i] = a[i][n] / a[i][i];
        return x;
    }

    private static final float[] TO_LINEAR = new float[256];
    private static final int[] TO_SRGB = new int[4097];
    static {
        for (int i = 0; i < 256; i++) TO_LINEAR[i] = (float) lin(i);
        for (int i = 0; i <= 4096; i++) {
            double v = i / 4096.0;
            double s = v <= 0.0031308 ? v * 12.92 : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
            TO_SRGB[i] = (int) Math.round(Math.max(0, Math.min(1, s)) * 255);
        }
    }

    /**
     * Full-resolution output = camera preview (colour and tone) x RAW detail ratio, in linear light.
     * Where the preview already holds all the detail the ratio is 1 and its colours pass through
     * untouched; where the preview was too coarse, the RAW's real samples add the missing detail.
     */
    private static void render(short[] px, int stride, int x0, int y0, int w, int h, int[] cfa, int black, int white,
                               float[] g, float[] low, int[] prev, int pw, int ph, Lens lens, RowSink sink) {
        sink.begin(w, h);
        float range = white - black;
        final int CHUNK = 32;
        int[] out = new int[CHUNK * w];
        float[] s = new float[3];
        int[] n = new int[3];
        float sx = (float) pw / w, sy = (float) ph / h;
        float[] m = new float[2];
        final float EPS = 0.0005f; // small: real scenes put foliage and shadows well below 1% of white
        for (int y = 0; y < h; y += CHUNK) {
            int rows = Math.min(CHUNK, h - y);
            for (int ry = 0; ry < rows; ry++) {
                int r = y0 + y + ry;
                float v = (y + ry + 0.5f) * sy;
                for (int x = 0; x < w; x++) {
                    lens.map((x + 0.5f) * sx, v, m);
                    float fy = m[1] - 0.5f;
                    int py0 = Math.max(0, Math.min(ph - 1, (int) Math.floor(fy))), py1 = Math.min(ph - 1, py0 + 1);
                    float ay = Math.max(0, Math.min(1, fy - py0));
                    int c = x0 + x;
                    s[0] = s[1] = s[2] = 0;
                    n[0] = n[1] = n[2] = 0;
                    int self = color(cfa, r, c);
                    for (int dy = -1; dy <= 1; dy++) {
                        int rr = r + dy;
                        if (rr < y0 || rr >= y0 + h) continue;
                        for (int dx = -1; dx <= 1; dx++) {
                            int cc = c + dx;
                            if (cc < x0 || cc >= x0 + w) continue;
                            int k = color(cfa, rr, cc);
                            if (k == self && (dx != 0 || dy != 0)) continue; // own colour: the sample itself
                            s[k] += (px[rr * stride + cc] & 0xFFFF);
                            n[k]++;
                        }
                    }
                    float R = n[0] > 0 ? (s[0] / n[0] - black) / range : 0;
                    float G = n[1] > 0 ? (s[1] / n[1] - black) / range : 0;
                    float B = n[2] > 0 ? (s[2] / n[2] - black) / range : 0;
                    float l = 0.25f * g[0] * R + 0.5f * G + 0.25f * g[2] * B;

                    float fx = m[0] - 0.5f;
                    int px0 = Math.max(0, Math.min(pw - 1, (int) Math.floor(fx))), px1 = Math.min(pw - 1, px0 + 1);
                    float ax = Math.max(0, Math.min(1, fx - px0));
                    int i00 = py0 * pw + px0, i01 = py0 * pw + px1, i10 = py1 * pw + px0, i11 = py1 * pw + px1;
                    float lo = (low[i00] * (1 - ax) + low[i01] * ax) * (1 - ay) + (low[i10] * (1 - ax) + low[i11] * ax) * ay;
                    float ratio = (Math.max(0, l) + EPS) / (Math.max(0, lo) + EPS);
                    if (ratio > 6f) ratio = 6f; else if (ratio < 0.15f) ratio = 0.15f;

                    int p00 = prev[i00], p01 = prev[i01], p10 = prev[i10], p11 = prev[i11];
                    float lr = linMix(p00 >> 16 & 0xFF, p01 >> 16 & 0xFF, p10 >> 16 & 0xFF, p11 >> 16 & 0xFF, ax, ay) * ratio;
                    float lg = linMix(p00 >> 8 & 0xFF, p01 >> 8 & 0xFF, p10 >> 8 & 0xFF, p11 >> 8 & 0xFF, ax, ay) * ratio;
                    float lb = linMix(p00 & 0xFF, p01 & 0xFF, p10 & 0xFF, p11 & 0xFF, ax, ay) * ratio;
                    out[ry * w + x] = 0xFF000000 | srgb(lr) << 16 | srgb(lg) << 8 | srgb(lb);
                }
            }
            sink.rows(y, rows, out, w);
        }
    }

    private static float linMix(int a, int b, int c, int d, float ax, float ay) {
        return (TO_LINEAR[a] * (1 - ax) + TO_LINEAR[b] * ax) * (1 - ay) + (TO_LINEAR[c] * (1 - ax) + TO_LINEAR[d] * ax) * ay;
    }

    private static int srgb(float v) {
        int i = (int) (v * 4096f);
        return TO_SRGB[i < 0 ? 0 : i > 4096 ? 4096 : i];
    }

    private static float mix(int a, int b, int c, int d, float ax, float ay) {
        return (a * (1 - ax) + b * ax) * (1 - ay) + (c * (1 - ax) + d * ax) * ay;
    }

    private static int clamp(float v) {
        return v <= 0 ? 0 : v >= 255 ? 255 : (int) (v + 0.5f);
    }

    // ---------------------------------------------------------------- full range, for the editor

    /** A RAW developed to linear light (sRGB primaries), with highlights above 1 kept. */
    static final class LinearImage {
        int width, height;
        java.nio.ShortBuffer full;            // RGBA half floats, row by row, top first
        boolean lensCorrected;
        android.graphics.Bitmap preview, blur; // RGBA_F16 copies: about 2400 px and about 96 px
        float[] previewRgb, blurRgb;           // the same before they become bitmaps
        int pw, ph, bw, bh;

        /** Makes the two small copies into bitmaps for the GPU. */
        void makeBitmaps() {
            preview = f16(previewRgb, pw, ph, 1);
            blur = f16(blurRgb, bw, bh, 1);
            previewRgb = blurRgb = null;
        }
    }

    public interface Progress { void at(int percent); }

    private static final float[] XYZ_RGB = { 0.412453f, 0.357580f, 0.180423f, 0.212671f, 0.715160f, 0.072169f, 0.019334f, 0.119193f, 0.950227f };

    /**
     * Demosaics the sensor data (bilinear), applies the white balance the camera chose and the
     * camera's colour matrix (as in dcraw), and keeps linear values. Unlike develop(), nothing is
     * taken from the JPG preview, so the highlights the JPG clipped are still there.
     */
    static LinearImage developLinear(ByteBuffer file, int[] colorMatrix, Progress progress) throws RawException {
        List<Ifd> ifds = readIfds(file);
        Ifd raw = null;
        for (Ifd i : ifds) {
            long c = i.get(TAG_COMPRESSION, 0), w = i.get(TAG_WIDTH, 0);
            if ((c == 1 || c == 32767) && w > 1000 && i.get(TAG_STRIP_OFFSETS, 0) > 0)
                if (raw == null || i.get(TAG_STRIP_BYTES, 0) > raw.get(TAG_STRIP_BYTES, 0)) raw = i;
        }
        if (raw == null) throw new RawException("No RAW image data found in this file");
        int rawW = (int) raw.get(TAG_WIDTH, 0), rawH = (int) raw.get(TAG_HEIGHT, 0);
        int offset = (int) raw.get(TAG_STRIP_OFFSETS, 0);
        long bytes = raw.get(TAG_STRIP_BYTES, 0);
        int bps = (int) raw.get(TAG_BPS, 12);
        boolean craw = raw.get(TAG_COMPRESSION, 0) == 32767 && bytes == (long) rawW * rawH;
        boolean plain16 = !craw && bytes >= (long) rawW * rawH * 2;
        if (!craw && !plain16) throw new RawException("This RAW variant isn't supported");
        int[] curve = toneCurve(raw.tags.get(TAG_TONE_CURVE));
        short[] px = new short[rawW * rawH];
        if (craw) decodeCraw(file, offset, rawW, rawH, curve, px);
        else decodePlain(file, offset, rawW, rawH, bps, px);
        long[] blackTag = raw.tags.get(TAG_BLACK);
        int black = blackTag != null ? (int) ((blackTag[0] + blackTag[blackTag.length - 1]) / 2) : (craw ? 512 : (128 << Math.max(0, bps - 12)));
        if (!craw && bps == 12 && blackTag == null) black = 128;
        int white = (int) raw.get(TAG_WHITE, craw ? 16383 : (1 << bps) - 1);
        long[] co = raw.tags.get(TAG_CROP_ORIGIN), cs = raw.tags.get(TAG_CROP_SIZE);
        int x0 = 0, y0 = 0, w = rawW, h = rawH;
        if (co != null && cs != null && co.length >= 2 && cs.length >= 2) { x0 = (int) co[0]; y0 = (int) co[1]; w = (int) cs[0]; h = (int) cs[1]; }
        else if (rawW == 6048) w = rawW - 24;
        x0 = Math.max(0, Math.min(x0, rawW - 2)) & ~1; y0 = Math.max(0, Math.min(y0, rawH - 2)) & ~1;
        w = Math.min(w, rawW - x0) & ~1; h = Math.min(h, rawH - y0) & ~1;
        float rmax = (float) Math.hypot(w / 2.0, h / 2.0); // the lens tables cover the whole frame
        // shot in 16:9 or 1:1: the camera's preview shows only a band of the sensor, so keep that band
        byte[] prev = largestPreview(file);
        int[] pwh = prev == null ? null : jpegSize(prev);
        if (pwh != null) {
            float rawAspect = (float) w / h, prevAspect = (float) pwh[0] / pwh[1];
            if (prevAspect > rawAspect * 1.01f) { int nh = Math.round(w / prevAspect) & ~1; y0 += ((h - nh) / 2) & ~1; h = nh; }
            else if (prevAspect < rawAspect * 0.99f) { int nw = Math.round(h * prevAspect) & ~1; x0 += ((w - nw) / 2) & ~1; w = nw; }
        }
        int[] cfa = { 0, 1, 1, 2 };
        long[] cfaTag = raw.tags.get(TAG_CFA);
        if (cfaTag != null && cfaTag.length == 4) for (int i = 0; i < 4; i++) cfa[i] = (int) cfaTag[i];
        long[] wbTag = raw.tags.get(TAG_WB);
        if (wbTag == null) wbTag = SonyRaw.whiteBalance(file);
        float mr = 2f, mb = 1.5f;
        if (wbTag != null && wbTag.length >= 4) {
            float gg = (wbTag[1] + wbTag[2]) / 2f;
            if (gg > 0) { mr = wbTag[0] / gg; mb = wbTag[3] / gg; }
        }
        // camera to sRGB: inverse of (camera from XYZ) x (XYZ from sRGB), rows normalised
        float[] camRgb = new float[9];
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 3; c++) {
                float v = 0;
                for (int k = 0; k < 3; k++) v += colorMatrix[r * 3 + k] / 10000f * XYZ_RGB[k * 3 + c];
                camRgb[r * 3 + c] = v;
            }
        for (int r = 0; r < 3; r++) {
            float sum = camRgb[r * 3] + camRgb[r * 3 + 1] + camRgb[r * 3 + 2];
            for (int c = 0; c < 3; c++) camRgb[r * 3 + c] /= sum;
        }
        float[] m = invert3(camRgb);
        float range = white - black;
        int pf = Math.max(1, (int) Math.ceil(Math.max(w, h) / 2400.0));
        int pw = w / pf, ph = h / pf;
        float[] pacc = new float[pw * ph * 3];
        LinearImage out = new LinearImage();
        out.width = w;
        out.height = h;
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocateDirect(w * h * 8).order(java.nio.ByteOrder.nativeOrder());
        java.nio.ShortBuffer sb = bb.asShortBuffer();
        float[] s = new float[3];
        int[] n = new int[3];
        int lastPct = -1;
        for (int y = 0; y < h; y++) {
            int r = y0 + y;
            for (int x = 0; x < w; x++) {
                int c = x0 + x;
                s[0] = s[1] = s[2] = 0;
                n[0] = n[1] = n[2] = 0;
                int self = color(cfa, r, c);
                for (int dy = -1; dy <= 1; dy++) {
                    int rr = r + dy;
                    if (rr < y0 || rr >= y0 + h) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int cc = c + dx;
                        if (cc < x0 || cc >= x0 + w) continue;
                        int k = color(cfa, rr, cc);
                        if (k == self && (dx != 0 || dy != 0)) continue;
                        s[k] += (px[rr * rawW + cc] & 0xFFFF);
                        n[k]++;
                    }
                }
                // to 0..1 of the sensor, white balance, then clip where the sensor clipped
                float R = n[0] > 0 ? Math.max(0, (s[0] / n[0] - black) / range) * mr : 0;
                float G = n[1] > 0 ? Math.max(0, (s[1] / n[1] - black) / range) : 0;
                float B = n[2] > 0 ? Math.max(0, (s[2] / n[2] - black) / range) * mb : 0;
                R = Math.min(R, 1f); G = Math.min(G, 1f); B = Math.min(B, 1f);
                float oR = Math.max(0, m[0] * R + m[1] * G + m[2] * B);
                float oG = Math.max(0, m[3] * R + m[4] * G + m[5] * B);
                float oB = Math.max(0, m[6] * R + m[7] * G + m[8] * B);
                sb.put(half(oR)); sb.put(half(oG)); sb.put(half(oB)); sb.put((short) 0x3C00);
                int pxi = x / pf, pyi = y / pf;
                if (pxi < pw && pyi < ph) {
                    int q = (pyi * pw + pxi) * 3;
                    pacc[q] += oR; pacc[q + 1] += oG; pacc[q + 2] += oB;
                }
            }
            int pct = (y + 1) * 100 / h;
            if (progress != null && pct / 5 != lastPct / 5) { lastPct = pct; progress.at(pct); }
        }
        sb.position(0);
        out.full = sb;
        float norm = 1f / (pf * pf);
        for (int i = 0; i < pacc.length; i++) pacc[i] *= norm;
        // the camera's own lens correction, from the file (Settings > Editing)
        LensFix lens = Hub.store != null && Hub.store.opt("lensFix")
                ? LensFix.of(raw.tags.get(0x7037), raw.tags.get(0x7035), raw.tags.get(0x7032)) : null;
        if (lens != null) {
            lens.apply(sb, w, h, rmax);
            pacc = lens.apply(pacc, pw, ph, rmax / pf);
            out.lensCorrected = true;
        }
        out.previewRgb = pacc;
        out.pw = pw;
        out.ph = ph;
        // a tiny copy for clarity's local contrast
        int bf = Math.max(1, Math.max(pw, ph) / 96), bw = Math.max(1, pw / bf), bh = Math.max(1, ph / bf);
        float[] bacc = new float[bw * bh * 3];
        for (int y = 0; y < bh * bf; y++)
            for (int x = 0; x < bw * bf; x++) {
                int q = (y * pw + x) * 3, t = ((y / bf) * bw + x / bf) * 3;
                bacc[t] += pacc[q]; bacc[t + 1] += pacc[q + 1]; bacc[t + 2] += pacc[q + 2];
            }
        float bn = 1f / (bf * bf);
        for (int i = 0; i < bacc.length; i++) bacc[i] *= bn;
        out.blurRgb = bacc;
        out.bw = bw;
        out.bh = bh;
        return out;
    }

    private static android.graphics.Bitmap f16(float[] rgb, int w, int h, float k) {
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocateDirect(w * h * 8).order(java.nio.ByteOrder.nativeOrder());
        java.nio.ShortBuffer sb = bb.asShortBuffer();
        for (int i = 0; i < w * h; i++) {
            sb.put(half(rgb[i * 3] * k)); sb.put(half(rgb[i * 3 + 1] * k)); sb.put(half(rgb[i * 3 + 2] * k)); sb.put((short) 0x3C00);
        }
        bb.position(0);
        // tagged as linear light, so measuring it (getPixels gives sRGB) sees what the editor shows
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.RGBA_F16, true,
                android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.LINEAR_EXTENDED_SRGB));
        b.copyPixelsFromBuffer(bb);
        return b;
    }

    /** float to half-float bits (non-negative values; enough for linear light up to 65504). */
    static short half(float f) {
        if (!(f > 0)) return 0;
        int bits = Float.floatToRawIntBits(f);
        int exp = ((bits >> 23) & 0xFF) - 127 + 15, mant = bits & 0x7FFFFF;
        if (exp <= 0) {
            if (exp < -10) return 0;
            mant = (mant | 0x800000) >> (1 - exp);
            return (short) ((mant + 0x1000) >> 13);
        }
        if (exp >= 31) return (short) 0x7BFF;
        int hbits = (exp << 10) | (mant >> 13);
        if ((mant & 0x1000) != 0) hbits++; // round
        return (short) hbits;
    }

    static float[] invert3(float[] a) {
        float det = a[0] * (a[4] * a[8] - a[5] * a[7]) - a[1] * (a[3] * a[8] - a[5] * a[6]) + a[2] * (a[3] * a[7] - a[4] * a[6]);
        float k = 1f / det;
        return new float[] {
                (a[4] * a[8] - a[5] * a[7]) * k, (a[2] * a[7] - a[1] * a[8]) * k, (a[1] * a[5] - a[2] * a[4]) * k,
                (a[5] * a[6] - a[3] * a[8]) * k, (a[0] * a[8] - a[2] * a[6]) * k, (a[2] * a[3] - a[0] * a[5]) * k,
                (a[3] * a[7] - a[4] * a[6]) * k, (a[1] * a[6] - a[0] * a[7]) * k, (a[0] * a[4] - a[1] * a[3]) * k };
    }
}
