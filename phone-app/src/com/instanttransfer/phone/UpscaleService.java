package com.instanttransfer.phone;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.IBinder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Makes saved edits larger with AI in the background. The edit is saved at its own size straight
 * away; this then works through the queue one copy at a time, gently (background priority, the
 * graphics chip resting between tiles), and replaces each copy with the larger one when it's done.
 * A notification shows how far it is and can stop it; a stopped copy stays at its own size.
 *
 * Built against an older android.jar, so newer notification and foreground calls go through
 * reflection, as in BackgroundService.
 */
public class UpscaleService extends Service {
    static final String STOP = "com.instanttransfer.phone.STOP_LARGER";
    private static final int NOTE_ID = 11, DONE_ID = 12;
    private static final String JOBS = "upscaleJobs";

    /** How far each copy waiting to be made larger is, by its gallery address: 0..100, or -1 waiting. */
    static final Map<String, Integer> progress = new HashMap<String, Integer>();
    private static volatile boolean running, stop, dropAll; // dropAll: Stop was tapped, else stopped for now

    // ---------------------------------------------------------------- the queue

    /**
     * Puts a saved copy in the queue (call before saving it, which recycles the pictures): out is
     * the edit at its own size, gain its HDR map or null. srcW, srcH: the photo's full size.
     */
    static File[] keep(Context c, Bitmap out, Bitmap gain) throws Exception {
        File dir = new File(c.getFilesDir(), "upscale");
        dir.mkdirs();
        String t = String.valueOf(System.currentTimeMillis());
        File src = new File(dir, t + ".jpg"), g = gain == null ? null : new File(dir, t + "_gain.png");
        FileOutputStream o = new FileOutputStream(src);
        try { out.compress(Bitmap.CompressFormat.JPEG, 100, o); } finally { o.close(); }
        if (g != null) {
            o = new FileOutputStream(g);
            try { gain.compress(Bitmap.CompressFormat.PNG, 100, o); } finally { o.close(); }
        }
        return new File[] { src, g };
    }

    /** Adds the copy at uri (saved from files, see keep()) to the queue and starts working on it. */
    static void queue(Context c, Store s, String uri, String name, File[] files, int mode, int srcW, int srcH) {
        try {
            JSONObject j = new JSONObject();
            j.put("uri", uri);
            j.put("name", name);
            j.put("src", files[0].getPath());
            if (files[1] != null) j.put("gain", files[1].getPath());
            j.put("mode", mode);
            j.put("srcW", srcW);
            j.put("srcH", srcH);
            synchronized (UpscaleService.class) {
                JSONArray a = jobs(s);
                a.put(j);
                s.setStr(JOBS, a.toString());
            }
            s.setStr("larger:" + uri, "wait");
            progress.put(uri, -1);
        } catch (Exception e) {
            return;
        }
        start(c);
    }

    static JSONArray jobs(Store s) {
        try { String v = s.str(JOBS); return v == null ? new JSONArray() : new JSONArray(v); } catch (Exception e) { return new JSONArray(); }
    }

    /** At start: carries on with copies still waiting from last time (AlphaLink was closed or stopped). */
    static void resume(Context c) {
        if (!running && jobs(Hub.store).length() > 0) {
            JSONArray a = jobs(Hub.store);
            for (int i = 0; i < a.length(); i++) progress.put(a.optJSONObject(i).optString("uri"), -1);
            start(c);
        }
    }

    private static void start(Context c) {
        Intent i = new Intent(c, UpscaleService.class);
        try {
            Context.class.getMethod("startForegroundService", Intent.class).invoke(c, i);
        } catch (Throwable t) {
            try { c.startService(i); } catch (Throwable ignored) {}
        }
    }

