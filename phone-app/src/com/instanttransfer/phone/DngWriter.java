package com.instanttransfer.phone;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Writes a DNG with exactly the sensor values from the ARW: nothing is re-encoded or rounded.
 * Adds what editors need: the a5100's colour matrix, Sony's as-shot white balance, the crop the
 * camera used (16:9 or 3:2), orientation, and the shot's Exif (date, exposure, lens).
 */
final class DngWriter {
    /** XYZ to camera, D65 (Adobe's matrix for the ILCE-5100, as in dcraw and LibRaw), x10000. */
    private static final int[] COLOR_MATRIX = { 5991, -1456, -455, -4764, 12135, 2980, -707, 1425, 6701 };

    private static final class Tag {
        final int tag, type, count;
        final byte[] data;

        Tag(int tag, int type, int count, byte[] data) {
            this.tag = tag; this.type = type; this.count = count; this.data = data;
        }
    }

    private DngWriter() {}

    static void write(ByteBuffer arw, RawDeveloper.RawData d, long[] wb, String model, OutputStream os) throws IOException {
        write(arw, d, wb, model, 0, os);
    }

    /** turnDeg: extra clockwise turn the user gave the shot in AlphaLink (0, 90, 180, 270). */
    static void write(ByteBuffer arw, RawDeveloper.RawData d, long[] wb, String model, int turnDeg, OutputStream os) throws IOException {
        ByteBuffer a = arw.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int outW = Math.min(d.rawW, d.x0 + d.w); // drop the columns past the image area (never in the crop)
        int outH = d.rawH;

        List<Tag> ifd0 = new ArrayList<Tag>();
        ifd0.add(longs(254, 0));
        ifd0.add(longs(256, outW));
        ifd0.add(longs(257, outH));
        ifd0.add(shorts(258, 16));
        ifd0.add(shorts(259, 1));
        ifd0.add(shorts(262, 32803)); // CFA
        ifd0.add(ascii(271, "Sony"));
        ifd0.add(ascii(272, model));
        ifd0.add(longs(273, 0)); // strip offset: filled in below
        ifd0.add(shorts(274, turned(orientation(a), turnDeg)));
        ifd0.add(shorts(277, 1));
        ifd0.add(longs(278, outH));
        ifd0.add(longs(279, outW * outH * 2));
        ifd0.add(shorts(284, 1));
        ifd0.add(ascii(305, "AlphaLink"));
        ifd0.add(shorts(33421, 2, 2));
        ifd0.add(new Tag(33422, 1, 4, new byte[] { (byte) d.cfa[0], (byte) d.cfa[1], (byte) d.cfa[2], (byte) d.cfa[3] }));
        ifd0.add(new Tag(50706, 1, 4, new byte[] { 1, 4, 0, 0 }));
        ifd0.add(new Tag(50707, 1, 4, new byte[] { 1, 1, 0, 0 }));
        ifd0.add(ascii(50708, "Sony " + model));
        ifd0.add(longs(50714, d.black));
        ifd0.add(longs(50717, d.white));
        ifd0.add(longs(50719, d.x0, d.y0));
        ifd0.add(longs(50720, d.w, d.h));
        int[] cm = new int[18];
        for (int i = 0; i < 9; i++) { cm[2 * i] = COLOR_MATRIX[i]; cm[2 * i + 1] = 10000; }
        ifd0.add(rationals(50721, 10, cm));
        if (wb != null && wb[0] > 0 && wb[3] > 0) {
            double g = (wb[1] + wb[2]) / 2.0;
            ifd0.add(rationals(50728, 5, new int[] {
                    (int) Math.round(g / wb[0] * 1e6), 1000000, 1000000, 1000000, (int) Math.round(g / wb[3] * 1e6), 1000000 }));
        }
        ifd0.add(shorts(50778, 21)); // D65

        List<Tag> exif = exifOf(a, d.exifIfd == null ? -1 : (int) d.exifIfd[0]);
        if (!exif.isEmpty()) ifd0.add(longs(34665, 0)); // Exif IFD offset: filled in below

        // layout: header | IFD0 | its data | Exif IFD | its data | pixels
        sort(ifd0);
        sort(exif);
        int ifd0At = 8;
        int ifd0Data = ifd0At + 2 + 12 * ifd0.size() + 4;
        int exifAt = align(ifd0Data + outOfLine(ifd0));
        int exifData = exifAt + 2 + 12 * exif.size() + 4;
        int pixelsAt = align(exif.isEmpty() ? exifAt : exifData + outOfLine(exif));
        set(ifd0, 273, pixelsAt);
        if (!exif.isEmpty()) set(ifd0, 34665, exifAt);

        ByteBuffer h = ByteBuffer.allocate(pixelsAt).order(ByteOrder.LITTLE_ENDIAN);
        h.put((byte) 'I').put((byte) 'I').putShort((short) 42).putInt(ifd0At);
        putIfd(h, ifd0At, ifd0Data, ifd0);
        if (!exif.isEmpty()) putIfd(h, exifAt, exifData, exif);

        OutputStream out = new BufferedOutputStream(os, 1 << 20);
        out.write(h.array());
        byte[] row = new byte[outW * 2];
        for (int y = 0; y < outH; y++) {
            int base = y * d.rawW;
            for (int x = 0; x < outW; x++) {
                int v = d.px[base + x];
                row[2 * x] = (byte) v;
                row[2 * x + 1] = (byte) (v >> 8);
            }
            out.write(row);
        }
        out.flush();
    }

