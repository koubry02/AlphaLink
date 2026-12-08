package com.instanttransfer.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

/** Remembered settings: camera Wi-Fi, format, auto-import, filter, and what has been imported. */
public class Store {
    public static final String FORMAT_JPG = "JPG";
    public static final String FORMAT_RAW = "RAW";
    public static final String FORMAT_BOTH = "RAW+JPG";

    private final SharedPreferences p;
    private final SharedPreferences imported;

    public Store(Context c) {
        p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        imported = c.getSharedPreferences("imported", Context.MODE_PRIVATE);
    }

    /** Wi-Fi of the current camera (4.0 keeps one per camera; older installs had a single pair). */
    public String ssid() {
        Cameras.Cam c = Cameras.current(this);
        return c != null ? c.ssid : p.getString("ssid", null);
    }

    public String password() {
        Cameras.Cam c = Cameras.current(this);
        return c != null ? c.password : p.getString("password", null);
    }

    public void setCamera(String ssid, String password) {
        Cameras.useWifi(this, ssid, password);
    }

    /** The current camera's id, or null before any camera is set up. */
    public String cameraId() {
        Cameras.Cam c = Cameras.current(this);
        if (c != null) return c.id;
        String ssid = p.getString("ssid", null); // set up before 4.0: register it now
        if (ssid == null) return null;
        return Cameras.useWifi(this, ssid, p.getString("password", null)).id;
    }

    // ---------------------------------------------------------------- per-shot keys and cameras

    private static final String[] SHOT_PREFIXES = { "rot:", "flag:", "gps:" };

    /** A key from before 4.0: starts with the card folder (100MSDCF/...) instead of a camera id. */
    private static boolean legacy(String rest) {
        return rest.length() > 9 && rest.charAt(8) == '/' && Character.isDigit(rest.charAt(0))
                && Character.isDigit(rest.charAt(1)) && Character.isDigit(rest.charAt(2));
    }

    /** Shots imported before 4.0 belong to the first camera set up. */
    void adoptLegacy(String cam) {
        if (p.getBoolean("legacyAdopted", false)) return;
        rewrite(null, cam);
        p.edit().putBoolean("legacyAdopted", true).apply();
    }

    /** A camera got its real id: its imports, turns, picks and places move with it. */
    void movePrefix(String from, String to) {
        rewrite(from, to);
    }

    /** Forgets everything AlphaLink kept about one camera. Files already saved stay in the gallery. */
    void forgetCamera(String cam) {
        rewrite(cam, null);
    }

    private void rewrite(String from, String to) {
        SharedPreferences.Editor ie = imported.edit();
        for (java.util.Map.Entry<String, ?> e : imported.getAll().entrySet()) {
            String k = e.getKey(), n = moved(k, from, to);
            if (n == null || n.equals(k)) continue;
            ie.remove(k);
            if (n.length() > 0) ie.putString(n, String.valueOf(e.getValue()));
        }
        ie.apply();
        SharedPreferences.Editor pe = p.edit();
        for (java.util.Map.Entry<String, ?> e : p.getAll().entrySet()) {
            String k = e.getKey();
            for (String pre : SHOT_PREFIXES) {
                if (!k.startsWith(pre)) continue;
                String n = moved(k.substring(pre.length()), from, to);
                if (n == null) continue;
                pe.remove(k);
                Object v = e.getValue();
                if (n.length() == 0) continue;
                if (v instanceof Integer) pe.putInt(pre + n, (Integer) v);
                else pe.putString(pre + n, String.valueOf(v));
            }
        }
        pe.apply();
    }

    /** New key for one stored key, "" to delete it, null to leave it. */
    private static String moved(String k, String from, String to) {
        if (from == null) return legacy(k) ? to + "/" + k : null;
        if (!k.startsWith(from + "/")) return null;
        return to == null ? "" : to + k.substring(from.length());
    }

    /** 1 picked, -1 rejected, 0 neither. */
    public int flag(String id) { return p.getInt("flag:" + id, 0); }
    public void setFlag(String id, int f) {
        if (f == 0) p.edit().remove("flag:" + id).apply();
        else p.edit().putInt("flag:" + id, f).apply();
    }

    /** Where a shot was taken, {lat, lon}, or null. */
    public double[] gps(String id) {
        String v = p.getString("gps:" + id, null);
        if (v == null) return null;
        try {
            String[] s = v.split(",");
            return new double[] { Double.parseDouble(s[0]), Double.parseDouble(s[1]) };
        } catch (Exception e) {
            return null;
        }
    }

