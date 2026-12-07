package com.instanttransfer;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.zip.CRC32;

/**
 * AlphaLink fast transfer (ALX), camera side. Sends one file per session over UDP:
 *
 *  - paced to the rate the phone actually receives (measured from its reports every ~40 ms),
 *    with short periodic probes for more. Random radio loss does not slow it down, unlike TCP,
 *    which treats every lost packet as congestion and halves its speed;
 *  - selective repeat: the phone lists exactly which pieces are missing, only those are resent;
 *  - recovery data: when loss is high, every 8 or 16 pieces get an XOR parity piece, so one
 *    lost piece per group is rebuilt on the phone without waiting for a resend;
 *  - bit-exact: the phone checks a CRC32 of the whole file before accepting it.
 *
 * Packet header (big-endian): 'A''L', version, type, session(int). Android 2.3 / Java 6 only.
 */
public class FastSender {
    public static final int PORT = 8081;
    static final int MAGIC = 0x414C, VERSION = 1;
    static final int T_REQ = 1, T_META = 2, T_DATA = 3, T_PARITY = 4, T_FB = 5, T_FIN = 6, T_DONE = 7, T_ERR = 8;
    static final int CHUNK = 1400;
    private static final int HDR = 8;
    private static final double[] GAINS = { 1.25, 0.8, 1.05, 1.05, 1.05, 1.05, 1.05, 1.05 };

    public interface Listener {
        void onSending(String name, long sent, long total);
        void onTransfer(String name, long bytes, long millis, boolean compressed);
        /** The send ended without the phone confirming it: cancelled, phone silent, or an error. */
        void onStopped(String name);
    }

    private final CardScanner scanner;
    private final Listener listener;
    static final boolean DEBUG = System.getProperty("alx.debug") != null;
    private final Map<Integer, Session> sessions = new HashMap<Integer, Session>();
    private DatagramSocket socket;
    private Thread rx;
    private volatile boolean running;

    public FastSender(CardScanner scanner, Listener listener) {
        this.scanner = scanner;
        this.listener = listener;
    }

    public synchronized void start() throws IOException {
        if (running) return;
        socket = new DatagramSocket(PORT);
        socket.setSendBufferSize(512 * 1024);
        socket.setReceiveBufferSize(256 * 1024);
        running = true;
        rx = new Thread(new Runnable() {
            public void run() { receiveLoop(); }
        }, "alx-rx");
        rx.start();
        Log.i("ALX listening on " + PORT);
    }

    public synchronized void stop() {
        running = false;
        if (socket != null) socket.close();
        synchronized (sessions) {
            for (Session s : sessions.values()) s.done = true;
            sessions.clear();
        }
    }

    private void receiveLoop() {
        byte[] buf = new byte[2048];
        DatagramPacket p = new DatagramPacket(buf, buf.length);
        while (running) {
            try {
                p.setLength(buf.length);
                socket.receive(p);
                ByteBuffer b = ByteBuffer.wrap(buf, 0, p.getLength());
                if (p.getLength() < HDR || (b.getShort() & 0xFFFF) != MAGIC || b.get() != VERSION) continue;
                int type = b.get(), id = b.getInt();
                if (type == T_REQ) {
                    onRequest(id, b, p.getAddress(), p.getPort());
                } else {
                    Session s;
                    synchronized (sessions) { s = sessions.get(id); }
                    if (s == null) continue;
                    if (type == T_FB) s.feedback(b);
                    else if (type == T_DONE) { s.received = true; s.done = true; }
                }
            } catch (IOException e) {
                if (running) Log.e("ALX receive", e);
            } catch (Throwable e) { // a bad packet or out of memory: drop it and keep listening
                Guard.record("fast transfer", e);
                if (e instanceof OutOfMemoryError) try { Thread.sleep(200); } catch (InterruptedException ignored) {}
            }
        }
    }

    private void onRequest(int id, ByteBuffer b, InetAddress addr, int port) throws IOException {
        Session existing;
        synchronized (sessions) { existing = sessions.get(id); }
        if (existing != null) { // the phone repeats REQ until META arrives: META was lost, send it again
            existing.lastFeedback = System.currentTimeMillis();
            existing.sendMeta();
            return;
        }
        int len = b.getShort() & 0xFFFF;
        byte[] pb = new byte[len];
        b.get(pb);
        String path = new String(pb, "UTF-8");
        File f = resolve(path);
        if (f == null) {
            sendSmall(T_ERR, id, addr, port, ("Not found: " + path).getBytes("UTF-8"));
            return;
        }
        Session s = new Session(id, f, addr, port);
        synchronized (sessions) { sessions.put(id, s); }
        new Thread(s, "alx-send-" + id).start();
    }

