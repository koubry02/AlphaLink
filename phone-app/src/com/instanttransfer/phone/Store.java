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

    public String ssid() { return p.getString("ssid", null); }
    public String password() { return p.getString("password", null); }

    public void setCamera(String ssid, String password) {
        p.edit().putString("ssid", ssid).putString("password", password).apply();
    }

    public String format() { return p.getString("format", FORMAT_JPG); }
    public void setFormat(String f) { p.edit().putString("format", f).apply(); }

    // ---------------------------------------------------------------- QoL switches

    /** Every quality-of-life feature is a switch on the Settings screen. */
    public static final String[][] OPTIONS = {
            // key, label, default, group, explanation
            {"auto", "Get new shots when you connect", "0", "Getting shots", "Everything newer than the last shots you got"},
            {"fastTransfer", "Fast transfer", "1", "Getting shots", "Camera's own UDP link with loss recovery, checked bit for bit. Off: plain HTTP"},
            {"parallel", "Two files at once", "1", "Getting shots", "Keeps the Wi-Fi busy between files"},
            {"skipImported", "Skip shots already on the phone", "1", "Getting shots", ""},
            {"compress", "Compress when it saves time", "1", "Getting shots", "Usually off for JPG and RAW, decided per file"},
            {"resume", "Resume interrupted transfers", "1", "Getting shots", ""},
            {"deleteAfter", "Delete from the camera after saving", "0", "Getting shots", "Only once the copy on the phone is checked and saved. Only the files you got: JPG only leaves the RAW"},
            {"retry", "Retry failed transfers", "1", "Getting shots", ""},
            {"badges", "Show RAW and JPG labels", "1", "Gallery", ""},
            {"bursts", "Group bursts", "1", "Gallery", "Shots fired in a row become one stack. Tap it to swipe through, long-press to select it all"},
            {"bigThumbs", "Sharper thumbnails", "0", "Gallery", "Uses more of the camera's Wi-Fi"},
            {"tapPreview", "Tap opens the photo", "1", "Gallery", "Off: tap selects"},
            {"swipe", "Swipe between photos", "1", "Gallery", ""},
            {"prefetch", "Load nearby photos ahead", "1", "Gallery", "Swiping and zooming feel instant"},
            {"autoConnect", "Connect when the app opens", "1", "Connection", ""},
            {"autoReconnect", "Reconnect if Wi-Fi drops", "1", "Connection", ""},
            {"haptic", "Vibrate when a shot is saved", "1", "Feedback", ""},
            {"screenOn", "Keep the screen on while connected", "1", "Feedback", ""},
            {"stats", "Show speed and time left", "1", "Feedback", "Includes the Wi-Fi link rate"},
            {"onlyNew", "Show only shots not on the phone", "0", "", ""},
    };

    public String str(String key) { return p.getString(key, null); }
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
    public static final String[] SORTS = { "Newest first", "Oldest first", "File name", "Largest first" };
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