    public void setGps(String id, double lat, double lon) {
        p.edit().putString("gps:" + id, lat + "," + lon).apply();
    }

    /** How saved files are arranged under Pictures/AlphaLink. */
    public static final String[] FOLDERS = { "Camera / date", "JPEG and RAW", "One folder" };
    public String folders() { return p.getString("folders", FOLDERS[0]); }
    public void setFolders(String f) { p.edit().putString("folders", f).apply(); }

    public String format() { return p.getString("format", FORMAT_JPG); }
    public void setFormat(String f) { p.edit().putString("format", f).apply(); }

    // ---------------------------------------------------------------- QoL switches

    /** Every quality-of-life feature is a switch on the Settings screen. */
    public static final String[][] OPTIONS = {
            // key, label, default, group, explanation
            {"auto", "Get new shots when you connect", "0", "Getting shots", "Everything newer than the last shots you got"},
            {"fastTransfer", "Fast transfer", "1", "Getting shots", "Faster, and every file checked to the last byte. Off: the slower standard way"},
            {"parallel", "Two files at once", "1", "Getting shots", "Keeps the Wi-Fi busy between files"},
            {"skipImported", "Skip shots already on the phone", "1", "Getting shots", ""},
            {"compress", "Compress when it saves time", "1", "Getting shots", "Usually off for JPG and RAW, decided per file"},
            {"resume", "Resume interrupted transfers", "1", "Getting shots", ""},
            {"deleteAfter", "Delete from the camera after saving", "0", "Getting shots", "Only once the copy on the phone is checked and saved. Only the files you got: JPG only leaves the RAW"},
            {"retry", "Retry failed transfers", "1", "Getting shots", ""},
            {"badges", "Show RAW and JPG labels", "1", "Gallery", ""},
            {"bursts", "Stack bursts and similar shots", "1", "Gallery", "Shots fired in a row, or taken seconds apart that look alike, become one stack showing the top pick. Tap it to swipe through, long-press to select it all"},
            {"bigThumbs", "Sharper thumbnails", "0", "Gallery", "Uses more of the camera's Wi-Fi"},
            {"tapPreview", "Tap opens the photo", "1", "Gallery", "Off: tap selects"},
            {"swipe", "Swipe between photos", "1", "Gallery", ""},
            {"prefetch", "Load nearby photos ahead", "1", "Gallery", "Swiping and zooming feel instant"},
            {"shoots", "Group shots into shoots", "1", "Gallery", "A new shoot starts after a two-hour break. Tap a heading to select it, long-press to name it"},
            {"autoConnect", "Connect when the app opens", "1", "Connection", ""},
            {"location", "Add where each shot was taken", "1", "Location", "From this phone's location at the time. Kept on the phone"},
            {"shareSized", "Share at the size each app keeps", "1", "Gallery", "WhatsApp, Instagram, Facebook and Telegram get a copy at their own size: sharper and faster than letting them shrink 24 MP"},
            {"saveHeic", "Save edits as HEIC", "0", "Editing", "About half the size of a JPG and looks the same. Most apps open it; some older ones don't"},
            {"lensFix", "Correct the lens in RAW edits", "1", "Editing", "Straightens bent lines and evens out dark corners and colour fringes, from the camera's own data for the lens"},
            {"aiGpu", "AI on the graphics chip", "0", "Editing", "Depth, erasing and the masks' models finish sooner, but the phone can stutter or get warm while they work. Off: on the processor, gently. Real-ESRGAN always uses it"},
            {"upscaleBg", "Make copies larger in the background", "1", "Editing", "With Larger on, the copy is saved at once and made larger afterwards, with a notification, while you carry on. Off: saving waits for it"},
            {"ultraHdr", "Start new edits with HDR on", "0", "Editing", "Each edit can be HDR or not: this only sets how new ones start. HDR photos glow on HDR screens (Android 14 and later); other viewers see a normal JPG"},
            {"stripLocation", "Remove location when sharing", "1", "Location", "Shared copies leave out where the shot was taken. Your own files keep it"},
            {"autoUpdate", "Check for updates", "1", "Updates", "Looks for a new AlphaLink on GitHub once a day, for the phone and the camera"},
            {"autoCheck", "Check new shots for blur and closed eyes", "1", "Editing", "On the phone, offline, for shots on the phone (JPG or RAW). Each gets a score; filter Blurry, Eyes closed or Best, or sort Best first"},
            {"batterySaver", "Battery saver", "0", "Battery", "On the battery: checking shots and making copies larger wait for the charger, AI in the editor works gently on one thread, location uses less power"},
            {"autoReconnect", "Reconnect if Wi-Fi drops", "1", "Connection", ""},
            {"haptic", "Vibrate when a shot is saved", "1", "Feedback", ""},
            {"screenOn", "Keep the screen on while connected", "1", "Feedback", ""},
            {"stats", "Show speed and time left", "1", "Feedback", "Includes the Wi-Fi link rate"},
            {"onlyNew", "Show only shots not on the phone", "0", "", ""},
    };

