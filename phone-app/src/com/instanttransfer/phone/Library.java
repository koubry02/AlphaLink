package com.instanttransfer.phone;

import android.content.Context;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * What the phone remembers of each camera's card, so the gallery works with no camera nearby:
 * the last shot list, and the small thumbnails, per camera.
 */
final class Library {
    static Context ctx;

    private Library() {}

    private static File dir(String cam) {
        File d = new File(ctx.getFilesDir(), "library/" + cam);
        d.mkdirs();
        return d;
    }

    /**
     * Saves the camera's list. Shots already on the phone that the card no longer has stay in it,
     * marked "gone", so deleting on the camera never takes them out of the library.
     */
    static synchronized void saveList(String cam, byte[] json) { // one writer at a time: the app and Send as you shoot both save lists
        try {
            JSONObject now = new JSONObject(new String(json, "UTF-8"));
            org.json.JSONArray arr = now.optJSONArray("photos");
            if (arr == null) { arr = new org.json.JSONArray(); now.put("photos", arr); }
            java.util.Set<String> ids = new java.util.HashSet<String>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                ids.add(o.optString("id"));
                if (Hub.store != null) { // a name used again for another shot: not "on the phone" any more
                    String id = cam + "/" + o.optString("id");
                    Hub.store.checkSameShot(id + ".JPG", o.optLong("jpg", 0), o.optLong("time"));
                    Hub.store.checkSameShot(id + ".ARW", o.optLong("raw", 0), o.optLong("time"));
                }
            }
            byte[] old = read(new File(dir(cam), "photos.json"));
            if (old != null && Hub.store != null) {
                org.json.JSONArray was = new JSONObject(new String(old, "UTF-8")).optJSONArray("photos");
                if (was != null) for (int i = 0; i < was.length(); i++) {
                    JSONObject o = was.optJSONObject(i);
                    if (o == null || ids.contains(o.optString("id"))) continue;
                    String id = cam + "/" + o.optString("id");
                    if (Hub.store.isImported(id + ".JPG") || Hub.store.isImported(id + ".ARW")) {
                        o.put("gone", true);
                        arr.put(o);
                    }
                }
            }
            json = now.toString().getBytes("UTF-8");
        } catch (Exception ignored) {}
        try {
            File f = new File(dir(cam), "photos.json"), tmp = new File(dir(cam), "photos.tmp");
            FileOutputStream o = new FileOutputStream(tmp);
            try { o.write(json); } finally { o.close(); }
            tmp.renameTo(f);
        } catch (Exception ignored) {}
    }

    /** Forgets one shot from its camera's kept list (deleted from the phone and no longer on the card). */
    static synchronized void forgetShot(Photo p) {
        try {
            File f = listFile(p.cam);
            byte[] b = read(f);
            if (b == null) return;
            JSONObject root = new JSONObject(new String(b, "UTF-8"));
            org.json.JSONArray arr = root.optJSONArray("photos"), keep = new org.json.JSONArray();
            if (arr == null) return;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && !(p.cam + "/" + o.optString("id")).equals(p.id)) keep.put(o);
            }
            root.put("photos", keep);
            File tmp = new File(f.getParentFile(), "photos.tmp");
            FileOutputStream o = new FileOutputStream(tmp);
            try { o.write(root.toString().getBytes("UTF-8")); } finally { o.close(); }
            tmp.renameTo(f);
        } catch (Exception ignored) {}
    }

    /** Where a camera's list is kept. */
    static File listFile(String cam) {
        return new File(dir(cam), "photos.json");
    }

    static List<Photo> loadList(String cam) {
        try {
            byte[] b = read(new File(dir(cam), "photos.json"));
            if (b != null) return Photo.parseList(new JSONObject(new String(b, "UTF-8")), cam);
        } catch (Exception ignored) {}
        return new ArrayList<Photo>();
    }

    /** Every known camera's shots, newest list per camera, for the gallery while not connected. */
    static List<Photo> loadAll(Store s) {
        List<Photo> out = new ArrayList<Photo>();
        for (Cameras.Cam c : Cameras.all(s)) out.addAll(loadList(c.id));
        out.addAll(loadList(PhoneShots.CAM)); // pictures added from this phone
        return out;
    }

    static File thumbFile(Photo p) {
        return new File(dir(p.cam), "t_" + p.folder + "_" + p.base + ".jpg");
    }

    static void saveThumb(Photo p, byte[] jpeg) {
        try {
            File f = thumbFile(p);
            if (f.exists()) return;
            FileOutputStream o = new FileOutputStream(f);
            try { o.write(jpeg); } finally { o.close(); }
        } catch (Exception ignored) {}
    }

    static byte[] readThumb(Photo p) {
        return read(thumbFile(p));
    }

    /** EXIF orientation of a kept thumbnail (1..8), 0 when unknown. */
    static void saveOrient(Photo p, int o) {
        try {
            FileOutputStream f = new FileOutputStream(new File(dir(p.cam), "o_" + p.folder + "_" + p.base));
            try { f.write(o); } finally { f.close(); }
        } catch (Exception ignored) {}
    }

    static int readOrient(Photo p) {
        byte[] b = read(new File(dir(p.cam), "o_" + p.folder + "_" + p.base));
        return b != null && b.length == 1 ? b[0] : 0;
    }

    static synchronized void move(Store s, String from, String to) {
        File a = new File(ctx.getFilesDir(), "library/" + from), b = new File(ctx.getFilesDir(), "library/" + to);
        if (!a.exists()) return;
        if (!b.exists()) { a.renameTo(b); return; }
        File[] files = a.listFiles();
        if (files != null) for (File f : files) { File t = new File(b, f.getName()); if (!t.exists()) f.renameTo(t); else f.delete(); }
        a.delete();
        // the list names shots by card path only, so it stays valid under the new id
    }

    static synchronized void forget(String cam) {
        File d = new File(ctx.getFilesDir(), "library/" + cam);
        File[] files = d.listFiles();
        if (files != null) for (File f : files) f.delete();
        d.delete();
    }

    static byte[] read(File f) {
        if (!f.exists()) return null;
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                byte[] b = new byte[(int) f.length()];
                int off = 0, n;
                while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
                return b;
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null;
        }
    }
}
