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

    static boolean on() { return reservation != null; }

    /** The hotspot's name while it runs, else null. */
    static String name() { return reservation != null ? ssid : null; }

    static void start(Context c, final Done d) {
        if (reservation != null) { d.done(ssid, pass, null); return; }
        WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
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
                    d.done(s, p, null);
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

    static void stop() {
        if (reservation != null) try { reservation.close(); } catch (Throwable ignored) {}
        reservation = null;
    }
}