    public String str(String key) { return p.getString(key, null); }

    /** Every text value kept (edits among them), for finding what still points at a file. */
    java.util.List<String> strings() {
        java.util.List<String> out = new java.util.ArrayList<String>();
        for (Object v : p.getAll().values()) if (v instanceof String) out.add((String) v);
        return out;
    }
    public void setStr(String key, String v) { p.edit().putString(key, v).apply(); }

    public boolean opt(String key) {
        for (String[] o : OPTIONS)
            if (o[0].equals(key))
                return p.getBoolean(key, o[2].equals("1"));
        return p.getBoolean(key, false);
    }

    public void setOpt(String key, boolean value) {
        p.edit().putBoolean(key, value).apply();
    }

    public boolean auto() { return opt("auto"); }
    public void setAuto(boolean b) { setOpt("auto", b); }

    public boolean onlyNew() { return opt("onlyNew"); }
    public void setOnlyNew(boolean b) { setOpt("onlyNew", b); }

    public int columns() { return p.getInt("columns", 4); }

    // Sort orders for the gallery
    public static final String[] SORTS = { "Newest first", "Oldest first", "Best first", "File name", "Largest first" };
    public String sort() { return p.getString("sort", SORTS[0]); }
    public void setSort(String s) { p.edit().putString("sort", s).apply(); }
    public void setColumns(int c) { p.edit().putInt("columns", c).apply(); }

    public boolean isImported(String key) { return imported.contains(key); }

    public Uri importedUri(String key) {
        String s = imported.getString(key, null);
        return s == null ? null : Uri.parse(s);
    }

    public void markImported(String key, Uri uri) {
        imported.edit().putString(key, uri.toString()).apply();
    }

    /** The same, noting which shot it was (size and time on the card), so a file name used again is told apart. */
    public void markImported(String key, Uri uri, long size, long time) {
        imported.edit().putString(key, uri.toString()).apply();
        p.edit().putString("fp:" + key, size + "/" + time).apply();
    }

    /**
     * A file on the card has the name of one already on the phone but is another shot (the
     * camera's numbering started again, or a new card): the phone's copy no longer stands for it.
     */
    public void checkSameShot(String key, long size, long time) {
        String fp = p.getString("fp:" + key, null);
        if (fp == null || size <= 0 || !imported.contains(key)) return;
        try {
            String[] v = fp.split("/");
            long s0 = Long.parseLong(v[0]), t0 = Long.parseLong(v[1]);
            if (s0 != size || Math.abs(t0 - time) > 2000) {
                imported.edit().remove(key).apply();
                p.edit().remove("fp:" + key).apply();
            }
        } catch (Exception ignored) {}
    }

    /** Turn the user added to a shot in the viewer: 0, 90, 180 or 270 degrees clockwise. */
    public int rotation(String id) { return p.getInt("rot:" + id, 0); }
    public void setRotation(String id, int deg) {
        if (deg == 0) p.edit().remove("rot:" + id).apply();
        else p.edit().putInt("rot:" + id, deg).apply();
    }

    public void forgetImported(String key) {
        imported.edit().remove(key).apply();
    }

    /** True when every file the chosen format asks for is already on the phone. */
    public boolean isPhotoImported(Photo ph) {
        String f = format();
        boolean wantJpg = f.equals(FORMAT_JPG) || f.equals(FORMAT_BOTH) || !ph.hasRaw();
        boolean wantRaw = (f.equals(FORMAT_RAW) || f.equals(FORMAT_BOTH)) && ph.hasRaw();
        if (wantJpg && ph.hasJpg() && !isImported(ph.id + ".JPG")) return false;
        if (wantRaw && !isImported(ph.id + ".ARW")) return false;
        return wantJpg || wantRaw;
    }

    public boolean anyImported(Photo ph) {
        return isImported(ph.id + ".JPG") || isImported(ph.id + ".ARW");
    }
}
