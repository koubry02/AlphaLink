package com.instanttransfer.phone;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * What Sony adds to PTP on its cameras, for the phone on a USB cable:
 * - "external commands" in MTP mode: model information, the lens, and switching to app install mode;
 * - app install mode: the camera's own app installer talks to an app store through the computer
 *   it's plugged into (here the phone), in messages carried over two pairs of PTP operations.
 *   The phone answers as the store and hands it an app: AlphaLink's camera app.
 *
 * The protocol is from Sony-PMCA-RE by ma1co (MIT licence), ported to Java.
 */
final class SonyUsb {
    private SonyUsb() {}

    static final int SONY_VENDOR = 0x054c;

    // ---------------------------------------------------------------- MTP mode: external commands

    static final int OC_ExtCmd_write = 0x9280, OC_ExtCmd_read = 0x9281;

    /** The camera supports Sony's external commands (normal MTP mode). */
    static boolean isExtCmd(UsbPtp.DeviceInfo d) {
        return d.ops.contains(OC_ExtCmd_write) && d.ops.contains(OC_ExtCmd_read);
    }

    /** The camera is in app install mode (it switched after switchToAppInstaller). */
    static boolean isAppInstall(UsbPtp.DeviceInfo d) {
        return d.vendorExtension.contains("sony.net/SEN_PRXY_MSG:") && d.ops.contains(OC_GetProxyMessageInfo)
                && d.ops.contains(OC_SendProxyMessage);
    }

