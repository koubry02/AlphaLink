package com.instanttransfer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Send as you shoot ended (the background service says so as it stops) or the camera started
 * up: back to asking networks for an address, so the camera's own Wi-Fi features work again,
 * and the phone's hotspot (long gone) isn't chased.
 */
public class StaticIpOff extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_SHUTDOWN.equals(intent.getAction())) {
            Background.stop(true, 200, 500); // switching off: the background part says bye, so the phone goes back to normal at once. Short: never hold up switching off
            return;
        }
        try {
            android.provider.Settings.System.putInt(context.getContentResolver(), android.provider.Settings.System.WIFI_USE_STATIC_IP, 0);
            Log.i("Fixed address off");
            String given = context.getSharedPreferences("alphalink", 0).getString("bgSsid", null);
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) context.getSystemService(Context.WIFI_SERVICE);
            java.util.List<android.net.wifi.WifiConfiguration> nets = given == null || wm == null ? null : wm.getConfiguredNetworks();
            if (nets != null) for (android.net.wifi.WifiConfiguration n : nets)
                if (("\"" + given + "\"").equals(n.SSID)) wm.disableNetwork(n.networkId);
        } catch (Throwable t) {
            Log.e("StaticIpOff", t);
        }
    }
}
