package com.instanttransfer;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Starts and stops BackgroundMain, the part of AlphaLink that keeps running after the app exits. */
final class Background {
    private Background() {}

    /** The local server's /api/info, or null if nothing answers. */
    static String info() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + PhotoServer.PORT + "/api/info").openConnection();
            c.setConnectTimeout(400);
            c.setReadTimeout(1500);
            InputStream in = c.getInputStream();
            byte[] buf = new byte[2048];
            int n = in.read(buf);
            in.close();
            return n > 0 ? new String(buf, 0, n, "UTF-8") : "";
        } catch (Exception e) {
            return null;
        }
    }

    static boolean running() {
        String i = info();
        return i != null && i.contains("\"background\"");
    }

    /** Starts the service unless it runs already. Returns a short status line. */
    static String start(Context c, int idleMinutes) { return start(c, idleMinutes, ""); }

    /** phones: addresses to say hello to (the network's router and DHCP server: on a phone's hotspot, the phone). */
    static String start(Context c, int idleMinutes, String phones) {
        try {
            if (running()) return "already running";
            File bin = new File(c.getFilesDir(), "allaunch");
            InputStream in = c.getAssets().open("allaunch");
            OutputStream out = new FileOutputStream(bin);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            in.close();
            Runtime.getRuntime().exec(new String[] { "chmod", "755", bin.getPath() }).waitFor();

            // the app's own environment, plus the APK as class path for app_process
            List<String> env = new ArrayList<String>();
            for (Map.Entry<String, String> e : System.getenv().entrySet())
                if (!e.getKey().equals("CLASSPATH")) env.add(e.getKey() + "=" + e.getValue());
            env.add("CLASSPATH=" + c.getPackageCodePath());
            String log = new File(c.getFilesDir(), "background.log").getPath();
            Process p = Runtime.getRuntime().exec(new String[] {
                    bin.getPath(), log, "/system/bin/app_process", "/system/bin",
                    "com.instanttransfer.BackgroundMain", String.valueOf(idleMinutes), phones == null || phones.length() == 0 ? "-" : phones
            }, env.toArray(new String[env.size()]));
            p.waitFor();
            for (int i = 0; i < 40; i++) { // app_process needs a few seconds on this CPU
                if (running()) return "started";
                Thread.sleep(250);
            }
            return "did not start (see background.log)";
        } catch (Throwable t) {
            Log.e("background start failed", t);
            return "failed: " + t.getMessage();
        }
    }

    /**
     * Stops a running service and makes sure it's gone (the camera app needs its ports), within
     * about 3 s: asks first, then ends the process. Call off the main thread.
     */
    static void stopAndWait() {
        stop(true);
        for (int i = 0; i < 12; i++) {
            if (!answers(250)) return;
            try { Thread.sleep(150); } catch (InterruptedException ignored) {}
        }
        Log.i("Background didn't stop when asked: ending it");
        java.io.File[] procs = new java.io.File("/proc").listFiles();
        if (procs != null) for (java.io.File p : procs) {
            try {
                int pid = Integer.parseInt(p.getName());
                byte[] b = new byte[512];
                java.io.FileInputStream in = new java.io.FileInputStream(new java.io.File(p, "cmdline"));
                int n = in.read(b);
                in.close();
                if (n > 0 && new String(b, 0, n, "ISO-8859-1").contains("com.instanttransfer.BackgroundMain")) {
                    android.os.Process.killProcess(pid);
                    Log.i("Ended background process " + pid);
                }
            } catch (Throwable ignored) {}
        }
        for (int i = 0; i < 10 && answers(250); i++) try { Thread.sleep(150); } catch (InterruptedException ignored) {}
    }

    private static boolean answers(int ms) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + PhotoServer.PORT + "/api/info").openConnection();
            c.setConnectTimeout(ms);
            c.setReadTimeout(ms * 2);
            c.getInputStream().close();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Asks a running service to stop. It turns Wi-Fi off unless keepWifi. */
    static void stop() { stop(false); }

    static void stop(boolean keepWifi) { stop(keepWifi, 400, 1500); }

    /** As stop, with the given timeouts. Never throws. */
    static void stop(boolean keepWifi, int connectMs, int readMs) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + PhotoServer.PORT + "/api/stop" + (keepWifi ? "?wifi=keep" : "")).openConnection();
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);
            c.getInputStream().close();
        } catch (Throwable ignored) {}
    }
}