    /** FOLDER/NAME.JPG or FOLDER/NAME.ARW, checked against the card index like the HTTP server does. */
    private File resolve(String path) {
        String[] seg = path.split("/");
        if (seg.length != 2 || !CardScanner.SAFE_NAME.matcher(seg[0]).matches()) return null;
        int dot = seg[1].lastIndexOf('.');
        if (dot <= 0 || !CardScanner.SAFE_NAME.matcher(seg[1].substring(0, dot)).matches()) return null;
        CardScanner.Shot s = scanner.find(seg[0], seg[1].substring(0, dot));
        if (s == null) return null;
        String ext = seg[1].substring(dot + 1).toUpperCase();
        return ext.equals("JPG") ? s.jpg : ext.equals("ARW") ? s.raw : null;
    }

    private void sendSmall(int type, int id, InetAddress addr, int port, byte[] body) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(HDR + body.length);
        b.putShort((short) MAGIC).put((byte) VERSION).put((byte) type).putInt(id).put(body);
        socket.send(new DatagramPacket(b.array(), b.position(), addr, port));
    }

    // ---------------------------------------------------------------- one file

    private class Session implements Runnable {
        void sendMeta() throws IOException {
            ByteBuffer meta = ByteBuffer.allocate(16);
            meta.putLong(size).putInt(CHUNK).putInt(total);
            sendSmall(T_META, id, addr, port, meta.array());
        }

        final int id, port;
        final File file;
        final InetAddress addr;
        final long size;
        final int total;
        volatile boolean done;
        volatile boolean received;   // the phone confirmed every byte
        volatile long lastFeedback = System.currentTimeMillis();
        private final TreeSet<Integer> resend = new TreeSet<Integer>();
        private final Map<Integer, Long> resentAt = new HashMap<Integer, Long>();
        private int next = 0;            // next piece to send for the first time
        private volatile double rate = 2e6;   // bytes per second
        private volatile int parityK = 0;     // 0 = off, else pieces per parity group
        private long calmSince = System.currentTimeMillis();
        // delivery-rate model: (time, pieces received) history from the phone's reports
        private final long[] histT = new long[64];
        private final int[] histHave = new int[64];
        private final int[] histLoss = new int[64];
        private long dbgAt = 0;
        private double lossAvg = 0;
        private int histN = 0;
        private boolean startup = true;
        private double bestDelivered = 0;
        private int flatReports = 0;

        Session(int id, File f, InetAddress addr, int port) {
            this.id = id;
            this.file = f;
            this.addr = addr;
            this.port = port;
            this.size = f.length();
            this.total = (int) ((size + CHUNK - 1) / CHUNK);
        }

        /** FB: received(int) loss per mille(int) n(short) then n x [start(int) count(int)] of missing pieces. */
        void feedback(ByteBuffer b) {
            long now = System.currentTimeMillis();
            lastFeedback = now;
            int have = b.getInt();
            int loss = b.getInt();
            int n = b.getShort() & 0xFFFF;
            synchronized (resend) {
                for (int i = 0; i < n && b.remaining() >= 8; i++) {
                    int start = b.getInt(), count = b.getInt();
                    for (int s = start; s < start + count && s < next && s < total; s++) {
                        Long at = resentAt.get(s);
                        if (at == null || now - at > 120) resend.add(s); // don't resend what's still in flight
                    }
                }
            }
            int arrived = b.remaining() >= 4 ? b.getInt() : have;
            // recovery data while loss is high; it does not change the sending rate
            if (loss > 50) { parityK = 8; calmSince = now; }
            else if (loss > 15) { if (parityK == 0) parityK = 16; calmSince = now; }
            else if (now - calmSince > 1500) parityK = 0;

            // packets the phone received per ~250 ms (data, resends and parity), best of the last second
            histT[histN % 64] = now;
            histHave[histN % 64] = arrived;
            lossAvg = lossAvg * 0.8 + loss * 0.2; // single reports cover ~40 ms and are noisy
            histLoss[histN % 64] = (int) lossAvg;
            histN++;
            // the loss that stays even when we back off is the radio's own, not congestion:
            // pieces lost that way are resent anyway, so the link really carries delivered / (1 - floor)
            int floor = (int) lossAvg;
            for (int i = 1; i < Math.min(histN, 64); i++) {
                int k = (histN - 1 - i) % 64;
                if (now - histT[k] > 2000) break;
                floor = Math.min(floor, histLoss[k]);
            }
            double carry = 1.0 / (1.0 - Math.min(floor, 500) / 1000.0);
            double maxD = 0;
            for (int i = 1; i < Math.min(histN, 64); i++) {
                int a = (histN - 1 - i) % 64, z = (histN - 1) % 64;
                long dt = histT[z] - histT[a];
                if (now - histT[a] > 1250) break;
                if (dt >= 200) {
                    // walk this sample's 250 ms window ending at each later point
                    for (int j = 0; j < i; j++) {
                        int e = (histN - 1 - j) % 64;
                        long w = histT[e] - histT[a];
                        if (w >= 200 && w <= 400) maxD = Math.max(maxD, (histHave[e] - histHave[a]) * (double) CHUNK * 1000.0 / w);
                    }
                }
            }
            if (maxD <= 0) return;
            maxD *= carry;
            if (DEBUG && now - dbgAt > 500) { dbgAt = now; System.out.printf("dbg t=%d have=%d/%d loss=%d floor=%d maxD=%.2f rate=%.2f startup=%s parity=%d resend=%d%n", now % 100000, have, total, loss, floor, maxD/1e6, rate/1e6, startup, parityK, resend.size()); }
            if (startup) {
                // ramp fast until the delivered rate stops growing
                if (maxD > bestDelivered * 1.15) { bestDelivered = maxD; flatReports = 0; }
                else if (++flatReports >= 12) startup = false;
                rate = Math.min(1.2e7, Math.max(rate, maxD * 2));
            } else {
                // cruise at what gets through, probing 25% higher one slot in eight
                double gain = GAINS[(int) ((now / 150) % GAINS.length)];
                rate = Math.max(3e5, Math.min(1.2e7, maxD * gain));
            }
        }

        public void run() {
            BlockReader raf = null;
            long t0 = System.currentTimeMillis();
            try {
                raf = new BlockReader(file);
                for (int i = 0; i < 2; i++) sendMeta();

                CRC32 crc = new CRC32();
                byte[] piece = new byte[CHUNK];
                byte[] xor = new byte[CHUNK];
                int groupStart = 0, groupCount = 0;
                byte[] pkt = new byte[HDR + 5 + CHUNK];
                ByteBuffer pb = ByteBuffer.wrap(pkt);
                long paceStart = System.nanoTime(), paceBytes = 0;
                double paceRate = rate;
                long lastFin = 0, lastReport = 0;

                while (!done && running) {
                    long nowMs = System.currentTimeMillis();
                    if (nowMs - lastFeedback > 4000) {
                        Log.i("ALX session " + id + ": phone silent, stopping");
                        break;
                    }
                    int seq = -1;
                    boolean again = false;
                    synchronized (resend) {
                        if (!resend.isEmpty()) {
                            seq = resend.pollFirst();
                            resentAt.put(seq, nowMs);
                            again = true;
                        }
                    }
                    if (seq < 0 && next < total) seq = next++;
                    if (seq < 0) {
                        // everything sent once: announce the end with the checksum, wait for gaps or DONE
                        if (nowMs - lastFin > 150) {
                            ByteBuffer fin = ByteBuffer.allocate(8);
                            fin.putInt((int) crc.getValue()).putInt(total);
                            sendSmall(T_FIN, id, addr, port, fin.array());
                            lastFin = nowMs;
                        }
                        try { Thread.sleep(4); } catch (InterruptedException e) { break; }
                        continue;
                    }

                    int len = (int) Math.min(CHUNK, size - (long) seq * CHUNK);
                    raf.read((long) seq * CHUNK, piece, len);
                    if (!again) crc.update(piece, 0, len); // first pass runs 0..total-1 in order

                    pb.clear();
                    pb.putShort((short) MAGIC).put((byte) VERSION).put((byte) T_DATA).putInt(id).putInt(seq).put((byte) (again ? 1 : 0)).put(piece, 0, len);
                    socket.send(new DatagramPacket(pkt, pb.position(), addr, port));
                    paceBytes += pb.position();

                    if (!again) {
                        if (groupCount == 0) {
                            groupStart = seq;
                            java.util.Arrays.fill(xor, (byte) 0);
                        }
                        for (int i = 0; i < len; i++) xor[i] ^= piece[i];
                        groupCount++;
                        int k = parityK;
                        if (k > 0 && (groupCount >= k || seq == total - 1)) {
                            pb.clear();
                            pb.putShort((short) MAGIC).put((byte) VERSION).put((byte) T_PARITY).putInt(id).putInt(groupStart).put((byte) groupCount).put(xor, 0, CHUNK);
                            socket.send(new DatagramPacket(pkt, pb.position(), addr, port));
                            paceBytes += pb.position();
                            groupCount = 0;
                        } else if (k == 0) {
                            groupCount = 0;
                        }
                    }

                    if (listener != null && nowMs - lastReport > 250) {
                        lastReport = nowMs;
                        listener.onSending(file.getName(), Math.min(size, (long) next * CHUNK), size);
                    }

                    // pacing: keep the average at `rate`, re-anchoring whenever the rate changes
                    if (rate != paceRate) {
                        paceRate = rate;
                        paceStart = System.nanoTime();
                        paceBytes = 0;
                    }
                    long due = paceStart + (long) (paceBytes / paceRate * 1e9);
                    long wait = due - System.nanoTime();
                    if (wait > 1500000) {
                        try { Thread.sleep(wait / 1000000, (int) (wait % 1000000)); } catch (InterruptedException e) { break; }
                    }
                }
                if (received && listener != null) {
                    listener.onSending(file.getName(), size, size);
                    listener.onTransfer(file.getName(), size, System.currentTimeMillis() - t0, false);
                }
            } catch (IOException e) {
                Log.e("ALX session " + id, e);
            } finally {
                if (!received && listener != null) listener.onStopped(file.getName());
                if (raf != null) raf.close();
                synchronized (sessions) { sessions.remove(id); }
            }
        }
    }
}
