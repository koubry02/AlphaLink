package com.instanttransfer.phone;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;

/**
 * AlphaLink fast transfer (ALX), phone side. Receives one file over UDP into `part`:
 * writes pieces where they belong as they arrive, rebuilds single losses from parity pieces,
 * reports what's missing every ~40 ms so the camera resends only that, and accepts the file only
 * when its CRC32 matches the camera's. Returns false on any problem so the caller can fall back
 * to HTTP. Plain Java (no Android types) so it can be tested on a desktop JVM.
 */
public class FastReceiver {
    public interface Progress {
        void progress(long bytes, long total);
    }

    /** Lets the app put the socket on the camera's Wi-Fi (Network.bindSocket) before anything is sent. */
    public interface Binder {
        void bind(DatagramSocket s) throws IOException;
    }

    public Binder binder;

    public static final int PORT = 8081;
    static final int MAGIC = 0x414C, VERSION = 1;
    static final int T_REQ = 1, T_META = 2, T_DATA = 3, T_PARITY = 4, T_FB = 5, T_FIN = 6, T_DONE = 7, T_ERR = 8;
    private static final int HDR = 8;
    private static final int FEEDBACK_MS = 40;
    private static final int STALL_MS = 5000;
    private static final int MAX_RANGES = 64;

    private final InetAddress camera;
    private final int port;
    /** Test hooks: drop this fraction of incoming packets, and cap the link like a radio (0 = off in the app). */
    public double simulateLoss = 0;
    public double simulateCapacity = 0; // bytes per second; excess packets are dropped as an overflowing queue would
    private static double tokens = 0;   // one simulated radio, shared by every receiver
    private static long tokenAt = 0;
    private final Random rnd = new Random();
    public String lastError;
    /** Set from another thread to stop: the camera is told to stop sending too. */
    public volatile boolean cancelled;

    public FastReceiver(InetAddress camera, int port) {
        this.camera = camera;
        this.port = port;
    }

    private static class Group {
        int start, count;
        byte[] xor;
    }

    public boolean fetch(String path, File part, Progress cb) {
        DatagramSocket s = null;
        RandomAccessFile raf = null;
        int id = new Random().nextInt() | 1;
        try {
            s = new DatagramSocket();
            if (binder != null) binder.bind(s);
            s.setReceiveBufferSize(4 * 1024 * 1024);
            s.setSoTimeout(20);
            byte[] buf = new byte[2048];
            DatagramPacket in = new DatagramPacket(buf, buf.length);

            // request until the camera answers with the file's size
            byte[] p = path.getBytes("UTF-8");
            ByteBuffer req = ByteBuffer.allocate(HDR + 2 + p.length);
            req.putShort((short) MAGIC).put((byte) VERSION).put((byte) T_REQ).putInt(id).putShort((short) p.length).put(p);
            long size = -1;
            int chunk = 0, total = 0;
            long t0 = System.currentTimeMillis(), lastReq = 0;
            while (size < 0) {
                long now = System.currentTimeMillis();
                if (cancelled) { lastError = "stopped"; return false; }
                if (now - t0 > 2500) { lastError = "camera didn't answer"; return false; }
                if (now - lastReq > 300) {
                    s.send(new DatagramPacket(req.array(), req.position(), camera, port));
                    lastReq = now;
                }
                if (!receive(s, in)) continue;
                ByteBuffer b = ByteBuffer.wrap(buf, 0, in.getLength());
                if (!header(b, id)) continue;
                int type = b.get(0 + 3);
                if (type == T_META) {
                    size = b.getLong();
                    chunk = b.getInt();
                    total = b.getInt();
                } else if (type == T_ERR) {
                    lastError = "camera: " + new String(buf, HDR, in.getLength() - HDR, "UTF-8");
                    return false;
                }
            }

            raf = new RandomAccessFile(part, "rw");
            raf.setLength(size);
            BitSet got = new BitSet(total);
            int have = 0, highest = -1, arrived = 0;
            List<Group> groups = new ArrayList<Group>();
            boolean fin = false;
            int finCrc = 0;
            long lastPacket = System.currentTimeMillis(), lastFb = 0, lastProgress = 0;
            int firstPassSeen = 0, firstPassSpanStart = 0, intervalHighest = -1;
            byte[] tmp = new byte[chunk];
            boolean dirty = false;
            long lastScan = 0;

            while (true) {
                long now = System.currentTimeMillis();
                if (cancelled) { // stopped on the phone: tell the camera, so it stops sending now
                    for (int i = 0; i < 3; i++) send(s, T_DONE, id, new byte[0]);
                    lastError = "stopped";
                    return false;
                }
                if (now - lastPacket > STALL_MS) { lastError = "transfer stalled"; return false; }

                if (receive(s, in)) {
                    lastPacket = now;
                    dirty = true;
                    ByteBuffer b = ByteBuffer.wrap(buf, 0, in.getLength());
                    if (header(b, id)) {
                        int type = buf[3];
                        if (type == T_DATA || type == T_PARITY) arrived++;
                        if (type == T_DATA) {
                            int seq = b.getInt();
                            boolean again = b.get() != 0;
                            int len = in.getLength() - HDR - 5;
                            if (seq >= 0 && seq < total && !got.get(seq)) {
                                raf.seek((long) seq * chunk);
                                raf.write(buf, HDR + 5, len);
                                got.set(seq);
                                have++;
                            }
                            if (!again) {
                                if (seq > intervalHighest) intervalHighest = seq;
                                firstPassSeen++;
                            }
                            if (seq > highest) highest = seq;
                        } else if (type == T_PARITY) {
                            Group g = new Group();
                            g.start = b.getInt();
                            g.count = b.get() & 0xFF;
                            g.xor = new byte[chunk];
                            System.arraycopy(buf, HDR + 5, g.xor, 0, Math.min(chunk, in.getLength() - HDR - 5));
                            groups.add(g);
                            if (groups.size() > 512) groups.remove(0);
                        } else if (type == T_FIN) {
                            finCrc = b.getInt();
                            fin = true;
                        }
                    }
                }

                // rebuild a single missing piece in any group whose parity has arrived
                boolean scan = dirty && !groups.isEmpty() && now - lastScan >= 10;
                if (scan) { dirty = false; lastScan = now; }
                for (Iterator<Group> it = groups.iterator(); scan && it.hasNext(); ) {
                    Group g = it.next();
                    int missing = -1, nMissing = 0;
                    for (int q = g.start; q < g.start + g.count && q < total; q++)
                        if (!got.get(q)) { missing = q; nMissing++; }
                    if (nMissing == 0) { it.remove(); continue; }
                    if (nMissing == 1 && highest >= g.start + g.count - 1) {
                        byte[] rec = g.xor.clone();
                        for (int q = g.start; q < g.start + g.count; q++) {
                            if (q == missing) continue;
                            int l = pieceLen(q, chunk, size);
                            raf.seek((long) q * chunk);
                            raf.readFully(tmp, 0, l);
                            for (int i = 0; i < l; i++) rec[i] ^= tmp[i];
                        }
                        raf.seek((long) missing * chunk);
                        raf.write(rec, 0, pieceLen(missing, chunk, size));
                        got.set(missing);
                        have++;
                        it.remove();
                    }
                }

                if (cb != null && now - lastProgress > 200) {
                    lastProgress = now;
                    cb.progress(Math.min(size, (long) have * chunk), size);
                }

                if (fin && have >= total) {
                    if (crcOf(raf, size) != finCrc) { lastError = "checksum mismatch"; return false; }
                    for (int i = 0; i < 3; i++) send(s, T_DONE, id, new byte[0]);
                    if (cb != null) cb.progress(size, size);
                    return true;
                }

                if (now - lastFb >= FEEDBACK_MS) {
                    lastFb = now;
                    // loss over this interval, first-pass pieces only: span covered vs pieces that arrived
                    int span = intervalHighest - firstPassSpanStart + 1;
                    int loss = span > 0 ? Math.max(0, Math.min(1000, (span - firstPassSeen) * 1000 / span)) : 0;
                    if (intervalHighest >= firstPassSpanStart) firstPassSpanStart = intervalHighest + 1;
                    firstPassSeen = 0;
                    int upTo = fin ? total : Math.max(0, highest - 8); // leave the newest pieces a moment to arrive
                    send(s, T_FB, id, feedback(got, upTo, have, loss, arrived));
                }
            }
        } catch (IOException e) {
            lastError = e.toString();
            return false;
        } finally {
            if (raf != null) try { raf.close(); } catch (IOException ignored) {}
            if (s != null) s.close();
        }
    }

