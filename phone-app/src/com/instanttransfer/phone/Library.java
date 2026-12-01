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

    static void saveList(String cam, byte[] json) {
        try {
            File f = new File(dir(cam), "photos.json"), tmp = new File(dir(cam), "photos.tmp");
            FileOutputStream o = new FileOutputStream(tmp);
            try { o.write(json); } finally { o.close(); }
            tmp.renameTo(f);
        } catch (Exception ignored) {}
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

    static void move(Store s, String from, String to) {
        File a = new File(ctx.getFilesDir(), "library/" + from), b = new File(ctx.getFilesDir(), "library/" + to);
        if (!a.exists()) return;
        if (!b.exists()) { a.renameTo(b); return; }
        File[] files = a.listFiles();
        if (files != null) for (File f : files) { File t = new File(b, f.getName()); if (!t.exists()) f.renameTo(t); else f.delete(); }
        a.delete();
        // the list names shots by card path only, so it stays valid under the new id
    }

    static void forget(String cam) {
        File d = new File(ctx.getFilesDir(), "library/" + cam);
        File[] files = d.listFiles();
        if (files != null) for (File f : files) f.delete();
        d.delete();
    }

    private static byte[] read(File f) {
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
