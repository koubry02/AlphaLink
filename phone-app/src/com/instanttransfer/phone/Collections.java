package com.instanttransfer.phone;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Collections: a named folder in Pictures/AlphaLink that shots go into.
 * One is "on" at a time. A shot belongs to the collection that was on when it was taken
 * (camera time corrected by the camera's offset), or to the one it was moved to or saved into.
 * A collection turns itself off after some hours with nothing new (Settings, default 6).
 */
final class Collections {
    private Collections() {}

    static final class Col {
        String id, name;
        long last;                       // last activity, ms
        final List<long[]> windows = new ArrayList<long[]>(); // [from, to]; to 0 while on

        boolean on() { return !windows.isEmpty() && windows.get(windows.size() - 1)[1] == 0; }

        boolean covers(long t) {
            for (long[] w : windows) if (t >= w[0] && (w[1] == 0 || t <= w[1])) return true;
            return false;
        }

        String folder() {
            String n = name.replaceAll("[^\\p{L}\\p{N} ._()\\-·,]", "").trim();
            if (n.length() == 0) n = "Collection";
            return Importer.FOLDER + n + "/";
        }
    }

    static List<Col> all(Store s) {
        List<Col> out = new ArrayList<Col>();
        try {
            String v = s.str("collections");
            if (v == null) return out;
            JSONArray a = new JSONArray(v);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Col c = new Col();
                c.id = o.getString("id");
                c.name = o.optString("name", "Collection");
                c.last = o.optLong("last");
                JSONArray w = o.optJSONArray("w");
                if (w != null) for (int k = 0; k < w.length(); k++) {
                    JSONArray p = w.getJSONArray(k);
                    c.windows.add(new long[] { p.getLong(0), p.getLong(1) });
                }
                out.add(c);
            }
        } catch (Exception ignored) {}
        return out;
    }

    static void save(Store s, List<Col> list) {
        try {
            JSONArray a = new JSONArray();
            for (Col c : list) {
                JSONObject o = new JSONObject();
                o.put("id", c.id);
                o.put("name", c.name);
                o.put("last", c.last);
                JSONArray w = new JSONArray();
                for (long[] p : c.windows) w.put(new JSONArray().put(p[0]).put(p[1]));
                o.put("w", w);
                a.put(o);
            }
            s.setStr("collections", a.toString());
        } catch (Exception ignored) {}
        cache = null;
    }

    static Col get(Store s, String id) {
        if (id == null) return null;
        for (Col c : all(s)) if (c.id.equals(id)) return c;
        return null;
    }

    static int hours(Store s) {
        String v = s.str("colHours");
        try { return v == null ? 6 : Integer.parseInt(v); } catch (Exception e) { return 6; }
    }

    /** The collection that's on, after turning off one that's been quiet too long. */
    static Col active(Store s) {
        List<Col> list = all(s);
        long now = System.currentTimeMillis(), quiet = hours(s) * 3600000L;
        boolean changed = false;
        Col on = null;
        for (Col c : list) {
            if (!c.on()) continue;
            if (quiet > 0 && now - c.last > quiet) {
                c.windows.get(c.windows.size() - 1)[1] = c.last + quiet;
                changed = true;
            } else on = c;
        }
        if (changed) save(s, list);
        return on;
    }

    /** Starts a new collection and turns off the one that was on. */
    static Col start(Store s, String name) {
        List<Col> list = all(s);
        long now = System.currentTimeMillis();
        for (Col c : list) if (c.on()) c.windows.get(c.windows.size() - 1)[1] = now;
        Col c = new Col();
        c.id = Long.toString(now, 36);
        c.name = name;
        c.last = now;
        c.windows.add(new long[] { now, 0 });
        list.add(0, c);
        save(s, list);
        return c;
    }

    /** A collection that isn't on: shots join it only by being moved in. */
    static Col create(Store s, String name) {
        List<Col> list = all(s);
        Col c = new Col();
        long now = System.currentTimeMillis();
        c.id = Long.toString(now, 36);
        c.name = name;
        c.last = now;
        list.add(0, c);
        save(s, list);
        return c;
    }

    static void setOn(Store s, String id, boolean on) {
        List<Col> list = all(s);
        long now = System.currentTimeMillis();
        for (Col c : list) {
            if (c.on() && (on || c.id.equals(id))) c.windows.get(c.windows.size() - 1)[1] = now;
            if (on && c.id.equals(id)) { c.windows.add(new long[] { now, 0 }); c.last = now; }
        }
        save(s, list);
    }

    static void touch(Store s, String id) {
        List<Col> list = all(s);
        for (Col c : list) if (c.id.equals(id)) c.last = System.currentTimeMillis();
        save(s, list);
    }

    /** Shots taken while a collection was on count as activity, so it stays on while shooting. */
    static void noteShots(Store s, List<Photo> shots) {
        List<Col> list = all(s);
        boolean changed = false;
        for (Col c : list) {
            if (!c.on()) continue;
            for (Photo p : shots) {
                Cameras.Cam cam = Cameras.get(s, p.cam);
                long t = p.time + (cam == null ? 0 : cam.offset);
                if (t > c.last && c.covers(t) && t <= System.currentTimeMillis()) { c.last = t; changed = true; }
            }
        }
        if (changed) save(s, list);
    }

    static void rename(Store s, String id, String name) {
        List<Col> list = all(s);
        for (Col c : list) if (c.id.equals(id)) c.name = name;
        save(s, list);
    }

    /** Forgets the collection; its files stay where they are. */
    static void remove(Store s, String id) {
        List<Col> list = all(s);
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).id.equals(id)) list.remove(i);
        save(s, list);
    }

    private static List<Col> cache;
    private static long cacheAt;
    private static final java.util.Map<String, Long> offsets = new java.util.HashMap<String, Long>();

    /** Collection id of a shot, or null. Moves win; otherwise the time it was taken. */
    static String of(Store s, Photo p) { return of(s, p.id, p.cam, p.time); }

    static String of(Store s, String shotId, String camId, long time) {
        String set = s.str("col:" + shotId);
        if (set != null) return set.length() == 0 ? null : set;
        long now = System.currentTimeMillis();
        if (cache == null || now - cacheAt > 2000) {
            cache = all(s);
            cacheAt = now;
            offsets.clear();
            for (Cameras.Cam c : Cameras.all(s)) offsets.put(c.id, c.offset);
        }
        if (cache.isEmpty()) return null;
        Long off = offsets.get(camId);
        long t = time + (off == null ? 0 : off);
        for (Col c : cache) if (c.covers(t)) return c.id;
        return null;
    }

    static void assign(Store s, String shotId, String colId) {
        s.setStr("col:" + shotId, colId == null ? "" : colId);
    }

    /** A name to start from: "Collection · 6 Dec". */
    static String suggest() {
        return "Collection · " + new java.text.SimpleDateFormat("d MMM", Locale.getDefault()).format(new java.util.Date());
    }

    /** Moves a shot's files on the phone to a folder (MediaStore keeps the same entries). */
    static void moveFiles(Context ctx, Store s, Photo p, String jpgFolder, String rawFolder) {
        for (String ext : new String[] { ".JPG", ".ARW" }) {
            String folder = ext.equals(".JPG") ? jpgFolder : rawFolder;
            Uri u = s.importedUri(p.id + ext);
            if (u == null) continue;
            try {
                ContentValues v = new ContentValues();
                v.put("relative_path", folder);
                ctx.getContentResolver().update(u, v, null, null);
            } catch (Exception ignored) {}
        }
    }
}