    private boolean receive(DatagramSocket s, DatagramPacket in) throws IOException {
        in.setLength(in.getData().length);
        try {
            s.receive(in);
        } catch (SocketTimeoutException e) {
            return false;
        }
        if (simulateCapacity > 0) synchronized (FastReceiver.class) {
            long t = System.nanoTime();
            if (tokenAt == 0) tokenAt = t;
            tokens = Math.min(simulateCapacity * 0.05, tokens + (t - tokenAt) / 1e9 * simulateCapacity); // 50 ms of queue
            tokenAt = t;
            if (tokens < in.getLength()) return false;
            tokens -= in.getLength();
        }
        return simulateLoss <= 0 || rnd.nextDouble() >= simulateLoss;
    }

    private static boolean header(ByteBuffer b, int id) {
        if (b.remaining() < HDR) return false;
        if ((b.getShort() & 0xFFFF) != MAGIC || b.get() != VERSION) return false;
        b.get();
        return b.getInt() == id;
    }

    private static int pieceLen(int seq, int chunk, long size) {
        return (int) Math.min(chunk, size - (long) seq * chunk);
    }

    private static byte[] feedback(BitSet got, int upTo, int have, int loss, int arrived) {
        ByteBuffer b = ByteBuffer.allocate(14 + MAX_RANGES * 8);
        b.putInt(have).putInt(loss);
        int countPos = b.position();
        b.putShort((short) 0);
        int n = 0, i = got.nextClearBit(0);
        while (i < upTo && n < MAX_RANGES) {
            int end = Math.min(upTo, got.nextSetBit(i) < 0 ? upTo : got.nextSetBit(i));
            b.putInt(i).putInt(end - i);
            n++;
            i = got.nextClearBit(end);
        }
        b.putShort(countPos, (short) n);
        b.putInt(arrived); // every data and parity packet that got here: what the radio actually carried
        byte[] out = new byte[b.position()];
        System.arraycopy(b.array(), 0, out, 0, out.length);
        return out;
    }

    private void send(DatagramSocket s, int type, int id, byte[] body) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(HDR + body.length);
        b.putShort((short) MAGIC).put((byte) VERSION).put((byte) type).putInt(id).put(body);
        s.send(new DatagramPacket(b.array(), b.position(), camera, port));
    }

    private static int crcOf(RandomAccessFile raf, long size) throws IOException {
        CRC32 c = new CRC32();
        byte[] b = new byte[256 * 1024];
        raf.seek(0);
        long left = size;
        while (left > 0) {
            int n = raf.read(b, 0, (int) Math.min(b.length, left));
            if (n < 0) break;
            c.update(b, 0, n);
            left -= n;
        }
        return (int) c.getValue();
    }
}
