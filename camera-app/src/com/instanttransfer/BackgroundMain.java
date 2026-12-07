package com.instanttransfer;

import android.os.Build;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/**
 * AlphaLink's background service. Started by the camera app through the native launcher as
 * its own process (app_process with the APK on the class path), so it keeps running after the
 * app exits while you shoot normally.
 *
 * It serves the same HTTP and fast-transfer protocols as the app, watches the card for new
 * shots, and announces itself on the network so the phone can find it on a hotspot or a home
 * Wi-Fi. It stops when the phone asks, after the idle time with nothing happening, or when
 * the camera is switched off.
 */
public final class BackgroundMain {
    static final int BEACON_PORT = 8093;
    private static final long SCAN_MS = 2000;

    private static volatile long lastActivity = System.currentTimeMillis();
    private static volatile boolean stopping = false;
    private static volatile PhotoServer server;
    private static String[] phones = new String[0];
    private static volatile long phoneSeenAt;
    static final int HELLO_PORT = 8094;

    /**
     * Says hello to the phone over TCP (port 8094): gets through where a phone's hotspot drops
     * broadcasts. The phone then talks to the address the hello came from. True if it answered.
     */
    static boolean hello(String phone, String what) {
        return helloWhy(phone, what) == null;
    }

    /** As hello; null if the phone answered, else why not, in words. */
    static String helloWhy(String phone, String what) {
        java.net.Socket s = new java.net.Socket();
        try {
            s.connect(new java.net.InetSocketAddress(phone, HELLO_PORT), 1500);
            s.setSoTimeout(1500);
            s.getOutputStream().write(("ALPHALINK 2 " + Build.MODEL + " " + what + "\n").getBytes("UTF-8"));
            s.getOutputStream().flush();
            return s.getInputStream().read() == 'K' ? null : "answered, but not as AlphaLink";
        } catch (java.net.SocketTimeoutException e) {
            return "no reply: the phone can't be reached from here";
        } catch (java.net.ConnectException e) {
            String m = String.valueOf(e.getMessage());
            return m.contains("refused") ? "reached the phone, but AlphaLink isn't listening there"
                    : m.contains("unreachable") ? "no route to the phone" : "couldn't connect: " + m;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        } finally {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    public static void main(String[] args) {
        java.io.File files = new java.io.File("/data/data/com.instanttransfer.camera/files");
        Guard.install(files.isDirectory() ? files : null, false); // an error ends its own thread, never this process
        try {
            run(args);
        } catch (Throwable t) { // something went badly wrong: stop cleanly rather than linger half-working
            Guard.record("background", t);
            stop("error: " + t);
        }
    }

    /** Says the same thing to every phone at once, waiting at most ms in all: stopping must never hang. */
    static void helloAll(final String what, long ms) {
        String[] ps = phones;
        if (ps == null || ps.length == 0) return;
        Thread[] ts = new Thread[ps.length];
        for (int i = 0; i < ps.length; i++) {
            final String p = ps[i];
            ts[i] = new Thread(new Runnable() { public void run() { try { hello(p, what); } catch (Throwable ignored) {} } }, "hello");
            ts[i].setDaemon(true);
            ts[i].start();
        }
        long end = System.currentTimeMillis() + ms;
        for (Thread t : ts) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) break;
            try { t.join(left); } catch (InterruptedException ignored) {}
        }
    }

    private static void run(String[] args) {
        long idleMs = (args.length > 0 ? parse(args[0], 10) : 10) * 60000L;
        if (args.length > 1 && !args[1].equals("-")) phones = args[1].split(",");
        Log.i("Background: starting, idle stop after " + idleMs / 60000 + " min");
        Runtime.getRuntime().addShutdownHook(new Thread() { // the camera switching off: tell the phone
            public void run() {
                if (stopping) return;
                helloAll("bye", 800); // the camera waits for this hook: keep it short
            }
        });

        final CardScanner scanner = new CardScanner();
        for (int i = 0; ; i++) { // the card may not be readable yet; give up after 5 minutes
            boolean ok = false;
            try { ok = scanner.scan(); } catch (Throwable t) { Guard.record("background first scan", t); }
            if (ok) break;
            if (i > 150) { stop("the card can't be read"); return; }
            sleep(2000);
        }

        PhotoServer.Listener http = new PhotoServer.Listener() {
            public void onTransfer(String name, long bytes, long millis, boolean compressed) { lastActivity = System.currentTimeMillis(); }
            public void onSending(String name, long sent, long total) { lastActivity = System.currentTimeMillis(); }
            public void onStopped(String name) { lastActivity = System.currentTimeMillis(); }
            public void onClient(String address) {
                lastActivity = System.currentTimeMillis();
                if (!address.startsWith("127.")) phoneSeenAt = lastActivity;
            }
        };
        FastSender.Listener udp = new FastSender.Listener() {
            public void onSending(String name, long sent, long total) { lastActivity = System.currentTimeMillis(); }
            public void onTransfer(String name, long bytes, long millis, boolean compressed) { lastActivity = System.currentTimeMillis(); }
            public void onStopped(String name) { lastActivity = System.currentTimeMillis(); }
        };
        final PhotoServer server = new PhotoServer(scanner, http);
        BackgroundMain.server = server;
        final FastSender fast = new FastSender(scanner, udp);
        server.mode = "background";
        server.onStopRequest = new Runnable() {
            public void run() {
                stop("the phone asked");
            }
        };
        try {
            server.start();
            fast.start();
        } catch (Throwable e) {
            Log.e("Background: ports busy, another copy is running", e);
            server.stop();
            fast.stop();
            System.exit(0);
        }

        Thread beacon = new Thread(new Runnable() {
            public void run() {
                beaconLoop(scanner);
            }
        }, "beacon");
        beacon.setDaemon(true);
        beacon.start();

        long gen = scanner.getGeneration();
        while (!stopping) {
            sleep(SCAN_MS);
            try {
                scanner.scan();
            } catch (Throwable t) {
                Log.e("Background scan", t);
            }
            long g = scanner.getGeneration();
            if (g != gen) {
                gen = g;
                lastActivity = System.currentTimeMillis(); // a new shot keeps the service alive
            }
            if (stopping) break;
            long last = Math.max(lastActivity, server.lastRequestAt);
            if (System.currentTimeMillis() - last > idleMs)
                stop("idle for " + idleMs / 60000 + " min");
        }
    }

