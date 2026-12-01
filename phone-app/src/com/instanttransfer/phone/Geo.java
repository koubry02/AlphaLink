package com.instanttransfer.phone;

import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Where shots were taken. The a5100 has no GPS, so the phone keeps a light track of its own
 * position (while AlphaLink is open, or while "Record location" runs) and each imported shot gets
 * the point nearest its time. The track and the places stay on the phone.
 */
final class Geo {
    private static final long MATCH_MS = 15 * 60 * 1000L;   // a point counts within 15 min of the shot
    private static final long KEEP_MS = 30L * 24 * 3600 * 1000;
    private static final List<double[]> points = new ArrayList<double[]>(); // {time, lat, lon, accuracy}
    private static boolean loaded;
    private static LocationListener listener;

    private Geo() {}

    static boolean allowed(Context c) {
        return c.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION") == PackageManager.PERMISSION_GRANTED;
    }

    private static File file(Context c) { return new File(c.getFilesDir(), "track.csv"); }

    private static synchronized void load(Context c) {
        if (loaded) return;
        loaded = true;
        long since = System.currentTimeMillis() - KEEP_MS;
        try {
            BufferedReader r = new BufferedReader(new FileReader(file(c)));
            try {
                String l;
                while ((l = r.readLine()) != null) {
                    String[] f = l.split(",");
                    if (f.length < 4) continue;
                    double t = Double.parseDouble(f[0]);
                    if (t >= since) points.add(new double[] { t, Double.parseDouble(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]) });
                }
            } finally {
                r.close();
            }
        } catch (Exception ignored) {}
        rewrite(c);
    }

    private static void rewrite(Context c) {
        try {
            FileWriter w = new FileWriter(file(c), false);
            try { for (double[] p : points) w.write(line(p)); } finally { w.close(); }
        } catch (Exception ignored) {}
    }

    private static String line(double[] p) {
        return String.format(Locale.US, "%d,%.6f,%.6f,%.0f\n", (long) p[0], p[1], p[2], p[3]);
    }

    static synchronized void add(Context c, Location l) {
        load(c);
        double[] p = { l.getTime() > 0 ? l.getTime() : System.currentTimeMillis(), l.getLatitude(), l.getLongitude(), l.getAccuracy() };
        points.add(p);
        try {
            FileWriter w = new FileWriter(file(c), true);
            try { w.write(line(p)); } finally { w.close(); }
        } catch (Exception ignored) {}
    }

    /** The point nearest to a moment (phone time), or null if none within 15 minutes. */
    static synchronized double[] at(Context c, long time) {
        load(c);
        double[] best = null;
        long bestD = Long.MAX_VALUE;
        for (double[] p : points) {
            long d = Math.abs((long) p[0] - time);
            if (d < bestD || (d == bestD && best != null && p[3] < best[3])) { bestD = d; best = p; }
        }
        return bestD <= MATCH_MS ? best : null;
    }

    /** Starts a light position track: once a minute or every 25 m, whichever comes later. */
    static synchronized void start(final Context c, boolean saver) {
        if (listener != null || !allowed(c)) return;
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;
        final Context app = c.getApplicationContext();
        listener = new LocationListener() {
            public void onLocationChanged(Location l) { add(app, l); }
            public void onStatusChanged(String p, int s, Bundle b) {}
            public void onProviderEnabled(String p) {}
            public void onProviderDisabled(String p) {}
        };
        String provider = lm.getAllProviders().contains("fused") ? "fused" : LocationManager.NETWORK_PROVIDER;
        if (saver && lm.getAllProviders().contains(LocationManager.NETWORK_PROVIDER)) provider = LocationManager.NETWORK_PROVIDER;
        try {
            lm.requestLocationUpdates(provider, saver ? 180000 : 60000, 25, listener, Looper.getMainLooper());
            Location last = lm.getLastKnownLocation(provider);
            if (last != null && System.currentTimeMillis() - last.getTime() < 120000) add(app, last);
        } catch (SecurityException e) {
            listener = null;
        } catch (Exception e) {
            listener = null;
        }
    }

    static synchronized void stop(Context c) {
        if (listener == null) return;
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        try { lm.removeUpdates(listener); } catch (Exception ignored) {}
        listener = null;
    }

    /** Gives a newly imported file its place: kept for the shot, and written into a JPG's EXIF. */
    static void tag(Context c, Importer.Job job, Uri uri) {
        Store s = Hub.store;
        double[] have = s.gps(job.id);
        if (have == null) {
            Cameras.Cam cam = Cameras.get(s, job.cam);
            long when = job.time + (cam == null ? 0 : cam.offset);
            double[] p = at(c, when);
            if (p == null) return;
            s.setGps(job.id, p[1], p[2]);
            have = new double[] { p[1], p[2] };
        }
        if (job.ext.equals("JPG")) writeExif(c, uri, have[0], have[1]);
    }

    private static String dms(double v) {
        v = Math.abs(v);
        int d = (int) v;
        double mf = (v - d) * 60;
        int m = (int) mf;
        long sec = Math.round((mf - m) * 60 * 1000);
        return d + "/1," + m + "/1," + sec + "/1000";
    }

    static String dmsOf(double v) { return dms(v); }

    private static Object exif(android.os.ParcelFileDescriptor fd) throws Exception {
        return android.media.ExifInterface.class.getConstructor(java.io.FileDescriptor.class).newInstance(fd.getFileDescriptor());
    }

    static void writeExif(Context c, Uri u, double lat, double lon) {
        android.os.ParcelFileDescriptor fd = null;
        try {
            fd = c.getContentResolver().openFileDescriptor(u, "rw");
            android.media.ExifInterface e = (android.media.ExifInterface) exif(fd);
            if (e.getAttribute("GPSLatitude") != null) return;
            e.setAttribute("GPSLatitude", dms(lat));
            e.setAttribute("GPSLatitudeRef", lat >= 0 ? "N" : "S");
            e.setAttribute("GPSLongitude", dms(lon));
            e.setAttribute("GPSLongitudeRef", lon >= 0 ? "E" : "W");
            e.saveAttributes();
        } catch (Throwable t) {
            android.util.Log.w("AlphaLink", "couldn't write location: " + t);
        } finally {
            if (fd != null) try { fd.close(); } catch (Exception ignored) {}
        }
    }

    private static final String[] GPS_TAGS = { "GPSLatitude", "GPSLatitudeRef", "GPSLongitude", "GPSLongitudeRef",
            "GPSAltitude", "GPSAltitudeRef", "GPSTimeStamp", "GPSDateStamp", "GPSProcessingMethod" };

    /** Removes location tags from a file of ours (a copy made for sharing). */
    static void strip(File f) {
        try {
            android.media.ExifInterface e = new android.media.ExifInterface(f.getPath());
            boolean any = false;
            for (String t : GPS_TAGS) if (e.getAttribute(t) != null) { e.setAttribute(t, null); any = true; }
            if (any) e.saveAttributes();
        } catch (Throwable t) {
            android.util.Log.w("AlphaLink", "couldn't strip location: " + t);
        }
    }

    /** Opens a place in the phone's maps app. */
    static void openMap(Context c, double lat, double lon, String label) {
        Uri u = Uri.parse(String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f(%s)", lat, lon, lat, lon, Uri.encode(label)));
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW, u);
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        try { c.startActivity(i); } catch (Exception e) {
            android.widget.Toast.makeText(c, "No maps app to open it", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** Town or district for a place, looked up once and kept. Needs the internet the first time. */
    static String placeName(Context c, double lat, double lon) {
        String key = String.format(Locale.US, "place:%.2f,%.2f", lat, lon);
        String kept = Hub.store.str(key);
        if (kept != null) return kept.length() == 0 ? null : kept;
        try {
            List<android.location.Address> a = new android.location.Geocoder(c, Locale.getDefault()).getFromLocation(lat, lon, 1);
            if (a == null || a.isEmpty()) return null;
            android.location.Address ad = a.get(0);
            String name = ad.getSubLocality() != null && ad.getLocality() != null ? ad.getLocality() + ", " + ad.getSubLocality()
                    : ad.getLocality() != null ? ad.getLocality() : ad.getAdminArea();
            Hub.store.setStr(key, name == null ? "" : name);
            return name;
        } catch (Exception e) {
            return null; // offline: coordinates for now, the name next time
        }
    }
}