    // ---------------------------------------------------------------- the service

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Hub.init(this);
        if (intent != null && STOP.equals(intent.getAction())) {
            stop = dropAll = true;
            synchronized (UpscaleService.class) {
                JSONArray a = jobs(Hub.store);
                for (int i = 0; i < a.length(); i++) forget(a.optJSONObject(i));
                Hub.store.setStr(JOBS, null);
            }
            return START_NOT_STICKY;
        }
        goForeground(note("Making a copy larger", "Starting", -1));
        if (!running) {
            running = true;
            stop = dropAll = false;
            new Thread(new Runnable() { public void run() { work(); } }, "upscale").start();
        }
        return START_NOT_STICKY;
    }

    private void work() {
        int pr = Ai.lower();
        try {
            while (!stop) {
                JSONObject j;
                synchronized (UpscaleService.class) {
                    JSONArray a = jobs(Hub.store);
                    if (a.length() == 0) break;
                    j = a.optJSONObject(0);
                }
                while (!stop && !mayRun()) { // Battery saver: heavy work waits for the charger
                    update(note("Making a copy larger", "Waits for the charger (Battery saver)", -1));
                    try { Thread.sleep(30000); } catch (InterruptedException e) { break; }
                }
                if (stop) break;
                String err = one(j);
                if (stop && !dropAll) break; // stopped for now (time's up): this one starts again next time
                synchronized (UpscaleService.class) { // done (or failed): off the queue
                    JSONArray a = jobs(Hub.store), rest = new JSONArray();
                    for (int i = 0; i < a.length(); i++) if (!a.optJSONObject(i).optString("uri").equals(j.optString("uri"))) rest.put(a.optJSONObject(i));
                    Hub.store.setStr(JOBS, rest.length() == 0 ? null : rest.toString());
                }
                if (err != null) forget(j);
                else cleanUp(j);
                refreshLibrary();
                changed();
                if (!stop) done(j.optString("name"), err);
            }
        } finally {
            Ai.restore(pr);
            running = false;
            changed();
            try { Service.class.getMethod("stopForeground", int.class).invoke(this, 1 /* STOP_FOREGROUND_REMOVE */); } catch (Throwable t) { stopForeground(true); }
            stopSelf();
        }
    }

    private boolean mayRun() {
        if (!Hub.store.opt("batterySaver")) return true;
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return b == null || b.getIntExtra("plugged", 0) != 0;
    }

    /** Makes one copy larger and puts it in place of the saved one. Null when done, else why not. */
    private String one(JSONObject j) {
        final String uri = j.optString("uri"), name = j.optString("name");
        Bitmap in = null, big = null;
        try {
            String model = upscaler(Hub.store);
            if (!Ai.have(this, model)) {
                String e = Ai.fetch(this, model, false, null);
                if (e != null) return e;
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            in = BitmapFactory.decodeFile(j.optString("src"), o);
            if (in == null) return "the copy to work from is gone";
            float k = factor(j.optInt("mode"), in.getWidth(), in.getHeight(), j.optInt("srcW"), j.optInt("srcH"));
            if (k < 1.05f) return null; // already as large as it gets
            progress.put(uri, 0);
            changed();
            update(note("Making " + name + " larger", "0%", 0));
            final long[] last = { 0 };
            big = Ai.upscale(this, in, model, k, new Ai.Steps() {
                public boolean at(int done, int total) {
                    int pct = done * 100 / Math.max(1, total);
                    long now = System.currentTimeMillis();
                    if (now - last[0] > 1000 || done == total) {
                        last[0] = now;
                        progress.put(uri, pct);
                        changed();
                        update(note("Making " + name + " larger", pct + "%", pct));
                    }
                    return !stop;
                }
            });
            if (big == null) return stop ? "stopped" : "the model gave nothing";
            in.recycle();
            in = null;
            update(note("Making " + name + " larger", "Saving", -1));
            replace(Uri.parse(uri), name, big, j.optString("gain", null));
            big = null; // recycled by replace
            Hub.store.setStr("larger:" + uri, label(k));
            return null;
        } catch (Throwable t) {
            android.util.Log.w("AlphaLink", "larger", t);
            return t.getMessage() == null ? t.toString() : t.getMessage();
        } finally {
            if (in != null) in.recycle();
            if (big != null) big.recycle();
            progress.remove(uri);
        }
    }

    /** "2×", "3.4×": how much larger the copy got. */
    static String label(float k) {
        return Math.abs(k - Math.round(k)) < 0.05f ? Math.round(k) + "×" : String.format(java.util.Locale.US, "%.1f×", k);
    }

    /** The larger picture written over the saved copy at u, in the same format, keeping its details. */
    private void replace(Uri u, String name, Bitmap big, String gainPath) throws Exception {
        boolean heic = name.toUpperCase(java.util.Locale.US).endsWith(".HEIC");
        File f = new File(ShareProvider.dir(this), "larger_" + System.currentTimeMillis() + (heic ? ".HEIC" : ".JPG"));
        try {
            // the saved copy's details first: when and with what it was taken, where
            Map<String, String> tags = new HashMap<String, String>();
            android.os.ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(u, "r");
            try {
                android.media.ExifInterface src = (android.media.ExifInterface) android.media.ExifInterface.class
                        .getConstructor(java.io.FileDescriptor.class).newInstance(fd.getFileDescriptor());
                for (String t : new String[] { "DateTime", "DateTimeOriginal", "DateTimeDigitized", "Make", "Model", "FNumber", "ExposureTime",
                        "ISOSpeedRatings", "FocalLength", "LensModel", "GPSLatitude", "GPSLatitudeRef", "GPSLongitude", "GPSLongitudeRef" }) {
                    String v = src.getAttribute(t);
                    if (v != null) tags.put(t, v);
                }
            } catch (Throwable ignored) {
            } finally { fd.close(); }
            if (heic) Heic.write(big, f, 90);
            else {
                FileOutputStream o = new FileOutputStream(f);
                try { big.compress(Bitmap.CompressFormat.JPEG, 95, o); } finally { o.close(); }
                try {
                    android.media.ExifInterface e = new android.media.ExifInterface(f.getPath());
                    for (Map.Entry<String, String> t : tags.entrySet()) e.setAttribute(t.getKey(), t.getValue());
                    e.setAttribute("Orientation", "1");
                    e.setAttribute("Software", "AlphaLink");
                    e.saveAttributes();
                } catch (Throwable ignored) {}
                if (gainPath != null) {
                    Bitmap g = BitmapFactory.decodeFile(gainPath);
                    if (g != null) UltraHdr.write(big, g, f);
                }
            }
            big.recycle();
            OutputStream out = getContentResolver().openOutputStream(u, "wt");
            if (out == null) throw new Exception("the saved copy can't be written");
            InputStream in = new FileInputStream(f);
            try {
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            } finally { in.close(); out.close(); }
        } finally {
            f.delete();
        }
    }

    private static void cleanUp(JSONObject j) {
        new File(j.optString("src")).delete();
        String g = j.optString("gain", null);
        if (g != null) new File(g).delete();
    }

    /** A copy that won't be made larger: it stays at its own size, untagged. */
    private static void forget(JSONObject j) {
        if (j == null) return;
        cleanUp(j);
        Hub.store.setStr("larger:" + j.optString("uri"), null);
        progress.remove(j.optString("uri"));
    }

    // ---------------------------------------------------------------- shared with the editor

    /** The model Larger uses: Snapdragon (Qualcomm's QuickSRNet) unless Real-ESRGAN was chosen. */
    static String upscaler(Store s) { return "best".equals(s.str("upscaler")) ? Ai.SR_BEST : Ai.SR_FAST; }

    /**
     * How much larger a w x h copy gets: twice (mode 2), or a crop back to the photo's own size
     * (mode 1); never more than four times or past about 48 megapixels. 1 for no change.
     */
    static float factor(int mode, int w, int h, int srcW, int srcH) {
        if (mode == 0) return 1;
        float k = mode == 2 ? 2f : Math.max(srcW, srcH) / (float) Math.max(w, h);
        return (float) Math.min(Math.min(k, 4), Math.sqrt(48e6 / ((double) w * h)));
    }

    /** The library, to show a copy's new tag once it's done. */
    static volatile java.lang.ref.WeakReference<MainActivity> library;

    private static void refreshLibrary() {
        final java.lang.ref.WeakReference<MainActivity> w = library;
        if (w != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
            public void run() { MainActivity m = w.get(); if (m != null && !m.isFinishing()) m.refreshGrid(); }
        });
    }

    /** Whoever shows the edits listens here (set and cleared on the main thread). */
    static volatile Runnable listener;

    private static void changed() {
        Runnable r = listener;
        if (r != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
    }

    // ---------------------------------------------------------------- notification

    private Notification note(String title, String text, int pct) {
        Notification.Builder b = builder("larger", "Making copies larger");
        PendingIntent open = PendingIntent.getActivity(this, 20, new Intent(this, MainActivity.class), 0x04000000 /* IMMUTABLE */);
        PendingIntent stopIt = PendingIntent.getService(this, 21, new Intent(this, UpscaleService.class).setAction(STOP), 0x04000000);
        b.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(0, "Stop", stopIt);
        if (pct >= 0) b.setProgress(100, pct, false);
        else b.setProgress(0, 0, true);
        return b.build();
    }

    private void done(String name, String err) {
        Notification.Builder b = builder("larger", "Making copies larger");
        b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(err == null ? name + " is larger now" : "Couldn't make " + name + " larger")
                .setContentText(err == null ? "In your gallery, in place of the copy you saved" : err + ". The copy you saved stays as it is")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(this, 22, new Intent(this, MainActivity.class), 0x04000000));
        try { ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(DONE_ID, b.build()); } catch (Exception ignored) {}
    }

    private void update(Notification n) {
        try { ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTE_ID, n); } catch (Exception ignored) {}
    }

    private void goForeground(Notification n) {
        try {
            // startForeground(id, notification, FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            Service.class.getMethod("startForeground", int.class, Notification.class, int.class).invoke(this, NOTE_ID, n, 0x01);
        } catch (Throwable e) {
            try { startForeground(NOTE_ID, n); } catch (Throwable ignored) {}
        }
    }

    /** Android 15 and later stop a data-sync service after six hours a day: the queue waits for next time. */
    public void onTimeout(int startId, int fgsType) {
        stop = true;
    }

    /** A quiet channel, shown in the shade. */
    private Notification.Builder builder(String id, String name) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        try {
            Class<?> ch = Class.forName("android.app.NotificationChannel");
            Object channel = ch.getConstructor(String.class, CharSequence.class, int.class).newInstance(id, name, 2 /* IMPORTANCE_LOW: no sound */);
            NotificationManager.class.getMethod("createNotificationChannel", ch).invoke(nm, channel);
            return Notification.Builder.class.getConstructor(Context.class, String.class).newInstance(this, id);
        } catch (Exception e) {
            return new Notification.Builder(this);
        }
    }
}
