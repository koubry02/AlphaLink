package com.instanttransfer;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Runs one command with the camera's own privileges, by handing it to a Sony system process over
 * the camera's internal message bus (the route OpenMemories Tweak uses). Used only to install an
 * AlphaLink update sent over Wi-Fi, and only when the user asks. Nothing here opens a shell on the
 * network.
 *
 * The native side (assets/alroot.so) is extracted and loaded on first use. If the camera doesn't
 * provide the bus library, loading fails and {@link #available} stays false, so the caller falls
 * back to another way (or tells the user to use the computer).
 */
final class RootExec {
    private static Boolean loaded;        // null: not tried yet
    private static String loadError;

    private RootExec() {}

    /** The command runs asynchronously as the system; the result isn't returned here. */
    private static native int nativeExec(String command);

    /** True when the native helper loaded and the bus is reachable. */
    static synchronized boolean available(Context c) {
        if (loaded != null) return loaded;
        loaded = Boolean.FALSE;
        try {
            File so = new File(c.getFilesDir(), "alroot.so");
            // always refresh from the packaged copy, so an update brings a new helper
            InputStream in = c.getAssets().open("alroot.so");
            OutputStream out = new FileOutputStream(so);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            in.close();
            System.load(so.getPath());
            loaded = Boolean.TRUE;
        } catch (Throwable t) {
            loadError = String.valueOf(t);
            Log.e("RootExec load", t);
        }
        return loaded;
    }

    static String lastError() { return loadError; }

    /** Hands one command to the bus. Returns 0 when it was accepted. */
    static int run(Context c, String command) {
        if (!available(c)) return -100;
        try {
            return nativeExec(command);
        } catch (Throwable t) {
            Log.e("RootExec run", t);
            return -101;
        }
    }

    /**
     * Checks that commands really run as the system: runs one that writes a marker file, then
     * waits for it. Returns the marker's contents (expected to show uid=0), or null on timeout.
     */
    static String selfTest(Context c) {
        try {
            File out = new File(c.getFilesDir(), "roottest.txt");
            if (out.exists() && !out.delete()) return null;
            String path = out.getPath();
            if (run(c, "true") < 0) return null; // bus not usable: don't wait
            // /proc/self/status always exists and its Uid line shows who the command runs as
            // (this busybox has no "id" applet); uname is kept just to show the command ran
            run(c, "(cat /proc/self/status; echo '==='; uname -a) > " + path + " 2>&1; chmod 666 " + path);
            for (int i = 0; i < 40; i++) {   // the bus hands it on; give it a couple of seconds
                if (out.exists() && out.length() > 0) {
                    Thread.sleep(150);        // let the write finish
                    return read(out);
                }
                Thread.sleep(100);
            }
            return null;
        } catch (Throwable t) {
            Log.e("RootExec selfTest", t);
            return null;
        }
    }

    /** True when a self-test result shows the command ran as the system (uid 0). */
    static boolean rootConfirmed(String out) {
        if (out == null) return false;
        for (String line : out.split("\n")) {
            String l = line.trim();
            if (l.startsWith("Uid:")) {              // "Uid:\t0\t0\t0\t0" when root
                String[] f = l.substring(4).trim().split("\\s+");
                return f.length > 0 && f[0].equals("0");
            }
            if (l.contains("uid=0")) return true;    // in case "id" is present after all
        }
        return false;
    }

    /** A short line about who the command ran as, for the camera screen. */
    static String rootSummary(String out) {
        if (out == null) return null;
        for (String line : out.split("\n")) {
            String l = line.trim();
            if (l.startsWith("Uid:")) return rootConfirmed(out) ? "runs as the system (Uid 0)" : "runs as " + l;
        }
        return "ran (" + out.replace('\n', ' ') + ")";
    }

    private static String read(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[(int) f.length()];
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            return new String(b, 0, off, "UTF-8").trim();
        } finally {
            in.close();
        }
    }
}
