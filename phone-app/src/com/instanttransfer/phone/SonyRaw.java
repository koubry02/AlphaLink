package com.instanttransfer.phone;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Sony keeps the as-shot white balance in an encrypted block (SR2Private). This decrypts it the
 * way dcraw and LibRaw do and returns the R, G, G, B levels (e.g. 2936, 1024, 1024, 1612).
 */
final class SonyRaw {
    private SonyRaw() {}

    /** As-shot white balance levels R, G, G, B, or null when the file has none. */
    static long[] whiteBalance(ByteBuffer file) {
        try {
            ByteBuffer b = file.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            if (b.get(0) != 'I' || b.get(1) != 'I') return null;
            int ifd0 = b.getInt(4);
            int priv = (int) entry(b, ifd0, 0xC634);   // DNGPrivateData: offset of the SR2Private IFD
            if (priv <= 0) return null;
            int off = (int) entry(b, priv, 0x7200), len = (int) entry(b, priv, 0x7201);
            int key = (int) entry(b, priv, 0x7221);
            if (off <= 0 || len <= 0 || off + len > b.limit()) return null;
            byte[] sr2 = new byte[len & ~3];
            b.position(off);
            b.get(sr2);
            decrypt(sr2, key);
            ByteBuffer d = ByteBuffer.wrap(sr2).order(ByteOrder.LITTLE_ENDIAN);
            int n = d.getShort(0) & 0xFFFF;
            for (int i = 0; i < n && 2 + 12 * i + 12 <= sr2.length; i++) {
                int at = 2 + 12 * i, tag = d.getShort(at) & 0xFFFF, count = d.getInt(at + 4);
                if ((tag == 0x7313 || tag == 0x7303) && count == 4) {
                    int vo = d.getInt(at + 8) - off; // values live elsewhere in the block (file offsets)
                    long[] v = new long[4];
                    for (int k = 0; k < 4; k++) v[k] = d.getShort(vo + 2 * k) & 0xFFFF;
                    if (tag == 0x7303) v = new long[] { v[1], v[0], v[3], v[2] }; // GRBG -> RGGB
                    if (v[0] > 0 && v[1] > 0 && v[3] > 0) return v;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Value (or offset) of a tag in the IFD at `ifd`, or -1. */
    private static long entry(ByteBuffer b, int ifd, int tag) {
        int n = b.getShort(ifd) & 0xFFFF;
        for (int i = 0; i < n; i++) {
            int at = ifd + 2 + 12 * i;
            if ((b.getShort(at) & 0xFFFF) == tag) return b.getInt(at + 8) & 0xFFFFFFFFL;
        }
        return -1;
    }

    /** dcraw's sony_decrypt over a whole block. */
    static void decrypt(byte[] data, int key) {
        int[] pad = new int[128];
        for (int p = 0; p < 4; p++) pad[p] = key = key * 48828125 + 1;
        pad[3] = pad[3] << 1 | (pad[0] ^ pad[2]) >>> 31;
        for (int p = 4; p < 127; p++) pad[p] = (pad[p - 4] ^ pad[p - 2]) << 1 | (pad[p - 3] ^ pad[p - 1]) >>> 31;
        for (int p = 0; p < 127; p++) pad[p] = Integer.reverseBytes(pad[p]); // htonl on a little-endian CPU
        int p = 127;
        for (int i = 0; i + 3 < data.length; i += 4) {
            p++;
            int v = pad[(p - 1) & 127] = pad[p & 127] ^ pad[(p + 64) & 127];
            data[i] ^= v; data[i + 1] ^= v >> 8; data[i + 2] ^= v >> 16; data[i + 3] ^= v >> 24;
        }
    }
}