    /** The ARW's own Exif entries (date, exposure, ISO, lens...), minus the maker note and pointers. */
    private static List<Tag> exifOf(ByteBuffer a, int at) {
        List<Tag> out = new ArrayList<Tag>();
        if (at <= 0 || at + 2 > a.limit()) return out;
        int n = a.getShort(at) & 0xFFFF;
        for (int i = 0; i < n && i < 200; i++) {
            int e = at + 2 + 12 * i;
            int tag = a.getShort(e) & 0xFFFF, type = a.getShort(e + 2) & 0xFFFF, count = a.getInt(e + 4);
            if (tag == 0x927C || tag == 0xA005 || tag == 0x8825 || tag == 0xEA1C || tag == 0xC4A5) continue;
            int size = typeSize(type) * count;
            if (size <= 0 || size > 65536) continue;
            int src = size <= 4 ? e + 8 : a.getInt(e + 8);
            if (src < 0 || src + size > a.limit()) continue;
            byte[] data = new byte[size];
            for (int k = 0; k < size; k++) data[k] = a.get(src + k);
            out.add(new Tag(tag, type, count, data));
        }
        return out;
    }

    /** EXIF orientation after an extra clockwise turn. */
    static int turned(int orientation, int turnDeg) {
        int deg = (orientation == 6 ? 90 : orientation == 3 ? 180 : orientation == 8 ? 270 : 0) + turnDeg;
        deg %= 360;
        return deg == 90 ? 6 : deg == 180 ? 3 : deg == 270 ? 8 : 1;
    }

    private static int orientation(ByteBuffer a) {
        int ifd = a.getInt(4), n = a.getShort(ifd) & 0xFFFF;
        for (int i = 0; i < n; i++) {
            int e = ifd + 2 + 12 * i;
            if ((a.getShort(e) & 0xFFFF) == 274) return a.getShort(e + 8) & 0xFFFF;
        }
        return 1;
    }

    // ---------------------------------------------------------------- TIFF plumbing

    private static int typeSize(int type) {
        switch (type) {
            case 3: case 8: return 2;
            case 4: case 9: case 11: return 4;
            case 5: case 10: case 12: return 8;
            default: return 1;
        }
    }

    private static Tag shorts(int tag, int... v) {
        ByteBuffer b = ByteBuffer.allocate(2 * v.length).order(ByteOrder.LITTLE_ENDIAN);
        for (int x : v) b.putShort((short) x);
        return new Tag(tag, 3, v.length, b.array());
    }

    private static Tag longs(int tag, int... v) {
        ByteBuffer b = ByteBuffer.allocate(4 * v.length).order(ByteOrder.LITTLE_ENDIAN);
        for (int x : v) b.putInt(x);
        return new Tag(tag, 4, v.length, b.array());
    }

    private static Tag rationals(int tag, int type, int[] numDen) {
        ByteBuffer b = ByteBuffer.allocate(4 * numDen.length).order(ByteOrder.LITTLE_ENDIAN);
        for (int x : numDen) b.putInt(x);
        return new Tag(tag, type, numDen.length / 2, b.array());
    }

    private static Tag ascii(int tag, String s) {
        byte[] t = (s + "\0").getBytes(java.nio.charset.Charset.forName("US-ASCII"));
        return new Tag(tag, 2, t.length, t);
    }

    private static void set(List<Tag> l, int tag, int value) {
        for (int i = 0; i < l.size(); i++)
            if (l.get(i).tag == tag) l.set(i, longs(tag, value));
    }

    private static void sort(List<Tag> l) {
        Collections.sort(l, new Comparator<Tag>() {
            public int compare(Tag x, Tag y) { return x.tag - y.tag; }
        });
    }

    private static int outOfLine(List<Tag> l) {
        int n = 0;
        for (Tag t : l) if (t.data.length > 4) n += align(t.data.length);
        return n;
    }

    private static int align(int v) {
        return (v + 1) & ~1;
    }

    private static void putIfd(ByteBuffer h, int at, int dataAt, List<Tag> tags) {
        h.position(at);
        h.putShort((short) tags.size());
        int d = dataAt;
        for (Tag t : tags) {
            h.putShort((short) t.tag).putShort((short) t.type).putInt(t.count);
            if (t.data.length <= 4) {
                byte[] four = new byte[4];
                System.arraycopy(t.data, 0, four, 0, t.data.length);
                h.put(four);
            } else {
                h.putInt(d);
                int here = h.position();
                h.position(d);
                h.put(t.data);
                h.position(here);
                d += align(t.data.length);
            }
        }
        h.putInt(0); // no next IFD
    }
}
