package com.instanttransfer.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;

/**
 * "Record location": keeps the light position track going while the camera isn't connected, so
 * shots taken away from the phone app still get their place at import. Stops by itself after six
 * hours, or from its notification.
 */
public class TrackService extends Service {
    static final String STOP = "com.instanttransfer.STOP_TRACK";
    private static final long MAX_MS = 6 * 3600 * 1000L;
    static volatile long startedAt;
    private final Handler h = new Handler();

    static boolean running() { return startedAt > 0; }

    static void start(Context c) {
        Intent i = new Intent(c, TrackService.class);
        try { c.startForegroundService(i); } catch (Exception e) { android.util.Log.w("AlphaLink", "track: " + e); }
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, TrackService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel("track", "Location for shots", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, TrackService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "track")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("Recording location for your shots")
                .setContentText("Stops by itself after 6 hours")
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .setOngoing(true)
                .build();
        try {
            // FOREGROUND_SERVICE_TYPE_LOCATION = 8 (API 29)
            Service.class.getMethod("startForeground", int.class, Notification.class, int.class).invoke(this, 14, n, 8); // its own id: Send as you shoot uses 7
        } catch (Throwable t) {
            startForeground(14, n);
        }
        startedAt = System.currentTimeMillis();
        Geo.start(this, Hub.store != null && Hub.store.opt("batterySaver"));
        h.removeCallbacksAndMessages(null);
        h.postDelayed(new Runnable() { public void run() { stopSelf(); } }, MAX_MS);
        return START_NOT_STICKY;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Hub.init(this);
    }

    @Override
    public void onDestroy() {
        startedAt = 0;
        h.removeCallbacksAndMessages(null);
        if (!MainActivity.visible) Geo.stop(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }
}
