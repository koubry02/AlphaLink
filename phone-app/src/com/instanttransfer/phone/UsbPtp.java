package com.instanttransfer.phone;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * PTP/MTP over USB, as the phone (USB host) talking to the camera on a USB cable or OTG adapter.
 * A transaction is a command container, an optional data phase in either direction, then a
 * response container; each container is a 12-byte little-endian header (length, type, code,
 * transaction id) and its payload. Written for the camera's MTP mode; the parts Sony adds are in
 * UsbCamera.
 */
final class UsbPtp {
    static final int CMD = 1, DATA = 2, RESPONSE = 3, EVENT = 4;
    static final int RC_OK = 0x2001, RC_SESSION_OPEN = 0x201E, RC_BUSY = 0x2019;

    /** A transaction's outcome: the response code, its parameters, and data the camera sent. */
    static final class Result {
        int code;
        int[] params = new int[0];
        byte[] data;

        boolean ok() { return code == RC_OK; }

        ByteBuffer buf() { return ByteBuffer.wrap(data == null ? new byte[0] : data).order(ByteOrder.LITTLE_ENDIAN); }
    }

    final UsbDevice device;
    private final UsbDeviceConnection conn;
    private final UsbInterface iface;
    private final UsbEndpoint in, out;
    private int transaction = 0;
    private final byte[] rx = new byte[256 * 1024];
    private int timeout = 15000;

    private UsbPtp(UsbDevice d, UsbDeviceConnection c, UsbInterface i, UsbEndpoint in, UsbEndpoint out) {
        device = d;
        conn = c;
        iface = i;
        this.in = in;
        this.out = out;
    }