    /** Announces the camera every 2 s: "ALPHALINK 2 <model> <generation>" to port 8093. */
    private static void beaconLoop(CardScanner scanner) {
        DatagramSocket s = null;
        try {
            s = new DatagramSocket();
            s.setBroadcast(true);
            InetAddress all = InetAddress.getByName("255.255.255.255");
            while (!stopping) try {
                byte[] msg = ("ALPHALINK 2 " + Build.MODEL + " " + scanner.getGeneration()).getBytes("UTF-8");
                try { // on a phone's hotspot the phone is the router: tell it directly too
                    InetAddress gw = gateway();
                    if (gw != null) s.send(new DatagramPacket(msg, msg.length, gw, BEACON_PORT));
                } catch (Exception ignored) {}
                try {
                    s.send(new DatagramPacket(msg, msg.length, all, BEACON_PORT));
                } catch (Exception e) {
                    // no network yet, or between networks: keep trying
                }
                if (System.currentTimeMillis() - phoneSeenAt > 20000) // the phone isn't talking to us
                    for (String p : phones) {
                        try { s.send(new DatagramPacket(msg, msg.length, InetAddress.getByName(p), BEACON_PORT)); } catch (Exception ignored) {}
                        hello(p, String.valueOf(scanner.getGeneration()));
                    }
                sleep(2000);
            } catch (Throwable t) { // keep announcing whatever happens
                Guard.record("beacon", t);
                sleep(2000);
            }
        } catch (Throwable e) {
            Log.e("Background beacon", e);
        } finally {
            if (s != null) s.close();
        }
    }

    /** The default route's gateway, from /proc/net/route (little-endian hex), or null. */
    private static InetAddress gateway() {
        java.io.BufferedReader r = null;
        try {
            r = new java.io.BufferedReader(new java.io.FileReader("/proc/net/route"));
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.trim().split("\\s+");
                if (f.length > 2 && f[1].equals("00000000") && !f[2].equals("00000000")) {
                    long g = Long.parseLong(f[2], 16);
                    return InetAddress.getByAddress(new byte[] { (byte) g, (byte) (g >> 8), (byte) (g >> 16), (byte) (g >> 24) });
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (r != null) try { r.close(); } catch (Exception ignored) {}
        }
        return null;
    }

    private static synchronized void stop(String why) {
        if (stopping) return;
        stopping = true;
        Log.i("Background: stopping, " + why);
        PhotoServer sv = server;
        try { helloAll("bye", 2500); } catch (Throwable ignored) {} // the phone ends Send as you shoot and connects the usual way
        try { // back to asking networks for an address (the app does it too when it opens)
            Runtime.getRuntime().exec(new String[] { "am", "broadcast", "-a", "com.instanttransfer.STATIC_IP_OFF" }); // no waiting: stopping must never hang
        } catch (Throwable t) {
            Log.e("Background: static IP off", t);
        }
        if (sv == null || !sv.stopKeepsWifi) wifiOff(); // the camera app taking over keeps Wi-Fi for its own
        System.exit(0);
    }

    /** Turns the camera's Wi-Fi off to save battery, through the system service (no Context here). */
    private static void wifiOff() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Object binder = sm.getMethod("getService", String.class).invoke(null, "wifi");
            Class<?> stub = Class.forName("android.net.wifi.IWifiManager$Stub");
            Object wm = stub.getMethod("asInterface", android.os.IBinder.class).invoke(null, binder);
            wm.getClass().getMethod("setWifiEnabled", boolean.class).invoke(wm, false);
            Log.i("Background: Wi-Fi off");
        } catch (Throwable t) {
            Log.e("Background: couldn't turn Wi-Fi off", t);
        }
    }

    private static int parse(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return def;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {}
    }
}