    /** Sends a command (group, command) with data; returns the reply's data, or null when none is read. */
    static byte[] extCmd(UsbPtp p, int group, int cmd, byte[] data, int writeSize, int readSize) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(Math.max(writeSize, 16 + data.length)).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(data.length).putShort((short) cmd).putShort((short) 0).putLong(0).put(data);
        UsbPtp.Result r;
        int tries = 0;
        do {
            r = p.send(OC_ExtCmd_write, new int[] { group }, b.array());
        } while (r.code == UsbPtp.RC_BUSY && ++tries < 50 && pause(100));
        if (!r.ok()) throw new IOException("The camera refused the command (0x" + Integer.toHexString(r.code) + ")");
        if (readSize == 0) return null;
        tries = 0;
        do {
            r = p.read(OC_ExtCmd_read, new int[] { group }, null, null);
        } while (r.code == UsbPtp.RC_BUSY && ++tries < 50 && pause(100));
        if (!r.ok() || r.data == null || r.data.length < 16) throw new IOException("No answer to the command (0x" + Integer.toHexString(r.code) + ")");
        ByteBuffer rb = r.buf();
        int size = Math.min(rb.getInt(0), r.data.length - 16);
        byte[] out = new byte[Math.max(0, size)];
        System.arraycopy(r.data, 16, out, 0, out.length);
        return out;
    }

    private static boolean pause(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { return false; }
        return true;
    }

    /** Model name, and the firmware's plist (with its version) as text. */
    static String[] modelInfo(UsbPtp p) throws IOException {
        byte[] d = extCmd(p, 1, 1, new byte[0], 0x2000, 0x2000);
        ByteBuffer b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
        int plist = b.getInt();
        String pl = new String(d, 4, Math.max(0, Math.min(plist, d.length - 4)), "UTF-8");
        b.position(4 + plist + 4);
        int ml = b.get() & 0xFF;
        String model = new String(d, b.position(), Math.min(ml, b.remaining()), "ISO-8859-1");
        return new String[] { model.trim(), pl };
    }

    /** The mounted lens's firmware version, or null (no lens, or the camera doesn't say). */
    static String lens(UsbPtp p) {
        try {
            byte[] d = extCmd(p, 6, 2, new byte[0], 0x2000, 0x2000);
            if (d.length < 14 || ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN).getInt(0) == 0) return null;
            return "Lens firmware " + (d[5] & 0xFF) + "." + String.format(java.util.Locale.US, "%02d", d[4] & 0xFF);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Asks the camera to restart its USB in app install mode; it disconnects and comes back. */
    static void switchToAppInstaller(UsbPtp p) throws IOException {
        extCmd(p, 5, 2, new byte[0], 0x2000, 0);
    }

    /**
     * The same switch for a camera in mass storage mode: Sony's command goes in a SCSI command
     * (0x7a) over USB mass storage's bulk-only transport.
     */
    static void switchToAppInstallerFromMassStorage(android.hardware.usb.UsbManager m, android.hardware.usb.UsbDevice d) throws IOException {
        android.hardware.usb.UsbInterface f = UsbPtp.findInterface(d);
        if (f == null) throw new IOException("The camera offers no way to talk on this cable");
        android.hardware.usb.UsbEndpoint in = null, out = null;
        for (int e = 0; e < f.getEndpointCount(); e++) {
            android.hardware.usb.UsbEndpoint ep = f.getEndpoint(e);
            if (ep.getType() != android.hardware.usb.UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
            if (ep.getDirection() == android.hardware.usb.UsbConstants.USB_DIR_IN) { if (in == null) in = ep; } else if (out == null) out = ep;
        }
        android.hardware.usb.UsbDeviceConnection c = m.openDevice(d);
        if (c == null) throw new IOException("Android didn't let AlphaLink open the camera");
        try {
            if (!c.claimInterface(f, true)) throw new IOException("Another app is using the camera's USB connection");
            ByteBuffer data = ByteBuffer.allocate(0x2000).order(ByteOrder.LITTLE_ENDIAN);
            data.putInt(0).putShort((short) 2).putShort((short) 0); // command 2 of group 5, no data
            for (int tries = 0; tries < 20; tries++) {
                ByteBuffer cbw = ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN);
                cbw.putInt(0x43425355).putInt(tries + 1).putInt(0x2000).put((byte) 0).put((byte) 0).put((byte) 12);
                cbw.put((byte) 0x7a).putInt(5); // the command: Sony external command, group 5
                if (c.bulkTransfer(out, cbw.array(), 31, 5000) != 31) throw new IOException("Couldn't send to the camera on USB");
                byte[] d2 = data.array();
                int off = 0;
                while (off < d2.length) {
                    int n = c.bulkTransfer(out, d2, off, Math.min(16384, d2.length - off), 5000);
                    if (n <= 0) break;
                    off += n;
                }
                byte[] csw = new byte[13];
                int n = c.bulkTransfer(in, csw, 13, 5000);
                if (n == 13 && csw[12] == 0) return;
                if (n < 0) return; // it may already be switching
                pause(300);
            }
            throw new IOException("The camera didn't switch to app install mode");
        } finally {
            try { c.releaseInterface(f); } catch (Throwable ignored) {}
            c.close();
        }
    }

    /** Turns the camera off. */
    static void powerOff(UsbPtp p) throws IOException {
        extCmd(p, 4, 5, new byte[0], 0x2000, 0);
    }

    // ---------------------------------------------------------------- app install mode: messages

    static final int OC_GetProxyMessageInfo = 0x9488, OC_GetProxyMessage = 0x9489,
            OC_SendProxyMessageInfo = 0x948c, OC_SendProxyMessage = 0x948d;
    static final int RC_NoData = 0xa488, RC_SonyBusy = 0xa489;
    private static final int INFO_MAGIC = 0xb481;

    static final int MSG_COMMON = 0, MSG_TCP = 1, MSG_REST = 2;
    static final int COMMON_START = 0x400, COMMON_HELLO = 0x401, COMMON_BYE = 0x402;
    static final int TCP_CONNECT = 0x501, TCP_DISCONNECT = 0x502, TCP_DATA = 0x503, TCP_END = 0x504;
    static final int REST_IN = 0, REST_OUT = 2;

    /** One message from the camera: its type, and its body after the type. */
    static final class Msg {
        int type;
        byte[] body;
    }

    static void sendMsg(UsbPtp p, int type, byte[] body) throws IOException {
        byte[] data = new byte[2 + body.length];
        data[0] = (byte) (type >> 8);
        data[1] = (byte) type;
        System.arraycopy(body, 0, data, 2, body.length);
        ByteBuffer info = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN);
        info.putInt(0).putShort((short) INFO_MAGIC).putShort((short) 0).putInt(data.length);
        UsbPtp.Result r;
        int tries = 0;
        do { r = p.send(OC_SendProxyMessageInfo, new int[0], info.array()); } while (r.code == RC_SonyBusy && ++tries < 100 && pause(50));
        if (!r.ok()) throw new IOException("The camera's installer didn't take a message (0x" + Integer.toHexString(r.code) + ")");
        tries = 0;
        do { r = p.send(OC_SendProxyMessage, new int[0], data); } while (r.code == RC_SonyBusy && ++tries < 100 && pause(50));
        if (!r.ok()) throw new IOException("The camera's installer didn't take a message (0x" + Integer.toHexString(r.code) + ")");
    }

    /** The next message, or null if the camera has nothing to say right now. */
    static Msg receiveMsg(UsbPtp p) throws IOException {
        UsbPtp.Result r = p.read(OC_GetProxyMessageInfo, new int[] { 0 }, null, null);
        if (!r.ok() || r.data == null || r.data.length < 12) throw new IOException("The camera's installer stopped answering (0x" + Integer.toHexString(r.code) + ")");
        ByteBuffer info = r.buf();
        if ((info.getShort(4) & 0xFFFF) != INFO_MAGIC) throw new IOException("The camera's installer answered in an unknown way");
        int size = info.getInt(8);
        r = p.read(OC_GetProxyMessage, new int[] { 0 }, null, null);
        if (!r.ok() && r.code != RC_NoData) throw new IOException("The camera's installer stopped answering (0x" + Integer.toHexString(r.code) + ")");
        byte[] d = r.data == null ? new byte[0] : r.data;
        int n = Math.min(size, d.length);
        if (n < 2) return null;
        Msg m = new Msg();
        m.type = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF);
        m.body = new byte[n - 2];
        System.arraycopy(d, 2, m.body, 0, n - 2);
        return m;
    }

    /** A common message header (big-endian): version 1, sub-type, size including the 16 bytes. */
    static byte[] common(int subType, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(16 + data.length);
        b.putShort((short) 1).putInt(subType).putInt(16 + data.length).put(new byte[6]).put(data);
        return b.array();
    }

    static byte[] tcp(int subType, int socket, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(4 + data.length);
        b.putInt(socket).put(data);
        return common(subType, b.array());
    }

    static byte[] rest(int subType, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(4 + data.length);
        b.putShort((short) subType).putShort((short) data.length).put(data);
        return b.array();
    }

    // ---------------------------------------------------------------- installing an app

    interface Status { void at(String what, int percent); }

    /**
     * Installs apk on a camera in app install mode. The camera asks "the store" over a TLS
     * connection that the phone carries to its own small server: that server tells it to
     * download and install one app, then hands over the app as an .spk. Blocks until done.
     * Returns null when installed, else why not.
     */
    static String install(UsbPtp p, java.io.File apk, Status status) throws Exception {
        final java.io.File spk = new java.io.File(apk.getParentFile(), "app.spk");
        SpkWriter.write(apk, spk);
        StoreServer store = new StoreServer(spk);
        store.start();
        TlsBridge bridge = null;
        try {
            p.setTimeout(10000);
            for (int i = 0; i < 20 && receiveMsg(p) != null; i++) {} // empty the camera's queue

            // hello: the protocols the phone speaks
            ByteBuffer pr = ByteBuffer.allocate(4 + 2 * 6);
            pr.putInt(2).put("TCPT".getBytes("ISO-8859-1")).putShort((short) 1).put("REST".getBytes("ISO-8859-1")).putShort((short) 0x100);
            sendMsg(p, MSG_COMMON, common(COMMON_START, pr.array()));
            waitFor(p, MSG_COMMON, -1);

            // start the task: an .xpd pointing the camera at "the store"
            byte[] xpd = xpd();
            byte[] req = concat(("POST /task/start REST/1.0\r\nContent-type: application/x-psn-dstartup2\r\n\r\n").getBytes("ISO-8859-1"), xpd);
            sendMsg(p, MSG_REST, rest(REST_OUT, req));
            Msg resp = waitFor(p, MSG_REST, REST_OUT);
            String body = httpBody(restData(resp));
            if (resultCode(body) != 0) return "The camera didn't start the installation: " + body;

            long deadline = System.currentTimeMillis() + 10 * 60000;
            while (System.currentTimeMillis() < deadline) {
                if (bridge != null) { // data from the store to the camera
                    byte[] out = bridge.poll();
                    if (out != null) {
                        if (out.length == 0) {
                            sendMsg(p, MSG_TCP, tcp(TCP_END, bridge.id, ByteBuffer.allocate(10).putShort((short) 1).putInt(1).putInt(0).array()));
                            bridge.close();
                            bridge = null;
                        } else {
                            sendMsg(p, MSG_TCP, tcp(TCP_DATA, bridge.id, concat(ByteBuffer.allocate(4).putInt(out.length).array(), out)));
                        }
                        continue;
                    }
                }
                Msg m = receiveMsg(p);
                if (m == null) { pause(20); continue; }
                if (m.type == MSG_COMMON) {
                    int sub = ByteBuffer.wrap(m.body).getInt(2);
                    if (sub == COMMON_BYE) return "The camera ended the installation";
                    continue;
                }
                if (m.type == MSG_TCP) {
                    ByteBuffer h = ByteBuffer.wrap(m.body);
                    int sub = h.getInt(2), size = h.getInt(6);
                    int sock = h.getInt(16);
                    byte[] rest = new byte[Math.max(0, Math.min(size, m.body.length) - 20)];
                    System.arraycopy(m.body, 20, rest, 0, rest.length);
                    if (sub == TCP_CONNECT) { // the camera opens a connection to "the store": ours
                        if (bridge != null) bridge.close();
                        bridge = new TlsBridge(sock, store.port());
                    } else if (sub == TCP_DATA && bridge != null && bridge.id == sock) {
                        int n = ByteBuffer.wrap(rest).getInt(0);
                        bridge.write(rest, 4, Math.min(n, rest.length - 4));
                    } else if (sub == TCP_DISCONNECT && bridge != null && bridge.id == sock) {
                        bridge.close();
                        bridge = null;
                    }
                    continue;
                }
                if (m.type == MSG_REST) {
                    byte[] data = restData(m);
                    String text = new String(data, "ISO-8859-1");
                    String first = text.split("\r\n", 2)[0];
                    String json = httpBody(data);
                    if (first.contains("/task/progress")) {
                        org.json.JSONObject o = new org.json.JSONObject(json);
                        if (status != null) status.at(o.optString("status text", "Installing"), o.optInt("percent", -1));
                    } else if (first.contains("/task/complete")) {
                        sendMsg(p, MSG_COMMON, common(COMMON_BYE, ByteBuffer.allocate(10).array()));
                        int code = resultCode(json);
                        if (code != 0) return "The camera said: " + new org.json.JSONObject(json).optString("message", "error " + code);
                        return store.sent ? null : "The camera finished without taking the app (" + json + ")";
                    }
                }
            }
            return "The installation took too long";
        } finally {
            if (bridge != null) bridge.close();
            store.stop();
            spk.delete();
        }
    }

    private static Msg waitFor(UsbPtp p, int type, int restType) throws IOException {
        long end = System.currentTimeMillis() + 20000;
        while (System.currentTimeMillis() < end) {
            Msg m = receiveMsg(p);
            if (m == null) { pause(50); continue; }
            if (m.type != type) continue;
            if (type == MSG_COMMON) {
                int sub = ByteBuffer.wrap(m.body).getInt(2);
                if (sub == COMMON_BYE) throw new IOException("The camera ended the installation");
                if (sub == COMMON_HELLO) return m;
                continue;
            }
            if (type == MSG_REST && restType >= 0) {
                int t = ByteBuffer.wrap(m.body).getShort(0);
                if ((restType == REST_IN) != (t == REST_IN)) continue;
            }
            return m;
        }
        throw new IOException("The camera's installer didn't answer");
    }

    private static byte[] restData(Msg m) {
        ByteBuffer b = ByteBuffer.wrap(m.body);
        int size = b.getShort(2) & 0xFFFF;
        byte[] d = new byte[Math.max(0, Math.min(size, m.body.length - 4))];
        System.arraycopy(m.body, 4, d, 0, d.length);
        return d;
    }

    private static String httpBody(byte[] data) throws IOException {
        String s = new String(data, "ISO-8859-1");
        int i = s.indexOf("\r\n\r\n");
        return i < 0 ? "" : s.substring(i + 4);
    }

    private static int resultCode(String json) {
        try { return new org.json.JSONObject(json).optInt("resultCode", -1); } catch (Exception e) { return -1; }
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] c = new byte[a.length + b.length];
        System.arraycopy(a, 0, c, 0, a.length);
        System.arraycopy(b, 0, c, a.length, b.length);
        return c;
    }

    /** The task file: where "the store" is, with the checksum the camera checks. */
    static byte[] xpd() throws Exception {
        String url = "https://www.playmemoriescameraapps.com/";
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(
                "8595e68aa50d25dcc52b4d6e6a62af526efd7523a4cc47e212e82e979728d6f0dd02c7e4e79ddb317d56fea2bd".getBytes("ISO-8859-1"), "HmacSHA256"));
        byte[] h = mac.doFinal(url.getBytes("ISO-8859-1"));
        StringBuilder hex = new StringBuilder();
        for (byte x : h) hex.append(String.format(java.util.Locale.US, "%02x", x & 0xFF));
        return ("[DrmTCD]\nTCD = " + url + "\nTKN = 0\nCIC = " + hex + "\n\n").getBytes("ISO-8859-1");
    }

    // ---------------------------------------------------------------- the phone's side

    /** Carries one TLS connection between the camera (over USB) and the local store server. */
    private static final class TlsBridge {
        final int id;
        private final java.net.Socket s;
        private final java.util.concurrent.LinkedBlockingQueue<byte[]> toCamera = new java.util.concurrent.LinkedBlockingQueue<byte[]>();

        TlsBridge(int id, int port) throws IOException {
            this.id = id;
            s = new java.net.Socket("127.0.0.1", port);
            s.setTcpNoDelay(true);
            Thread t = new Thread(new Runnable() {
                public void run() {
                    byte[] b = new byte[16384];
                    try {
                        InputStream in = s.getInputStream();
                        int n;
                        while ((n = in.read(b)) > 0) toCamera.add(java.util.Arrays.copyOf(b, n));
                    } catch (IOException ignored) {
                    } finally {
                        toCamera.add(new byte[0]); // closed
                    }
                }
            }, "usb-tls");
            t.setDaemon(true);
            t.start();
        }

        byte[] poll() { return toCamera.poll(); }

        void write(byte[] b, int off, int len) throws IOException {
            s.getOutputStream().write(b, off, len);
            s.getOutputStream().flush();
        }

        void close() {
            try { s.close(); } catch (IOException ignored) {}
        }
    }

    /**
     * Stands in for Sony's app store on the phone: answers the camera's first report with
     * "download and install this app", serves the .spk, then answers "nothing more to do".
     */
    static final class StoreServer {
        private final java.io.File spk;
        private javax.net.ssl.SSLServerSocket server;
        volatile String result;
        volatile boolean sent;
        private volatile boolean running;

        StoreServer(java.io.File spk) { this.spk = spk; }

        int port() { return server.getLocalPort(); }

        void start() throws Exception {
            java.security.KeyFactory kf = java.security.KeyFactory.getInstance("RSA");
            java.security.PrivateKey key = kf.generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(android.util.Base64.decode(PmcaCert.KEY, 0)));
            java.security.cert.CertificateFactory cf = java.security.cert.CertificateFactory.getInstance("X.509");
            java.security.cert.Certificate[] chain = new java.security.cert.Certificate[PmcaCert.CHAIN.length];
            for (int i = 0; i < chain.length; i++)
                chain[i] = cf.generateCertificate(new java.io.ByteArrayInputStream(android.util.Base64.decode(PmcaCert.CHAIN[i], 0)));
            final java.security.PrivateKey k = key;
            final java.security.cert.X509Certificate[] x509 = new java.security.cert.X509Certificate[chain.length];
            for (int i = 0; i < chain.length; i++) x509[i] = (java.security.cert.X509Certificate) chain[i];
            javax.net.ssl.KeyManager km = new javax.net.ssl.X509KeyManager() {
                public String[] getClientAliases(String t, java.security.Principal[] i) { return null; }
                public String chooseClientAlias(String[] t, java.security.Principal[] i, java.net.Socket s) { return null; }
                public String[] getServerAliases(String t, java.security.Principal[] i) { return new String[] { "store" }; }
                public String chooseServerAlias(String t, java.security.Principal[] i, java.net.Socket s) { return "store"; }
                public java.security.cert.X509Certificate[] getCertificateChain(String a) { return x509; }
                public java.security.PrivateKey getPrivateKey(String a) { return k; }
            };
            javax.net.ssl.SSLContext ctx = javax.net.ssl.SSLContext.getInstance("TLS");
            ctx.init(new javax.net.ssl.KeyManager[] { km }, null, null);
            server = (javax.net.ssl.SSLServerSocket) ctx.getServerSocketFactory().createServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"));
            // the camera's installer is from 2014: let it use the old protocol versions it knows
            try { server.setEnabledProtocols(server.getSupportedProtocols()); } catch (Throwable ignored) {}
            try { server.setEnabledCipherSuites(server.getSupportedCipherSuites()); } catch (Throwable ignored) {}
            running = true;
            Thread t = new Thread(new Runnable() {
                public void run() {
                    while (running) {
                        try {
                            final java.net.Socket c = server.accept();
                            new Thread(new Runnable() { public void run() { serve(c); } }, "usb-store-conn").start();
                        } catch (Throwable e) {
                            if (!running) return;
                        }
                    }
                }
            }, "usb-store");
            t.setDaemon(true);
            t.start();
        }

        void stop() {
            running = false;
            try { if (server != null) server.close(); } catch (Throwable ignored) {}
        }

        /** One HTTP/1.0 request per connection, like the server the camera knows. */
        private void serve(java.net.Socket c) {
            try {
                c.setSoTimeout(60000);
                InputStream in = new java.io.BufferedInputStream(c.getInputStream());
                OutputStream out = new java.io.BufferedOutputStream(c.getOutputStream(), 65536);
                String line = readLine(in);
                if (line == null) return;
                int length = 0;
                String h;
                while ((h = readLine(in)) != null && h.length() > 0)
                    if (h.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) length = Integer.parseInt(h.substring(15).trim());
                byte[] body = new byte[length];
                int got = 0, n;
                while (got < length && (n = in.read(body, got, length - got)) > 0) got += n;
                if (line.startsWith("POST")) {
                    String reply = result == null && !sent
                            ? "{\"actions\": [{\"command\": \"dlandinstall\", \"args\": \"https://127.0.0.1/\", \"attrs\": [{\"attrname\": \"appname\", \"attrvalue\": \"app\"}]}]}"
                            : "{\"actions\": []}";
                    result = new String(body, "ISO-8859-1");
                    byte[] r = reply.getBytes("ISO-8859-1");
                    head(out, "application/vnd.sony.spk.package-archive", r.length, null);
                    out.write(r);
                } else { // GET: the app
                    head(out, "application/vnd.sony.spk.package-archive", spk.length(), "app.1.spk");
                    java.io.FileInputStream f = new java.io.FileInputStream(spk);
                    try {
                        byte[] b = new byte[65536];
                        while ((n = f.read(b)) > 0) out.write(b, 0, n);
                    } finally {
                        f.close();
                    }
                    sent = true;
                }
                out.flush();
            } catch (Throwable ignored) {
            } finally {
                try { c.close(); } catch (IOException ignored) {}
            }
        }

        private static void head(OutputStream out, String type, long length, String file) throws IOException {
            StringBuilder b = new StringBuilder("HTTP/1.0 200 OK\r\nConnection: Keep-Alive\r\nContent-Type: ").append(type)
                    .append("\r\nContent-Length: ").append(length).append("\r\n");
            if (file != null) b.append("Content-Disposition: attachment;filename=\"").append(file).append("\"\r\n");
            b.append("\r\n");
            out.write(b.toString().getBytes("ISO-8859-1"));
        }

        private static String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int c;
            while ((c = in.read()) >= 0) {
                if (c == '\n') break;
                if (c != '\r') b.write(c);
                if (b.size() > 8192) throw new IOException("line too long");
            }
            return c < 0 && b.size() == 0 ? null : b.toString("ISO-8859-1");
        }
    }

    /** Sony's .spk app package, the only thing the camera's installer takes (same as the camera app's Spk). */
    static final class SpkWriter {
        private static final String HEADER =
                "MXNwawAAAAAAAQAAfik1FCXsgsYe8dc2r63CgJZqLa3VP/7j1V5givrUOVGFOhvp42JlsFweQ0WsSRnWye9OAh9Yv4Xk"
              + "hRw8sr0UQW0mFSYpZSMllmS+isJHf3vW0cFiryhsZaf1ehgA5InPJPxY+wQfKeoQP1/KPrmWuq+O6iz9ZDG7dl3O2BEL"
              + "NB220xPcQKgqbiE0Jy46o8dXC4DV0ddTPy788/8KAPkWkYR0FwBdqEH9KQasfgdn+vu7Hn6g4cdoKKzmb91ElQZgnMYE"
              + "yKvxHZQUp8spbZOEGzoGLAXlo/NAVW3CXmwORnRmJC/0M8wgDvnynZu99iJyEu9AvEPLdLHfAr4xU6M0og==";
        private static final String KEY = "wwGv0i3bpMCQ7KRiWOS/sQ==";
        private static final int BLOCK = 0x100000;

        static void write(java.io.File apk, java.io.File spk) throws Exception {
            javax.crypto.Cipher aes = javax.crypto.Cipher.getInstance("AES/ECB/PKCS5Padding");
            aes.init(javax.crypto.Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(android.util.Base64.decode(KEY, 0), "AES"));
            InputStream in = new java.io.FileInputStream(apk);
            OutputStream out = new java.io.FileOutputStream(spk);
            try {
                out.write(android.util.Base64.decode(HEADER, 0));
                byte[] block = new byte[BLOCK];
                while (true) {
                    int fill = 0, n;
                    while (fill < BLOCK && (n = in.read(block, fill, BLOCK - fill)) > 0) fill += n;
                    if (fill == 0) break;
                    out.write(aes.doFinal(block, 0, fill));
                    if (fill < BLOCK) break;
                }
            } finally {
                in.close();
                out.close();
            }
        }
    }
}
