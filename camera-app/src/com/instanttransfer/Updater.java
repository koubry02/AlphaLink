package com.instanttransfer;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Installs a newer AlphaLink sent by the phone over Wi-Fi. A normal camera app can't install
 * packages, so this uses whatever the camera allows: the package manager when the app holds
 * INSTALL_PACKAGES, or a root shell when one listens on the camera (OpenMemories Tweak's telnet).
 * With neither, the phone is told to use a computer or the cable.
 */
final class Updater {
    private Updater() {}

    /** Null when the APK is a newer AlphaLink camera app, else why not. */
    static String check(Context ctx, File apk) {
        try {
            PackageManager pm = ctx.getPackageManager();
            PackageInfo in = pm.getPackageArchiveInfo(apk.getPath(), 0);
            if (in == null) return "Not an app package";
            if (!ctx.getPackageName().equals(in.packageName)) return "Not the AlphaLink camera app";
            PackageInfo cur = pm.getPackageInfo(ctx.getPackageName(), 0);
            if (in.versionCode <= cur.versionCode) return "The camera already has this version";
            return null;
        } catch (Throwable t) {
            return "Couldn't read the package: " + t.getMessage();
        }
    }

    /** "packagemanager", "nativeroot", "rootshell", or null when this camera can't install itself. */
    static String method(Context ctx) {
        if (ctx.checkCallingOrSelfPermission("android.permission.INSTALL_PACKAGES") == PackageManager.PERMISSION_GRANTED)
            return "packagemanager";
        // the message-bus route: no open shell needed, works even without Tweak's telnet
        if (RootExec.available(ctx)) {
            String out = RootExec.selfTest(ctx);
            if (out != null && out.contains("uid=0")) return "nativeroot";
        }
        if (rootShell("id", 1500).contains("uid=0")) return "rootshell";
        return null;
    }

    static void install(final Context ctx, final File apk, final String how) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    if (how.equals("packagemanager")) {
                        PackageManager pm = ctx.getPackageManager();
                        Class<?> obs = Class.forName("android.content.pm.IPackageInstallObserver");
                        pm.getClass().getMethod("installPackage", Uri.class, obs, int.class, String.class)
                                .invoke(pm, Uri.fromFile(apk), null, 2 /* INSTALL_REPLACE_EXISTING */, ctx.getPackageName());
                        Log.i("Update handed to the package manager");
                    } else {
                        String dir = ctx.getFilesDir().getPath();
                        // detached: installing replaces this app, which ends this process
                        String cmd = "(sleep 2; pm install -r " + apk.getPath() + " > " + dir + "/update.log 2>&1; "
                                + "am start -n " + ctx.getPackageName() + "/com.instanttransfer.MainActivity) </dev/null >/dev/null 2>&1 &";
                        if (how.equals("nativeroot")) {
                            RootExec.run(ctx, cmd);
                            Log.i("Update started through the message bus");
                        } else {
                            rootShell(cmd, 1500);
                            Log.i("Update started through the root shell");
                        }
                    }
                } catch (Throwable t) {
                    Log.e("update failed", t);
                }
            }
        }, "update").start();
    }

    /** Runs one command in a root shell listening on the camera, if there is one. Returns its output. */
    private static String rootShell(String cmd, int timeoutMs) {
        for (int port : new int[] { 23, 2323 }) {
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress("127.0.0.1", port), 400);
                s.setSoTimeout(timeoutMs);
                OutputStream out = s.getOutputStream();
                InputStream in = s.getInputStream();
                out.write((cmd + "; echo ALDONE\n").getBytes("UTF-8"));
                out.flush();
                StringBuilder sb = new StringBuilder();
                byte[] b = new byte[512];
                long end = System.currentTimeMillis() + timeoutMs;
                int n;
                while (System.currentTimeMillis() < end && (n = in.read(b)) > 0) {
                    for (int i = 0; i < n; i++) if (b[i] >= 9 && b[i] < 127) sb.append((char) b[i]); // skip telnet negotiation
                    if (sb.indexOf("ALDONE\r") >= 0 || sb.indexOf("ALDONE\n") >= 0) break;
                    if (sb.indexOf("login:") >= 0) return ""; // wants a password: not usable
                }
                out.write("exit\n".getBytes("UTF-8"));
                out.flush();
                return sb.toString();
            } catch (Throwable ignored) {
            } finally {
                try { s.close(); } catch (Throwable ignored) {}
            }
        }
        return "";
    }
}
