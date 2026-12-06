package com.instanttransfer.phone;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

/**
 * The phone's own small hotspot for "Send as you shoot". Android lets an app start a hotspot
 * just for itself (no internet sharing) and read its name and password, so AlphaLink hands
 * them to the camera: nothing to type. The camera only sees 2.4 GHz and WPA2.
 */
final class Hotspot {
    private Hotspot() {}

    interface Done { void done(String ssid, String pass, String error); }

    private static WifiManager.LocalOnlyHotspotReservation reservation;
    private static String ssid, pass;
    /** The phone's own address on its hotspot, and the network's prefix length, once known. */
    static volatile String ip;
    static volatile int prefix;
    static volatile String iface; // the hotspot's network interface, for the status line

    /** Every IPv4 address the phone has now, as "interface/address". */
    private static java.util.Set<String> addresses() {
        java.util.Set<String> out = new java.util.HashSet<String>();
        try {
            for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces()))
                for (java.net.InterfaceAddress ia : ni.getInterfaceAddresses())
                    if (ia.getAddress() instanceof java.net.Inet4Address && ia.getAddress().isSiteLocalAddress())
                        out.add(ni.getName() + "/" + ia.getAddress().getHostAddress() + "/" + ia.getNetworkPrefixLength());
        } catch (Exception ignored) {}
        return out;
    }

    /** Waits up to 5 s for the hotspot's own address: the one that wasn't there before it started. */
    private static void findAddress(java.util.Set<String> before) {
        ip = null;
        for (int i = 0; i < 20 && ip == null; i++) {
            for (String a : addresses()) {
                if (before.contains(a)) continue;
                String name = a.substring(0, a.indexOf('/')).toLowerCase(java.util.Locale.US);
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun") || name.startsWith("v4-")) continue;
                String[] f = a.split("/");
                iface = f[0];
                prefix = Integer.parseInt(f[2]);
                ip = f[1];
                break;
            }
            if (ip == null) try { Thread.sleep(250); } catch (InterruptedException e) { return; }
        }
    }

    static boolean on() { return reservation != null; }

    /** The hotspot's name while it runs, else null. */
    static String name() { return reservation != null ? ssid : null; }

    static void start(Context c, final Done d) {
        if (reservation != null) { d.done(ssid, pass, null); return; }
        WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        final java.util.Set<String> before = addresses();
        final Handler main = new Handler(Looper.getMainLooper());
        try {
            wm.startLocalOnlyHotspot(new WifiManager.LocalOnlyHotspotCallback() {
                @Override
                public void onStarted(WifiManager.LocalOnlyHotspotReservation r) {
                    String err = null, s = null, p = null;
                    try {
                        Object conf = r.getClass().getMethod("getSoftApConfiguration").invoke(r);
                        s = (String) conf.getClass().getMethod("getSsid").invoke(conf);
                        p = (String) conf.getClass().getMethod("getPassphrase").invoke(conf);
                        int band = (Integer) conf.getClass().getMethod("getBand").invoke(conf);
                        int sec = (Integer) conf.getClass().getMethod("getSecurityType").invoke(conf);
                        if ((band & 1) == 0) err = "This phone made a 5 GHz hotspot. The camera only sees 2.4 GHz: use Home Wi-Fi instead";
                        else if (sec == 3) err = "This phone's hotspot uses WPA3 only, which the camera can't join: use Home Wi-Fi instead";
                    } catch (Throwable t) {
                        try { // before Android 11
                            android.net.wifi.WifiConfiguration w = r.getWifiConfiguration();
                            s = w.SSID; p = w.preSharedKey;
                        } catch (Throwable t2) { err = "Couldn't read the hotspot's name"; }
                    }
                    if (s != null) s = s.replace("\"", "");
                    if (err != null || s == null || p == null) {
                        r.close();
                        d.done(null, null, err != null ? err : "This hotspot has no password the camera can use");
                        return;
                    }
                    reservation = r;
                    ssid = s;
                    pass = p;
                    final String fs = s, fp = p;
                    new Thread(new Runnable() {
                        public void run() {
                            findAddress(before);
                            main.post(new Runnable() { public void run() { d.done(fs, fp, null); } });
                        }
                    }, "hotspot-address").start();
                }

                @Override
                public void onStopped() { reservation = null; }

                @Override
                public void onFailed(int reason) {
                    d.done(null, null, reason == 3 /* incompatible mode */
                            ? "Turn off the phone's normal hotspot first"
                            : reason == 2 /* tethering disallowed */ ? "This phone doesn't allow a hotspot right now"
                            : "Couldn't start the phone's hotspot (" + reason + ")");
                }
            }, new Handler(Looper.getMainLooper()));
        } catch (SecurityException e) {
            d.done(null, null, "AlphaLink needs the Nearby devices permission for this");
        } catch (Throwable t) {
            d.done(null, null, "Couldn't start the phone's hotspot: " + t.getMessage());
        }
    }

    /** An address for the camera on the hotspot (the phone's /24, host 249), or null if unknown. */
    static String cameraAddress() {
        String me = ip;
        if (me == null || prefix < 16 || prefix > 24) return null;
        int dot = me.lastIndexOf('.');
        return me.substring(0, dot + 1) + (me.endsWith(".249") ? "248" : "249");
    }

    static String mask() {
        long m = prefix <= 0 ? 0 : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        return (m >> 24 & 255) + "." + (m >> 16 & 255) + "." + (m >> 8 & 255) + "." + (m & 255);
    }

    static void stop() {
        ip = null;
        if (reservation != null) try { reservation.close(); } catch (Throwable ignored) {}
        reservation = null;
    }
}
