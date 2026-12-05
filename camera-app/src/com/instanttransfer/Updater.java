package com.instanttransfer;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.Map;

/**
 * Installs a newer AlphaLink sent by the phone over Wi-Fi.
 *
 * First choice is the camera's own installer (Sony's ScalarAInstaller), the way OpenMemories App
 * Store installs and updates apps on the camera: the APK is wrapped as an .spk and opened with a
 * VIEW intent. No special rights needed. It shows its own screen on the camera and hands back a
 * result code when the install fails; when it succeeds, this app is replaced and starts fresh.
 *
 * Fallbacks, for a camera without that installer: the package manager when the app holds
 * INSTALL_PACKAGES, then "pm install" run as the system through the message bus or a root shell.
 *
 * The outcome is kept (see {@link #status}) so the phone can say what happened.
 */
final class Updater {
    private Updater() {}

    /** Opens an activity for the camera's installer; set by the activity, null in the background service. */
    interface Launcher {
        void launch(Intent intent);
    }

    /** Result extra of ScalarAInstaller: 0 installed, negative on error. */
    static final String RESULT_EXTRA = "com.sony.scalar.dlsys.scalarainstaller.ResultCode";

    private static final String PREFS = "alphalink";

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

    static int versionOf(Context ctx, File apk) {
        PackageInfo in = ctx.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        return in == null ? 0 : in.versionCode;
    }

    // ------------------------------------------------------------------ the camera's installer

    /** Where the .spk goes: /data/local/tmp like OpenMemories App Store, else the app's own folder. */
    private static File spkFile(Context ctx) {
        File tmp = new File("/data/local/tmp");
        if (tmp.isDirectory() && tmp.canWrite()) return new File(tmp, "alphalink.1.spk");
        return new File(ctx.getFilesDir(), "alphalink.1.spk");
    }

