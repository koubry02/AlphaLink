package com.instanttransfer.phone;

import java.io.*;
import java.net.*;
import javax.net.ssl.*;

/**
 * The phone's stand-in for Sony's app store, used when installing AlphaLink on the camera over
 * USB: TLS with the bundled certificate, the camera's first report answered with "install this",
 * the app served as an .spk, later reports answered with nothing to do. Also prints the task file.
 */
public class UsbStoreTest {
    public static void main(String[] args) throws Exception {
        File apk = new File(args[0]), spk = new File(args[1]);
        SonyUsb.SpkWriter.write(apk, spk);
        SonyUsb.StoreServer s = new SonyUsb.StoreServer(spk);
        s.start();
        String first = post(s.port(), "{\"deviceinfo\":{}}");
        if (!first.contains("dlandinstall")) throw new AssertionError("first answer: " + first);
        byte[] got = get(s.port());
        byte[] want = readAll(new FileInputStream(spk));
        if (!java.util.Arrays.equals(got, want)) throw new AssertionError("spk differs: " + got.length + " vs " + want.length);
        String again = post(s.port(), "{\"done\":1}");
        if (!again.contains("\"actions\": []")) throw new AssertionError("second answer: " + again);
        if (!s.sent || s.result == null) throw new AssertionError("not marked sent");
        s.stop();
        System.out.println("store ok: TLS " + proto + ", " + cipher + ", spk " + got.length + " bytes");
        System.out.print(new String(SonyUsb.xpd(), "ISO-8859-1"));
    }

    static String proto, cipher;

    static SSLSocket open(int port) throws Exception {
        SSLContext c = SSLContext.getInstance("TLS");
        c.init(null, new TrustManager[] { new X509TrustManager() {
            public void checkClientTrusted(java.security.cert.X509Certificate[] x, String a) {}
            public void checkServerTrusted(java.security.cert.X509Certificate[] x, String a) {}
            public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
        } }, null);
        SSLSocket so = (SSLSocket) c.getSocketFactory().createSocket("127.0.0.1", port);
        so.startHandshake();
        proto = so.getSession().getProtocol();
        cipher = so.getSession().getCipherSuite();
        return so;
    }

    static String post(int port, String body) throws Exception {
        SSLSocket so = open(port);
        OutputStream o = so.getOutputStream();
        o.write(("POST / HTTP/1.1\r\nHost: www.playmemoriescameraapps.com\r\nContent-Length: " + body.length() + "\r\n\r\n" + body).getBytes("ISO-8859-1"));
        o.flush();
        String r = new String(readAll(so.getInputStream()), "ISO-8859-1");
        so.close();
        return r;
    }

    static byte[] get(int port) throws Exception {
        SSLSocket so = open(port);
        so.getOutputStream().write("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".getBytes("ISO-8859-1"));
        byte[] all = readAll(so.getInputStream());
        so.close();
        String head = new String(all, 0, Math.min(all.length, 400), "ISO-8859-1");
        if (!head.contains("app.1.spk")) throw new AssertionError("no file name: " + head);
        int i = head.indexOf("\r\n\r\n") + 4;
        return java.util.Arrays.copyOfRange(all, i, all.length);
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toByteArray();
    }
}
