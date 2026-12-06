package com.instanttransfer.phone;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds the JPEG previews embedded in a shot: in a Sony ARW (160x120 thumbnail, 1920x1080
 * preview), and in a JPG (EXIF thumbnail, plus the MPF preview after the main image). The phone
 * browses with these instead of downloading 5 to 25 MB per photo. (Phone copy of the camera's
 * reader: RAW-only shots on the phone show the ARW's own preview.)
 */
public final class EmbeddedJpeg {
    /**
     * Random access in 16 KB blocks. On the camera each read call crosses a slow FUSE layer, so
     * reading a header byte by byte costs hundreds of round trips; this makes it a handful.
     */
    static final class CachedFile {
        private static final int BLOCK = 16 * 1024;
        private final java.nio.channels.FileChannel ch; // phone: reads by position, from a file or a content descriptor
        private final Source src; // or from anywhere else: the camera on USB
        private final java.io.Closeable owner;
        private final long length;
        private final java.util.LinkedHashMap<Long, byte[]> blocks = new java.util.LinkedHashMap<Long, byte[]>(8, 0.75f, true) {
            protected boolean removeEldestEntry(java.util.Map.Entry<Long, byte[]> e) { return size() > 8; }
        };
        private long pos;

        CachedFile(File f) throws IOException {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            owner = in;
            ch = in.getChannel();
            src = null;
            length = ch.size();
        }

        /** Reads from a source of the given length (the camera on USB). */
        CachedFile(Source s, long len) {
            owner = null;
            ch = null;
            src = s;
            length = len;
        }

        /** An open channel (e.g. from a content descriptor); the caller closes it. */
        CachedFile(java.nio.channels.FileChannel c) throws IOException {
            owner = null;
            ch = c;
            src = null;
            length = c.size();
        }

        long length() { return length; }
        long getFilePointer() { return pos; }
        void seek(long p) { pos = p; }

        int read() throws IOException {
            if (pos >= length) return -1;
            long b = pos / BLOCK;
            byte[] blk = blocks.get(b);
            if (blk == null) {
                int n = (int) Math.min(BLOCK, length - b * BLOCK);
                blk = new byte[n];
                java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(blk);
                long at = b * BLOCK;
                if (src != null) { if (src.read(blk, at) < n) throw new IOException("EOF"); }
                else while (bb.hasRemaining()) { int k = ch.read(bb, at); if (k <= 0) throw new IOException("EOF"); at += k; }
                blocks.put(b, blk);
            }
            int i = (int) (pos - b * BLOCK);
            pos++;
            return i < blk.length ? blk[i] & 0xFF : -1;
        }

        void readFully(byte[] dst) throws IOException {
            for (int i = 0; i < dst.length; i++) {
                int v = read();
                if (v < 0) throw new IOException("EOF");
                dst[i] = (byte) v;
            }
        }

        void close() {
            if (owner != null) try { owner.close(); } catch (IOException ignored) {}
        }
    }

    /** Bytes by position from somewhere that isn't a file. */
    interface Source { int read(byte[] dst, long at) throws IOException; }

    /** Every embedded JPEG of a source, with its Exif orientation in orient[0]. */
    static List<Range> find(Source s, long length, int[] orient) {
        List<Range> out = new ArrayList<Range>();
        try {
            int o = scan(new CachedFile(s, length), out);
            if (orient != null) orient[0] = o;
        } catch (IOException e) {
            android.util.Log.w("AlphaLink", "embedded JPEG scan failed: " + e);
        }
        return out;
    }

    // Results per file (path, size, date): the grid asks for the same thumbnails again and again.
    private static final java.util.Map<String, List<Range>> CACHE = new java.util.HashMap<String, List<Range>>();
    private static final java.util.Map<String, Integer> ORIENT = new java.util.HashMap<String, Integer>();

    /** EXIF orientation of the shot (1 upright, 6 rotate 90 cw, 3 rotate 180, 8 rotate 270 cw). */
    public static int orientation(File f) {
        find(f);
        synchronized (CACHE) {
            Integer o = ORIENT.remove(f.getPath());
            return o == null ? 1 : o;
        }
    }
    public static class Range {
        public final long offset;
        public final int length;

        Range(long offset, int length) {
            this.offset = offset;
            this.length = length;
        }
    }

    private static final int TAG_JPEG_OFFSET = 0x0201;
    private static final int TAG_JPEG_LENGTH = 0x0202;
    private static final int TAG_SUB_IFDS = 0x014A;
    private static final int TAG_EXIF_IFD = 0x8769;

    private EmbeddedJpeg() {}

    /** Smallest embedded JPEG (thumbnail), or null. */
    public static Range smallest(File f) {
        List<Range> all = find(f);
        Range best = null;
        for (Range r : all)
            if (best == null || r.length < best.length)
                best = r;
        return best;
    }

    /** Largest embedded JPEG (preview), or null. */
    public static Range largest(File f) {
        List<Range> all = find(f);
        Range best = null;
        for (Range r : all)
            if (best == null || r.length > best.length)
                best = r;
        return best;
    }

    /**
     * The largest embedded JPEG of an open file (a content descriptor's channel), and its Exif
     * orientation in orient[0]. Null when there's none.
     */
    public static Range largest(java.nio.channels.FileChannel c, int[] orient) {
        List<Range> out = new ArrayList<Range>();
        try {
            int o = scan(new CachedFile(c), out);
            if (orient != null) orient[0] = o;
        } catch (IOException e) {
            android.util.Log.w("AlphaLink", "embedded JPEG scan failed: " + e);
        }
        Range best = null;
        for (Range r : out) if (best == null || r.length > best.length) best = r;
        return best;
    }

    /** Walks the file for embedded JPEGs into out; returns its orientation (1 if unknown). */
    private static int scan(CachedFile raf, List<Range> out) throws IOException {
        int b0 = raf.read(), b1 = raf.read();
        Walker w;
        if (b0 == 0xFF && b1 == 0xD8) {
            long[] seg = jpegSegments(raf);
            w = null;
            if (seg[0] >= 0) (w = new Walker(raf, seg[0], out)).run();
            if (seg[1] >= 0) mpfImages(raf, seg[1], out);
        } else {
            (w = new Walker(raf, 0, out)).run();
        }
        return w == null || w.orientation <= 0 ? 1 : w.orientation;
    }

    /** All embedded JPEGs found in a TIFF/ARW file or in a JPG's EXIF APP1 segment. */
    public static List<Range> find(File f) {
        String key = f.getPath(); // the phone reads through /proc/self/fd/N, reused between files: no cache
        List<Range> out = new ArrayList<Range>();
        CachedFile raf = null;
        try {
            raf = new CachedFile(f);
            int b0 = raf.read(), b1 = raf.read();
            Walker w = null;
            if (b0 == 0xFF && b1 == 0xD8) {
                long[] seg = jpegSegments(raf);
                if (seg[0] >= 0) (w = new Walker(raf, seg[0], out)).run();
                if (seg[1] >= 0) mpfImages(raf, seg[1], out);
            } else {
                (w = new Walker(raf, 0, out)).run();
            }
            if (w != null) synchronized (CACHE) { ORIENT.put(key, w.orientation); }
        } catch (IOException e) {
            android.util.Log.w("AlphaLink", "embedded JPEG scan failed: " + e);
        } finally {
            if (raf != null) raf.close();
        }
        return out;
    }

    /** File offsets of the TIFF headers inside a JPG's EXIF (APP1) and MPF (APP2) segments, -1 if absent. */
    private static long[] jpegSegments(CachedFile raf) throws IOException {
        long[] found = { -1, -1 };
        long pos = 2;
        for (int i = 0; i < 24; i++) {
            raf.seek(pos);
            if (raf.read() != 0xFF)
                break;
            int marker = raf.read();
            int len = (raf.read() << 8) | raf.read();
            if (marker == 0xDA || marker == 0xD9 || len < 2)
                break;
            byte[] hdr = new byte[4];
            if (len >= 6) raf.readFully(hdr);
            if (marker == 0xE1 && hdr[0] == 'E' && hdr[1] == 'x' && hdr[2] == 'i' && hdr[3] == 'f')
                found[0] = pos + 10;
            else if (marker == 0xE2 && hdr[0] == 'M' && hdr[1] == 'P' && hdr[2] == 'F' && hdr[3] == 0)
                found[1] = pos + 8;
            pos += 2 + len;
        }
        return found;
    }

    /**
     * Multi-Picture Format: Sony JPGs carry a 1920x1080 preview after the main image. The MP
     * index lists every image as {attributes, size, offset}; offsets count from the MPF header.
     */
    private static void mpfImages(CachedFile raf, long base, List<Range> out) throws IOException {
        raf.seek(base);
        int a = raf.read(), b = raf.read();
        boolean little;
        if (a == 'I' && b == 'I') little = true;
        else if (a == 'M' && b == 'M') little = false;
        else return;
        if (u16(raf, little) != 42) return;
        raf.seek(base + u32(raf, little));
        int count = u16(raf, little);
        if (count <= 0 || count > 64) return;
        long entries = -1, n = 0;
        for (int i = 0; i < count; i++) {
            int tag = u16(raf, little);
            u16(raf, little);
            long cnt = u32(raf, little), value = u32(raf, little);
            if (tag == 0xB002) { entries = value; n = cnt / 16; }
        }
        if (entries < 0 || n < 2 || n > 16) return;
        for (int k = 1; k < n; k++) { // entry 0 is the main image
            raf.seek(base + entries + 16 * k);
            u32(raf, little);
            long size = u32(raf, little), off = u32(raf, little);
            long at = base + off;
            if (off <= 0 || size < 100 || at + size > raf.length()) continue;
            raf.seek(at);
            if (raf.read() == 0xFF && raf.read() == 0xD8)
                out.add(new Range(at, (int) size));
        }
    }

    private static int u16(CachedFile raf, boolean little) throws IOException {
        int a = raf.read(), b = raf.read();
        if ((a | b) < 0) throw new IOException("EOF");
        return little ? (a | (b << 8)) : ((a << 8) | b);
    }

    private static long u32(CachedFile raf, boolean little) throws IOException {
        long a = u16(raf, little), b = u16(raf, little);
        return little ? (a | (b << 16)) : ((a << 16) | b);
    }

    private static class Walker {
        private final CachedFile raf;
        private final long base;
        private final List<Range> out;
        private boolean little;
        private int visited = 0;
        int orientation = 1;

        Walker(CachedFile raf, long base, List<Range> out) {
            this.raf = raf;
            this.base = base;
            this.out = out;
        }

        void run() throws IOException {
            raf.seek(base);
            int a = raf.read(), b = raf.read();
            if (a == 'I' && b == 'I') little = true;
            else if (a == 'M' && b == 'M') little = false;
            else return;
            if (u16() != 42)
                return;
            long ifd = u32();
            // IFD chain: IFD0 -> IFD1 -> ...
            while (ifd != 0 && visited < 16)
                ifd = readIfd(ifd, true);
        }

        /** Reads one IFD, returns the next-IFD offset (or 0). */
        private long readIfd(long offset, boolean followChain) throws IOException {
            visited++;
            long fileLen = raf.length();
            if (base + offset + 2 > fileLen)
                return 0;
            raf.seek(base + offset);
            int count = u16();
            if (count <= 0 || count > 512)
                return 0;
            long jpegOffset = -1, jpegLength = -1;
            List<Long> children = new ArrayList<Long>();
            for (int i = 0; i < count; i++) {
                int tag = u16();
                int type = u16();
                long n = u32();
                long value;
                if (type == 3 && n == 1) {
                    value = u16();
                    u16(); // padding
                } else {
                    value = u32();
                }
                if (tag == 0x0112 && visited == 1 && value >= 1 && value <= 8) orientation = (int) value; // IFD0 only
                if (tag == TAG_JPEG_OFFSET) jpegOffset = value;
                else if (tag == TAG_JPEG_LENGTH) jpegLength = value;
                else if (tag == TAG_EXIF_IFD) children.add(value);
                else if (tag == TAG_SUB_IFDS) {
                    if (n == 1) children.add(value);
                    else if (n <= 8) {
                        long here = raf.getFilePointer();
                        raf.seek(base + value);
                        for (int k = 0; k < n; k++) children.add(u32());
                        raf.seek(here);
                    }
                }
            }
            long next = followChain ? u32() : 0;

            if (jpegOffset > 0 && jpegLength > 100 && jpegLength < 64L * 1024 * 1024
                    && base + jpegOffset + jpegLength <= fileLen) {
                raf.seek(base + jpegOffset);
                if (raf.read() == 0xFF && raf.read() == 0xD8)
                    out.add(new Range(base + jpegOffset, (int) jpegLength));
            }
            for (Long c : children)
                if (visited < 16)
                    readIfd(c, false);
            return next;
        }

        private int u16() throws IOException {
            int a = raf.read(), b = raf.read();
            if ((a | b) < 0) throw new IOException("EOF");
            return little ? (a | (b << 8)) : ((a << 8) | b);
        }

        private long u32() throws IOException {
            long a = u16(), b = u16();
            return little ? (a | (b << 16)) : ((a << 16) | b);
        }
    }
}