    /** The VIEW intent for an .spk, aimed at Sony's installer when there is one; null when nothing opens it. */
    static Intent installerIntent(Context ctx, File spk) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(Uri.fromFile(spk), "application/vnd.android.package-archive");
        List<ResolveInfo> found = ctx.getPackageManager().queryIntentActivities(i, 0);
        if (found == null || found.isEmpty()) return null;
        ResolveInfo pick = found.get(0);
        for (ResolveInfo r : found)
            if (r.activityInfo.packageName.toLowerCase().indexOf("scalarainstaller") >= 0) pick = r;
        i.setClassName(pick.activityInfo.packageName, pick.activityInfo.name);
        return i;
    }

    /** True when the camera has an installer that opens packages. */
    static boolean hasInstaller(Context ctx) {
        return installerIntent(ctx, spkFile(ctx)) != null;
    }

    /** Wraps the APK as an .spk the installer can read. Returns the intent to open it. */
    static Intent prepareInstaller(Context ctx, File apk) throws Exception {
        File spk = spkFile(ctx);
        spk.delete();
        Spk.write(apk, spk);
        spk.setReadable(true, false); // the installer runs as another user
        Intent i = installerIntent(ctx, spk);
        if (i == null) throw new IllegalStateException("No installer on this camera");
        Log.i("Update: " + spk + " (" + spk.length() + " bytes) to " + i.getComponent());
        return i;
    }

    /** What the installer's result code means, in plain words (codes from OpenMemories App Store). */
    static String installerError(int code) {
        switch (code) {
            case -2: return "Not enough space on the camera";
            case -3: return "The camera couldn't read the package";
            case -5: return "Battery too low to install. Charge the camera and try again";
            case -6: return "The camera is too hot to install. Let it cool and try again";
            default: return "The camera's installer stopped (code " + code + ")";
        }
    }

    // ------------------------------------------------------------------ what happened, for the phone

    /** Called before an install starts: the version that should be running afterwards. */
    static void started(Context ctx, int version, String via) {
        prefs(ctx).edit().putInt("update.pending", version).putString("update.via", via)
                .putString("update.state", "installing").remove("update.message")
                .putLong("update.time", System.currentTimeMillis()).commit();
    }

    /** Called with the installer's answer, when it comes back to this app. */
    static void finished(Context ctx, int code) {
        SharedPreferences.Editor e = prefs(ctx).edit().putLong("update.time", System.currentTimeMillis());
        if (code == 0) e.putString("update.state", "installed").remove("update.message");
        else if (code < 0) e.putString("update.state", "failed").putString("update.message", installerError(code));
        else e.putString("update.state", "cancelled").putString("update.message", "The install was cancelled on the camera");
        e.commit();
        spkFile(ctx).delete();
    }

    /** Called at start: an install that was waiting for this version is done. */
    static void checkInstalled(Context ctx, int runningVersion) {
        SharedPreferences p = prefs(ctx);
        int pending = p.getInt("update.pending", 0);
        if (pending > 0 && runningVersion >= pending) {
            p.edit().putString("update.state", "installed").remove("update.message").remove("update.pending")
                    .putLong("update.time", System.currentTimeMillis()).commit();
            spkFile(ctx).delete();
            new File(ctx.getFilesDir(), "update.apk").delete();
        }
    }

    /** The last update's outcome for /api/info: state, how, message, time. Null when there was none. */
    static String[] status(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String state = p.getString("update.state", null);
        if (state == null) return null;
        long time = p.getLong("update.time", 0);
        String message = p.getString("update.message", "");
        if (state.equals("installing") && System.currentTimeMillis() - time > 3 * 60 * 1000L) {
            // still the old version long after the install started: it didn't take
            state = "failed";
            String log = rootLog(ctx).trim();
            String last = log.length() == 0 ? "" : log.substring(log.lastIndexOf('\n') + 1);
            message = "The camera didn't install it" + (last.length() > 0 ? " (" + last + ")" : "");
        }
        return new String[] { state, p.getString("update.via", ""), message, String.valueOf(time) };
    }

    /** The log of the last "pm install" run as the system, if any (for diagnosis). */
    static String rootLog(Context ctx) {
        File f = new File(ctx.getFilesDir(), "update.log");
        if (!f.exists()) return "";
        try {
            InputStream in = new FileInputStream(f);
            try {
                long skip = Math.max(0, f.length() - 8192);
                in.skip(skip);
                byte[] b = new byte[(int) (f.length() - skip)];
                int off = 0, n;
                while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
                return new String(b, 0, off, "UTF-8");
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return "Couldn't read update.log: " + t;
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, 0);
    }

    // ------------------------------------------------------------------ fallbacks

    /** "packagemanager", "nativeroot", "rootshell", or null when this camera can't install itself. */
    static String rootMethod(Context ctx) {
        if (ctx.checkCallingOrSelfPermission("android.permission.INSTALL_PACKAGES") == PackageManager.PERMISSION_GRANTED)
            return "packagemanager";
        // the message-bus route: no open shell needed, works even without Tweak's telnet
        if (RootExec.available(ctx)) {
            if (RootExec.rootConfirmed(RootExec.selfTest(ctx))) return "nativeroot";
        }
        if (rootShell("id", 1500).contains("uid=0")) return "rootshell";
        return null;
    }

    static void rootInstall(final Context ctx, final File apk, final String how) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    if (how.equals("packagemanager")) {
                        PackageManager pm = ctx.getPackageManager();
                        Class<?> obs = Class.forName("android.content.pm.IPackageInstallObserver");
                        pm.getClass().getMethod("installPackage", Uri.class, obs, int.class, String.class)
                                .invoke(pm, Uri.fromFile(apk), null, 2 /* INSTALL_REPLACE_EXISTING */, ctx.getPackageName());
                        Log.i("Update handed to the package manager");
                        return;
                    }
                    // A script, not one long line: the bus takes 255 characters at most, and the
                    // process it starts in has a bare environment, so "pm" (a Java program) needs
                    // this app's BOOTCLASSPATH, ANDROID_DATA and the rest to start at all.
                    File script = writeScript(ctx, apk);
                    String cmd = "sh " + script.getPath() + " </dev/null >/dev/null 2>&1 &";
                    if (how.equals("nativeroot")) {
                        int r = RootExec.run(ctx, cmd);
                        Log.i("Update started through the message bus (" + r + ")");
                    } else {
                        rootShell(cmd, 1500);
                        Log.i("Update started through the root shell");
                    }
                } catch (Throwable t) {
                    Log.e("update failed", t);
                }
            }
        }, "update").start();
    }

    private static final String[] ENV = { "PATH", "LD_LIBRARY_PATH", "ANDROID_ROOT", "ANDROID_DATA",
            "ANDROID_ASSETS", "BOOTCLASSPATH", "EXTERNAL_STORAGE", "ASEC_MOUNTPOINT", "LOOP_MOUNTPOINT" };

    private static File writeScript(Context ctx, File apk) throws Exception {
        File dir = ctx.getFilesDir();
        String log = new File(dir, "update.log").getPath();
        StringBuilder s = new StringBuilder("#!/system/bin/sh\n");
        Map<String, String> env = System.getenv();
        for (String k : ENV) {
            String v = env.get(k);
            if (v != null && v.indexOf('\'') < 0) s.append("export ").append(k).append("='").append(v).append("'\n");
        }
        s.append("export PATH=\"/system/bin:/system/xbin:$PATH\"\n");
        s.append("exec >> ").append(log).append(" 2>&1\n");
        s.append("echo \"== $(date)\"\n");
        s.append("grep Uid /proc/self/status\n");
        s.append("sleep 2\n");
        s.append("pm install -r ").append(apk.getPath()).append('\n');
        s.append("echo \"pm finished: $?\"\n");
        s.append("chmod 644 ").append(log).append('\n');
        s.append("am start -n ").append(ctx.getPackageName()).append("/com.instanttransfer.MainActivity\n");
        File f = new File(dir, "update.sh");
        OutputStream out = new FileOutputStream(f);
        try {
            out.write(s.toString().getBytes("UTF-8"));
        } finally {
            out.close();
        }
        f.setReadable(true, false);
        return f;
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
