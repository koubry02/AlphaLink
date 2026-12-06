package com.instanttransfer;

import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * Keeps an error inside AlphaLink from taking the camera down. An uncaught error on any other
 * thread ends that thread only; one on the screen's thread is caught and the screen keeps
 * running. Each one is written to crash.log (the newest few), which the phone shows.
 */
final class Guard {
    private Guard() {}

    private static volatile boolean installed;
    /** Set while AlphaLink's screen is up: shows an error caught on the screen's thread. */
    static volatile Runnable onScreenError;
    private static volatile File log;
    private static volatile String lastLine;
    private static volatile long lastAt;

    /** For the app: also keeps the screen's thread alive through errors. Safe to call twice. */
    static synchronized void install(File dir, boolean mainLooper) {
        if (dir != null) log = new File(dir, "crash.log");
        if (installed) return;
        installed = true;
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                record("thread " + t.getName(), e);
                // the thread ends here; the process (and the camera) carries on
            }
        });
        if (mainLooper) {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                public void run() {
                    while (true) {
                        try {
                            Looper.loop();
                            return; // the main loop only ends with the process
                        } catch (Throwable e) {
                            record("screen", e);
                            // With a screen up, say so there and carry on. Without one (it failed
                            // to open), leave quietly: Android's "has stopped" box can't be closed
                            // on the camera.
                            Runnable h = onScreenError;
                            boolean shown = false;
                            if (h != null) try { h.run(); shown = true; } catch (Throwable ignored) {}
                            if (!shown) {
                                android.os.Process.killProcess(android.os.Process.myPid());
                                System.exit(0);
                            }
                        }
                    }
                }
            });
        }
    }

    /** Notes an error that was caught and handled. Never throws. */
    static void record(String where, Throwable e) {
        try {
            Log.e("Guard: " + where, e);
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            String stack = sw.toString();
            if (stack.length() > 3000) stack = stack.substring(0, 3000);
            lastLine = where + ": " + e;
            lastAt = System.currentTimeMillis();
            File f = log;
            if (f == null) return;
            if (f.length() > 32 * 1024) f.delete(); // keep it small
            FileOutputStream out = new FileOutputStream(f, true);
            out.write(("--- " + new java.util.Date() + " " + where + "\n" + stack + "\n").getBytes("UTF-8"));
            out.close();
        } catch (Throwable ignored) {}
    }

    /** The last error since this process started, as one line, or null. */
    static String last() { return lastLine; }

    static long lastAt() { return lastAt; }

    /** The whole log (newest at the end), or "". */
    static String read() {
        File f = log;
        if (f == null || !f.exists()) return "";
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] b = new byte[(int) Math.min(f.length(), 64 * 1024)];
            int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            in.close();
            return new String(b, 0, n, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    /** Runs r, recording instead of throwing. */
    static void run(String where, Runnable r) {
        try { r.run(); } catch (Throwable t) { record(where, t); }
    }
}
