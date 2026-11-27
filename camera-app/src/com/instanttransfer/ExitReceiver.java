package com.instanttransfer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Sony's app manager sends ExitCompleted when the app is closed; kill the process so Wi-Fi and the server stop for sure. */
public class ExitReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.i("Exit completed");
        android.os.Process.killProcess(android.os.Process.myPid());
    }
}
