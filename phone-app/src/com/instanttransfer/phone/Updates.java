package com.instanttransfer.phone;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.ConnectivityManager;
import android.net.Network;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Updates from the project's GitHub releases: the phone app installs through Android's installer
 * (it asks once to allow it), and the camera app is downloaded here and sent to the camera over
 * its Wi-Fi when it's connected.
 */
final class Updates {
    static final String REPO = "koubry02/AlphaLink";
    private static final long EVERY_MS = 24 * 3600 * 1000L;

    static final class Release {
        String tag, version, notes, phoneUrl, cameraUrl, page;
    }

    private Updates() {}

    /** "4.0.1" > "4.0": compares dotted numbers. */
    static int compare(String a, String b) {
        String[] x = clean(a).split("\\."), y = clean(b).split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    private static String clean(String v) { return v == null ? "0" : v.replaceAll("^[^0-9]*", ""); }
    private static int num(String s) { try { return Integer.parseInt(s.replaceAll("[^0-9].*$", "")); } catch (Exception e) { return 0; } }

    static String installedVersion(Context c) {
        try { String v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; return v == null ? "0" : v; } catch (Exception e) { return "0"; }
    }

    /**
     * A network that really reaches the internet (Android checked it): never the camera's Wi-Fi,
     * which has none. Null if there's no such network right now.
     */
    static Network internet(Context c) {
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return null;
        Network bound = cm.getBoundNetworkForProcess();
        Network act = cm.getActiveNetwork();
        if (act != null && !act.equals(bound) && ok(cm, act)) return act;
        for (Network k : cm.getAllNetworks()) if (!k.equals(bound) && ok(cm, k)) return k;
        return null;
    }

    private static boolean ok(ConnectivityManager cm, Network n) {
        android.net.NetworkCapabilities cap = cm.getNetworkCapabilities(n);
        return cap != null && cap.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && cap.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    /** The internet network, not the camera's Wi-Fi the app is bound to. */
    static HttpURLConnection open(Context c, String url) throws Exception {
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network n = internet(c);
        HttpURLConnection h = (HttpURLConnection) (n != null ? n.openConnection(new URL(url)) : new URL(url).openConnection());
        h.setConnectTimeout(10000);
        h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "AlphaLink");
        h.setInstanceFollowRedirects(true);
        return h;
    }

    /** The latest release, or null (offline, or no release yet). */
    static Release latest(Context c) {
        try {
            HttpURLConnection h = open(c, "https://api.github.com/repos/" + REPO + "/releases/latest");
            h.setRequestProperty("Accept", "application/vnd.github+json");
            if (h.getResponseCode() != 200) return null;
            JSONObject o = new JSONObject(new String(readAll(h.getInputStream()), "UTF-8"));
            Release r = new Release();
            r.tag = o.optString("tag_name");
            r.version = clean(o.optString("name").replaceAll("^[^0-9]*", "").length() > 0 ? o.optString("name") : r.tag);
            if (r.version.equals("0") || !r.version.matches("[0-9.]+")) r.version = clean(r.tag);
            r.notes = o.optString("body", "");
            r.page = o.optString("html_url");
            JSONArray as = o.optJSONArray("assets");
            if (as != null)
                for (int i = 0; i < as.length(); i++) {
                    JSONObject a = as.getJSONObject(i);
                    String n = a.optString("name");
                    if (n.equals("AlphaLink-phone.apk")) r.phoneUrl = a.optString("browser_download_url");
                    if (n.equals("AlphaLink-camera.apk")) r.cameraUrl = a.optString("browser_download_url");
                }
            Hub.store.setStr("update.checked", String.valueOf(System.currentTimeMillis()));
            Hub.store.setStr("update.version", r.version);
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    static boolean due(Store s) {
        String t = s.str("update.checked");
        try { return t == null || System.currentTimeMillis() - Long.parseLong(t) > EVERY_MS; } catch (Exception e) { return true; }
    }

    static File download(Context c, String url, String name) throws Exception {
        File f = new File(ShareProvider.dir(c), name), tmp = new File(ShareProvider.dir(c), name + ".part");
        HttpURLConnection h = open(c, url);
        h.setReadTimeout(60000);
        if (h.getResponseCode() != 200) throw new java.io.IOException("Download failed (" + h.getResponseCode() + ")");
        InputStream in = h.getInputStream();
        OutputStream out = new FileOutputStream(tmp);
        try {
            byte[] b = new byte[64 * 1024];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        } finally {
            out.close();
            in.close();
        }
        if (!tmp.renameTo(f)) throw new java.io.IOException("Couldn't save the download");
        return f;
    }

    /** The camera APK of a release, kept here so it can go to the camera with no internet. */
    static File cameraApk(Context c) {
        File f = new File(ShareProvider.dir(c), "AlphaLink-camera.apk");
        return f.exists() ? f : null;
    }

    /**
     * Installs a downloaded phone APK through Android's installer. The result comes back to
     * MainActivity as an intent with action INSTALLED.
     */
    static void install(Context c, File apk) throws Exception {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        int id = pi.createSession(p);
        PackageInstaller.Session s = pi.openSession(id);
        try {
            OutputStream out = s.openWrite("AlphaLink", 0, apk.length());
            InputStream in = new java.io.FileInputStream(apk);
            try {
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                s.fsync(out);
            } finally {
                in.close();
                out.close();
            }
            Intent back = new Intent(c, MainActivity.class).setAction(MainActivity.INSTALLED);
            android.app.PendingIntent pend = android.app.PendingIntent.getActivity(c, 3, back,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | 0x02000000 /* FLAG_MUTABLE */);
            s.commit(pend.getIntentSender());
        } finally {
            s.close();
        }
    }

    /** Sends the camera APK to the connected camera. Returns the camera's answer for the user. */
    static String pushToCamera(CameraLink link, File apk) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL("http://" + link.host() + ":8080/api/update").openConnection();
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setConnectTimeout(5000);
            h.setReadTimeout(60000);
            h.setFixedLengthStreamingMode(apk.length());
            h.setRequestProperty("Content-Type", "application/vnd.android.package-archive");
            OutputStream out = h.getOutputStream();
            InputStream in = new java.io.FileInputStream(apk);
            try {
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            } finally {
                in.close();
                out.close();
            }
            int code = h.getResponseCode();
            if (code == 405 || code == 404) return "The camera's AlphaLink is older than 4.0 and can't take updates over Wi-Fi. Install 4.0 on it once with the computer";
            if (code != 200) return "The camera turned the update down (" + code + ")";
            JSONObject o = new JSONObject(new String(readAll(h.getInputStream()), "UTF-8"));
            return o.optString("message", o.optBoolean("ok") ? "Installing on the camera" : "The camera couldn't install it");
        } catch (Exception e) {
            return "Couldn't send the update: " + e.getMessage();
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        try { while ((n = in.read(b)) > 0) o.write(b, 0, n); } finally { in.close(); }
        return o.toByteArray();
    }
}
