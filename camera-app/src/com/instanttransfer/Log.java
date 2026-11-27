package com.instanttransfer;

/** Thin wrapper so everything is tagged the same in `adb logcat -s InstantTransfer`. */
public final class Log {
    private static final String TAG = "InstantTransfer";

    private Log() {}

    public static void i(String msg) {
        android.util.Log.i(TAG, msg);
    }

    public static void e(String msg, Throwable t) {
        android.util.Log.e(TAG, msg, t);
    }
}
