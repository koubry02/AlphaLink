package com.instanttransfer.phone;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Joins the camera's DIRECT-xxxx Wi-Fi with WifiNetworkSpecifier (Android 10+: no internet,
 * the phone keeps mobile data for everything else) and talks HTTP to the camera app.
 *
 * Built against an older android.jar, so API 26+ calls go through reflection.
 */
public class CameraLink {
    public interface Listener {
        void onLinkUp();
        void onLinkDown(String reason);
    }

    public static final String HOST = "192.168.122.1";
    public static final String BASE = "http://" + HOST + ":8080";

    private final ConnectivityManager cm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Listener listener;
    private volatile Network network;
    /** Camera found on the same network as the phone (hotspot or home Wi-Fi), or null. */
    private volatile String lanHost;
    private ConnectivityManager.NetworkCallback callback;

    public CameraLink(Context context) {
        cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    public boolean isUp() {
        return network != null || lanHost != null;
    }

    /** True when the camera is reached over the phone's own network (background mode). */
    public boolean isLan() {
        return lanHost != null;
    }

    /** The camera's address: its direct Wi-Fi, or where background mode found it. */
    public String host() {
        String h = lanHost;
        return h != null ? h : HOST;
    }

    /** Talks to the camera at this address on the phone's current network, without joining anything. */
    public void useLan(String ip) {
        if (network != null || callback != null) disconnect();
        lanHost = ip;
    }

    public void leaveLan() {
        lanHost = null;
    }

    /**
     * @param prefixMatch match any DIRECT-... network instead of the exact SSID (fallback when the
     *                    name on the NFC tag differs slightly from the one the camera broadcasts)
     */
    public void connect(String ssid, String password, boolean prefixMatch, Listener l) {
        disconnect();
        listener = l;
        try {
            Class<?> b = Class.forName("android.net.wifi.WifiNetworkSpecifier$Builder");
            Object builder = b.getConstructor().newInstance();
            if (prefixMatch) {
                android.os.PatternMatcher pm = new android.os.PatternMatcher("DIRECT-", android.os.PatternMatcher.PATTERN_PREFIX);
                b.getMethod("setSsidPattern", android.os.PatternMatcher.class).invoke(builder, pm);
            } else {
                b.getMethod("setSsid", String.class).invoke(builder, ssid);
            }
            b.getMethod("setWpa2Passphrase", String.class).invoke(builder, password);
            Object spec = b.getMethod("build").invoke(builder);

            NetworkRequest.Builder rb = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            Class<?> specClass = Class.forName("android.net.NetworkSpecifier");
            Method set = NetworkRequest.Builder.class.getMethod("setNetworkSpecifier", specClass);
            set.invoke(rb, spec);
            NetworkRequest request = rb.build();

            callback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network n) {
                    network = n;
                    cm.bindProcessToNetwork(n);
                    post(true, null);
                }

                @Override
                public void onLost(Network n) {
                    network = null;
                    cm.bindProcessToNetwork(null);
                    // the request is over: nothing is being joined any more, so reconnecting isn't held back
                    try { cm.unregisterNetworkCallback(this); } catch (Exception ignored) {}
                    if (callback == this) callback = null;
                    post(false, "Camera Wi-Fi lost");
                }

                // API 26+; overrides at runtime even though the compile-time jar doesn't have it
                public void onUnavailable() {
                    try { cm.unregisterNetworkCallback(this); } catch (Exception ignored) {}
                    if (callback == this) callback = null; // the request is over: a new one may be made
                    post(false, "Could not join " + "camera Wi-Fi (declined or not in range)");
                }
            };
            cm.requestNetwork(request, callback, 30000); // gives up after 30 s (onUnavailable), so the app can try again
        } catch (Exception e) {
            Throwable t = e instanceof java.lang.reflect.InvocationTargetException ? e.getCause() : e;
            post(false, "Wi-Fi request failed: " + t);
        }
    }

    /** A join is asked for and still waiting on Android. */
    public boolean joining() { return callback != null && network == null; }

    public void disconnect() {
        if (callback != null) {
            try {
                cm.unregisterNetworkCallback(callback);
            } catch (Exception ignored) {}
            callback = null;
        }
        if (network != null) {
            cm.bindProcessToNetwork(null);
            network = null;
        }
    }

    private void post(final boolean up, final String reason) {
        main.post(new Runnable() {
            public void run() {
                if (listener == null) return;
                if (up) listener.onLinkUp(); else listener.onLinkDown(reason);
            }
        });
    }

    // ---------------------------------------------------------------- HTTP

    /** Puts a UDP socket on the camera's Wi-Fi (the process is bound too; this makes it explicit). */
    public void bind(java.net.DatagramSocket s) throws IOException {
        Network n = network;
        if (n != null) n.bindSocket(s);
    }

    /**
     * The Wi-Fi link rate in Mbit/s as the radio reports it, or -1. API 29+:
     * NetworkCapabilities.getTransportInfo() is the WifiInfo of a WifiNetworkSpecifier network.
     */
    public int linkSpeedMbps() {
        Network n = network;
        if (n == null) return -1;
        try {
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null) return -1;
            Object info = NetworkCapabilities.class.getMethod("getTransportInfo").invoke(caps);
            if (info == null) return -1;
            int rx = -1, tx = -1;
            try { rx = (Integer) info.getClass().getMethod("getRxLinkSpeedMbps").invoke(info); } catch (Exception ignored) {}
            try { tx = (Integer) info.getClass().getMethod("getLinkSpeed").invoke(info); } catch (Exception ignored) {}
            return rx > 0 ? rx : tx; // the phone mostly receives, so the receive rate is the one that matters
        } catch (Exception e) {
            return -1;
        }
    }

    public HttpURLConnection open(String path, int readTimeoutMs) throws IOException {
        URL url = new URL("http://" + host() + ":8080" + path);
        Network n = network;
        HttpURLConnection c = (HttpURLConnection) (n != null ? n.openConnection(url) : url.openConnection());
        c.setConnectTimeout(6000);
        c.setReadTimeout(readTimeoutMs);
        c.setUseCaches(false);
        return c;
    }

    public byte[] get(String path, int readTimeoutMs) throws IOException {
        HttpURLConnection c = open(path, readTimeoutMs);
        try {
            int code = c.getResponseCode();
            if (code != 200)
                throw new IOException("HTTP " + code + " for " + path);
            return readAll(c.getInputStream()); // read to the end and closed: the connection stays alive for reuse
        } catch (IOException e) {
            c.disconnect();
            throw e;
        }
    }

    /** Like get(), and hands back the X-Orientation header the camera sends with previews (or 1). */
    public byte[] get(String path, int readTimeoutMs, int[] orientation) throws IOException {
        HttpURLConnection c = open(path, readTimeoutMs);
        try {
            int code = c.getResponseCode();
            if (code != 200)
                throw new IOException("HTTP " + code + " for " + path);
            String o = c.getHeaderField("X-Orientation");
            try { orientation[0] = o == null ? 1 : Integer.parseInt(o.trim()); } catch (NumberFormatException e) { orientation[0] = 1; }
            return readAll(c.getInputStream());
        } catch (IOException e) {
            c.disconnect();
            throw e;
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(64 * 1024);
        byte[] buf = new byte[64 * 1024];
        int n;
        try {
            while ((n = in.read(buf)) > 0)
                bos.write(buf, 0, n);
        } finally {
            in.close();
        }
        return bos.toByteArray();
    }
}