    /** The interface with a bulk endpoint each way: the camera's PTP/MTP (or mass storage) one. */
    static UsbInterface findInterface(UsbDevice d) {
        UsbInterface best = null;
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            boolean bin = false, bout = false;
            for (int e = 0; e < f.getEndpointCount(); e++) {
                UsbEndpoint ep = f.getEndpoint(e);
                if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (ep.getDirection() == UsbConstants.USB_DIR_IN) bin = true; else bout = true;
            }
            if (!bin || !bout) continue;
            if (f.getInterfaceClass() == UsbConstants.USB_CLASS_STILL_IMAGE) return f;
            if (best == null) best = f;
        }
        return best;
    }

    /** True if the camera is in mass storage mode (MTP is needed). */
    static boolean isMassStorage(UsbDevice d) {
        UsbInterface f = findInterface(d);
        return f != null && f.getInterfaceClass() == UsbConstants.USB_CLASS_MASS_STORAGE;
    }

    /** Opens the camera; the phone must already have permission for it. */
    static UsbPtp open(UsbManager m, UsbDevice d) throws IOException {
        UsbInterface f = findInterface(d);
        if (f == null) throw new IOException("The camera offers no way to transfer files on this cable");
        UsbEndpoint bin = null, bout = null;
        for (int e = 0; e < f.getEndpointCount(); e++) {
            UsbEndpoint ep = f.getEndpoint(e);
            if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
            if (ep.getDirection() == UsbConstants.USB_DIR_IN) { if (bin == null) bin = ep; }
            else if (bout == null) bout = ep;
        }
        UsbDeviceConnection c = m.openDevice(d);
        if (c == null) throw new IOException("Android didn't let AlphaLink open the camera");
        if (!c.claimInterface(f, true)) {
            c.close();
            throw new IOException("Another app is using the camera's USB connection");
        }
        UsbPtp p = new UsbPtp(d, c, f, bin, bout);
        p.drain();
        return p;
    }

    void close() {
        try { conn.releaseInterface(iface); } catch (Throwable ignored) {}
        try { conn.close(); } catch (Throwable ignored) {}
    }

    void setTimeout(int ms) { timeout = ms; }

    /** Reads and drops whatever the camera had waiting, so the next transaction starts clean. */
    private void drain() {
        for (int i = 0; i < 8; i++) if (conn.bulkTransfer(in, rx, rx.length, 50) <= 0) break;
    }

    // ---------------------------------------------------------------- transactions

    Result run(int op, int... params) throws IOException {
        return transact(op, params, null, null, null);
    }

    /** A transaction sending data to the camera. */
    Result send(int op, int[] params, byte[] data) throws IOException {
        return transact(op, params, data, null, null);
    }

    /** A transaction whose data the camera sends is written to sink (not kept in Result.data). */
    Result read(int op, int[] params, OutputStream sink, Progress p) throws IOException {
        return transact(op, params, null, sink, p);
    }

    /** Progress of a transaction's data; throwing from it stops the transfer cleanly. */
    interface Progress { void at(long done, long total) throws IOException; }

    /** A transaction ended early: the camera may still have data or a response queued. */
    private boolean dirty;

    private synchronized Result transact(int op, int[] params, byte[] data, OutputStream sink, Progress progress) throws IOException {
        if (dirty) resync();
        int tid = ++transaction;
        boolean done = false;
        try {
            writeContainer(CMD, op, tid, params, null);
            if (data != null) writeContainer(DATA, op, tid, null, data);
            Result r = new Result();
            IOException stopped = null; // the sink or the progress gave up: read the rest anyway, then say so
            while (true) {
                // first packet of the next container: its header says what it is and how long
                int n = bulkIn(rx, rx.length);
                if (n == 0) continue; // a zero-length packet ending the previous data
                if (n < 12) throw new IOException("Short reply from the camera (" + n + " bytes)");
                ByteBuffer h = ByteBuffer.wrap(rx, 0, n).order(ByteOrder.LITTLE_ENDIAN);
                long len = h.getInt(0) & 0xFFFFFFFFL;
                int type = h.getShort(4) & 0xFFFF, code = h.getShort(6) & 0xFFFF, id = h.getInt(8);
                if (type == DATA) {
                    long total = len - 12, got = n - 12;
                    boolean mine = id == tid;
                    OutputStream o = !mine ? null : sink != null ? sink : new ByteArrayOutputStream((int) Math.min(Math.max(0, total), 1 << 24));
                    if (o != null) stopped = write(o, rx, 12, n - 12, stopped);
                    while (got < total) {
                        int k = bulkIn(rx, (int) Math.min(rx.length, Math.max(512, total - got)));
                        if (k <= 0) continue;
                        if (o != null) stopped = write(o, rx, 0, k, stopped);
                        got += k;
                        if (mine && progress != null && stopped == null)
                            try { progress.at(got, total); } catch (IOException e) { stopped = e; }
                    }
                    if (mine && sink == null && stopped == null) r.data = ((ByteArrayOutputStream) o).toByteArray();
                } else if (type == RESPONSE) {
                    if (id != tid) continue; // left over from a transaction that ended early
                    r.code = code;
                    int np = (int) Math.max(0, Math.min(5, (Math.min(len, n) - 12) / 4));
                    r.params = new int[np];
                    for (int i = 0; i < np; i++) r.params[i] = h.getInt(12 + 4 * i);
                    done = true;
                    if (stopped != null) throw stopped;
                    return r;
                }
                // events on the bulk pipe: ignore
            }
        } finally {
            if (!done) dirty = true;
        }
    }

    private static IOException write(OutputStream o, byte[] b, int off, int len, IOException stopped) {
        if (stopped != null) return stopped;
        try {
            o.write(b, off, len);
            return null;
        } catch (IOException e) {
            return e;
        }
    }

    /** After a transaction broke off: read and drop whatever the camera still sends. */
    private void resync() {
        long until = System.currentTimeMillis() + 60000;
        int quiet = 0;
        while (quiet < 3 && System.currentTimeMillis() < until) {
            int n = conn.bulkTransfer(in, rx, rx.length, 300);
            quiet = n <= 0 ? quiet + 1 : 0;
        }
        dirty = false;
    }

    private int bulkIn(byte[] b, int len) throws IOException {
        int n = conn.bulkTransfer(in, b, len, timeout);
        if (n < 0) throw new IOException("The camera stopped answering on USB");
        return n;
    }

    private void writeContainer(int type, int code, int tid, int[] params, byte[] payload) throws IOException {
        int np = params == null ? 0 : params.length;
        int plen = payload == null ? np * 4 : payload.length;
        ByteBuffer b = ByteBuffer.allocate(12 + (payload == null ? np * 4 : 0)).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(12 + plen).putShort((short) type).putShort((short) code).putInt(tid);
        for (int i = 0; i < np; i++) b.putInt(params[i]);
        byte[] head = b.array();
        if (payload == null) {
            bulkOut(head, 0, head.length);
            return;
        }
        // header and data in one go (some cameras want the first packet to hold both)
        byte[] all = new byte[head.length + payload.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(payload, 0, all, head.length, payload.length);
        int off = 0;
        while (off < all.length) {
            int k = Math.min(16384, all.length - off);
            bulkOut(all, off, k);
            off += k;
        }
        if (all.length % out.getMaxPacketSize() == 0) bulkOut(all, 0, 0); // a zero-length packet ends it
    }

    private void bulkOut(byte[] b, int off, int len) throws IOException {
        int n = conn.bulkTransfer(out, b, off, len, timeout);
        if (n < 0 || n != len) throw new IOException("Couldn't send to the camera on USB");
    }

    // ---------------------------------------------------------------- standard PTP

    static final int OC_GetDeviceInfo = 0x1001, OC_OpenSession = 0x1002, OC_CloseSession = 0x1003,
            OC_GetStorageIDs = 0x1004, OC_GetStorageInfo = 0x1005, OC_GetObjectHandles = 0x1007, OC_GetObjectInfo = 0x1008,
            OC_GetObject = 0x1009, OC_GetThumb = 0x100A, OC_DeleteObject = 0x100B;

    static final class DeviceInfo {
        String vendorExtension = "", manufacturer = "", model = "", version = "", serial = "";
        java.util.Set<Integer> ops = new java.util.HashSet<Integer>();
        java.util.Set<Integer> props = new java.util.HashSet<Integer>();
    }

    DeviceInfo deviceInfo() throws IOException {
        Result r = read(OC_GetDeviceInfo, new int[0], null, null);
        if (!r.ok()) throw new IOException("The camera didn't describe itself (0x" + Integer.toHexString(r.code) + ")");
        ByteBuffer b = r.buf();
        DeviceInfo d = new DeviceInfo();
        b.position(8);
        d.vendorExtension = str(b);
        b.getShort(); // functional mode
        for (int op : shorts(b)) d.ops.add(op);
        shorts(b); // events
        for (int pr : shorts(b)) d.props.add(pr);
        shorts(b); shorts(b); // capture and image formats
        d.manufacturer = str(b);
        d.model = str(b);
        d.version = str(b);
        d.serial = str(b);
        return d;
    }

    void openSession() throws IOException {
        Result r = run(OC_OpenSession, 1);
        if (!r.ok() && r.code != RC_SESSION_OPEN) throw new IOException("The camera refused a session (0x" + Integer.toHexString(r.code) + ")");
    }

    void closeSession() {
        try { run(OC_CloseSession); } catch (Throwable ignored) {}
    }

    int[] storages() throws IOException {
        Result r = read(OC_GetStorageIDs, new int[0], null, null);
        return r.ok() ? ints(r.buf()) : new int[0];
    }

    /** Objects on a storage: parent 0 means every object at any depth, else the ones in that folder. */
    int[] handles(int storage, int parent) throws IOException {
        Result r = read(OC_GetObjectHandles, new int[] { storage, 0, parent }, null, null);
        return r.ok() ? ints(r.buf()) : new int[0];
    }

    /** {capacity, free bytes} of a storage, or null. */
    long[] storageSpace(int storage) {
        try {
            Result r = read(OC_GetStorageInfo, new int[] { storage }, null, null);
            if (!r.ok() || r.data == null || r.data.length < 22) return null;
            ByteBuffer b = r.buf();
            return new long[] { b.getLong(6), b.getLong(14) };
        } catch (IOException e) {
            return null;
        }
    }

    static final class ObjectInfo {
        int handle, storage, format, parent;
        long size;
        String name = "", captured = "", modified = "";
        boolean folder() { return format == 0x3001; }
    }

    ObjectInfo objectInfo(int handle) throws IOException {
        Result r = read(OC_GetObjectInfo, new int[] { handle }, null, null);
        if (!r.ok() || r.data == null) return null;
        ByteBuffer b = r.buf();
        ObjectInfo o = new ObjectInfo();
        o.handle = handle;
        o.storage = b.getInt(0);
        o.format = b.getShort(4) & 0xFFFF;
        o.size = b.getInt(8) & 0xFFFFFFFFL;
        o.parent = b.getInt(38);
        b.position(52);
        o.name = str(b);
        o.captured = str(b);
        o.modified = str(b);
        return o;
    }

    byte[] thumb(int handle) throws IOException {
        Result r = read(OC_GetThumb, new int[] { handle }, null, null);
        return r.ok() ? r.data : null;
    }

    void object(int handle, OutputStream sink, Progress p) throws IOException {
        Result r = read(OC_GetObject, new int[] { handle }, sink, p);
        if (!r.ok()) throw new IOException("The camera didn't send the file (0x" + Integer.toHexString(r.code) + ")");
    }

    boolean delete(int handle) throws IOException {
        return run(OC_DeleteObject, handle, 0).ok();
    }

    // ---------------------------------------------------------------- PTP data types

    /** A PTP string: length in characters with the closing zero, then UTF-16LE. */
    static byte[] ptpString(String s) {
        ByteBuffer b = ByteBuffer.allocate(1 + 2 * (s.length() + 1)).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) (s.length() + 1));
        for (int i = 0; i < s.length(); i++) b.putShort((short) s.charAt(i));
        b.putShort((short) 0);
        return b.array();
    }

    static String readString(byte[] data) {
        return data == null ? "" : str(ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN));
    }

    private static String str(ByteBuffer b) {
        if (b.remaining() < 1) return "";
        int n = b.get() & 0xFF;
        if (n == 0) return "";
        char[] c = new char[n];
        for (int i = 0; i < n && b.remaining() >= 2; i++) c[i] = (char) b.getShort();
        int len = n;
        while (len > 0 && c[len - 1] == 0) len--;
        return new String(c, 0, len);
    }

    private static int[] shorts(ByteBuffer b) {
        if (b.remaining() < 4) return new int[0];
        int n = b.getInt();
        int[] a = new int[Math.max(0, Math.min(n, b.remaining() / 2))];
        for (int i = 0; i < a.length; i++) a[i] = b.getShort() & 0xFFFF;
        return a;
    }

    private static int[] ints(ByteBuffer b) {
        if (b.remaining() < 4) return new int[0];
        int n = b.getInt();
        int[] a = new int[Math.max(0, Math.min(n, b.remaining() / 4))];
        for (int i = 0; i < a.length; i++) a[i] = b.getInt();
        return a;
    }
}
