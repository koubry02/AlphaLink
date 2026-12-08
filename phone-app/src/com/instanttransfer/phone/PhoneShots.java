package com.instanttransfer.phone;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * Pictures from this phone (its own camera, downloads, anything the phone's picker offers) added to
 * the library, to look at, edit and share like the camera's shots. AlphaLink only reads them: the
 * files stay where they are and are never changed; edits are saved as new copies as usual.
 * They live under the pseudo camera "phone", with the picked file as their imported JPG.
 */
final class PhoneShots {
    static final String CAM = "phone";
    static final int REQ = 43;

    private PhoneShots() {}

    static boolean is(Photo p) {
        return CAM.equals(p.cam);
    }

    /** Opens the phone's picker for pictures. */
    static void pick(MainActivity a) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            a.startActivityForResult(i, REQ);
        } catch (Exception e) {
            a.toast("This phone has no picker for pictures");
        }
    }

    /** The picker's answer: adds what was picked. Returns how many were new; blocks. */
    static int add(MainActivity a, Intent data) {
        java.util.List<Uri> uris = new java.util.ArrayList<Uri>();
        if (data.getClipData() != null)
            for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        JSONObject root = load();
        JSONArray arr = root.optJSONArray("photos");
        int added = 0;
        for (Uri u : uris) {
            try {
                a.getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {} // some pickers only lend it: still fine until the phone restarts
            String key = Integer.toHexString(u.toString().hashCode()) + Long.toHexString(u.toString().length());
            if (a.store.isImported(CAM + "/Phone/" + key + ".JPG")) continue; // already in the library (ids are cam/Phone/key)
            String name = null;
            long size = 0, modified = 0;
            try {
                Cursor c = a.getContentResolver().query(u, null, null, null, null);
                if (c != null) {
                    if (c.moveToFirst()) {
                        int n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME), s = c.getColumnIndex(OpenableColumns.SIZE);
                        int m = c.getColumnIndex("last_modified");
                        if (n >= 0) name = c.getString(n);
                        if (s >= 0) size = c.getLong(s);
                        if (m >= 0) modified = c.getLong(m);
                    }
                    c.close();
                }
            } catch (Exception ignored) {}
            if (name == null) name = "Photo " + (arr.length() + 1);
            long taken = takenAt(a, u);
            if (taken <= 0) taken = modified > 0 ? modified : System.currentTimeMillis();
            try {
                JSONObject o = new JSONObject();
                o.put("id", "Phone/" + key);
                o.put("folder", "Phone");
                int dot = name.lastIndexOf('.');
                o.put("base", dot > 0 ? name.substring(0, dot) : name);
                o.put("time", taken);
                o.put("jpg", Math.max(1, size));
                o.put("uri", u.toString());
                o.put("type", typeOf(a.getContentResolver().getType(u), name));
                arr.put(o);
                a.store.markImported(CAM + "/Phone/" + key + ".JPG", u);
                added++;
            } catch (Exception ignored) {}
        }
        save(root);
        return added;
    }

    /** The picture's kind for labels, from its MIME type, else its name. */
    static String typeOf(String mime, String name) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.US);
        if (m.contains("dng")) return "DNG";
        if (m.contains("heic") || m.contains("heif")) return "HEIC";
        if (m.equals("image/jpeg") || m.equals("image/jpg")) return "JPG";
        if (m.equals("image/png")) return "PNG";
        if (m.equals("image/webp")) return "WEBP";
        if (m.equals("image/avif")) return "AVIF";
        if (m.equals("image/gif")) return "GIF";
        int dot = name == null ? -1 : name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot + 1).toUpperCase(Locale.US) : "";
        if (ext.equals("JPEG")) return "JPG";
        if (ext.equals("HEIF")) return "HEIC";
        if (ext.matches("[A-Z0-9]{2,5}")) return ext;
        if (m.startsWith("image/") && m.length() > 6 && m.length() < 16) return m.substring(6).toUpperCase(Locale.US);
        return "JPG";
    }

    /** Pictures added before 5.67 have no kind yet: finds it once. Returns whether any changed; blocks. */
    static boolean fillTypes(MainActivity a) {
        JSONObject root = load();
        JSONArray arr = root.optJSONArray("photos");
        boolean changed = false;
        for (int k = 0; k < arr.length(); k++) {
            JSONObject o = arr.optJSONObject(k);
            if (o == null || o.has("type")) continue;
            String mime = null;
            try { mime = a.getContentResolver().getType(Uri.parse(o.optString("uri"))); } catch (Exception ignored) {}
            if (mime == null) continue; // not reachable now: try again next time
            String name = null;
            try {
                Cursor c = a.getContentResolver().query(Uri.parse(o.optString("uri")), new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null);
                if (c != null) { if (c.moveToFirst()) name = c.getString(0); c.close(); }
            } catch (Exception ignored) {}
            try { o.put("type", typeOf(mime, name)); changed = true; } catch (Exception ignored) {}
        }
        if (changed) save(root);
        return changed;
    }

    /** Takes pictures out of the library. The files on the phone stay as they are. */
    static void remove(MainActivity a, List<Photo> shots) {
        JSONObject root = load();
        JSONArray arr = root.optJSONArray("photos"), keep = new JSONArray();
        java.util.Set<String> ids = new java.util.HashSet<String>();
        for (Photo p : shots) if (is(p)) ids.add(p.id);
        for (int k = 0; k < arr.length(); k++) {
            JSONObject o = arr.optJSONObject(k);
            String id = CAM + "/" + o.optString("id");
            if (!ids.contains(id)) { keep.put(o); continue; }
            Uri u = a.store.importedUri(id + ".JPG");
            a.store.forgetImported(id + ".JPG");
            if (u != null) try { a.getContentResolver().releasePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
        }
        try { root.put("photos", keep); } catch (Exception ignored) {}
        save(root);
    }

    /** When the picture was taken, from its Exif, or 0. */
    private static long takenAt(MainActivity a, Uri u) {
        try {
            InputStream in = a.getContentResolver().openInputStream(u);
            try {
                android.media.ExifInterface e = new android.media.ExifInterface(in);
                String t = e.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL);
                if (t == null) t = e.getAttribute(android.media.ExifInterface.TAG_DATETIME);
                if (t == null) return 0;
                java.util.Date d = new java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(t);
                return d == null ? 0 : d.getTime();
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return 0;
        }
    }

    private static JSONObject load() {
        try {
            byte[] b = Library.read(Library.listFile(CAM));
            if (b != null) {
                JSONObject o = new JSONObject(new String(b, "UTF-8"));
                if (o.optJSONArray("photos") == null) o.put("photos", new JSONArray());
                return o;
            }
        } catch (Exception ignored) {}
        JSONObject o = new JSONObject();
        try { o.put("photos", new JSONArray()); } catch (Exception ignored) {}
        return o;
    }

    private static void save(JSONObject root) {
        try {
            java.io.File f = Library.listFile(CAM), tmp = new java.io.File(f.getParentFile(), "photos.tmp");
            java.io.FileOutputStream o = new java.io.FileOutputStream(tmp);
            try { o.write(root.toString().getBytes("UTF-8")); } finally { o.close(); }
            tmp.renameTo(f);
        } catch (Exception ignored) {}
    }
}
