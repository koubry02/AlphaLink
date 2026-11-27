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

    public static void main(String[] args) {
        long idleMs = (args.length > 0 ? parse(args[0], 10) : 10) * 60000L;
        Log.i("Background: starting, idle stop after " + idleMs / 60000 + " min");

        final CardScanner scanner = new CardScanner();
        while (!scanner.scan()) sleep(2000);

        PhotoServer.Listener http = new PhotoServer.Listener() {
            public void onTransfer(String name, long bytes, long millis, boolean compressed) { lastActivity = System.currentTimeMillis(); }
            public void onSending(String name, long sent, long total) { lastActivity = System.currentTimeMillis(); }
            public void onClient(String address) { lastActivity = System.currentTimeMillis(); }
        };
        FastSender.Listener udp = new FastSender.Listener() {
            public void onSending(String name, long sent, long total) { lastActivity = System.currentTimeMillis(); }
            public void onTransfer(String name, long bytes, long millis, boolean compressed) { lastActivity = System.currentTimeMillis(); }
        };
        final PhotoServer server = new PhotoServer(scanner, http);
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
        } catch (Exception e) {
            Log.e("Background: ports busy, another copy is running", e);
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
            while (!stopping) {
                byte[] msg = ("ALPHALINK 2 " + Build.MODEL + " " + scanner.getGeneration()).getBytes("UTF-8");
                try {
                    s.send(new DatagramPacket(msg, msg.length, all, BEACON_PORT));
                } catch (Exception e) {
                    // no network yet, or between networks: keep trying
                }
                sleep(2000);
            }
        } catch (Exception e) {
            Log.e("Background beacon", e);
        } finally {
            if (s != null) s.close();
        }
    }

    private static synchronized void stop(String why) {
        if (stopping) return;
        stopping = true;
        Log.i("Background: stopping, " + why);
        wifiOff();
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
