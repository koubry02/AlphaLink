package com.instanttransfer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Send as you shoot ended: the camera goes back to asking networks for an address, so its
 * own Wi-Fi features work on other networks again. Sent by the background service as it stops.
 */
public class StaticIpOff extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            android.provider.Settings.System.putInt(context.getContentResolver(), android.provider.Settings.System.WIFI_USE_STATIC_IP, 0);
            Log.i("Fixed address off");
        } catch (Throwable t) {
            Log.e("StaticIpOff", t);
        }
    }
}
