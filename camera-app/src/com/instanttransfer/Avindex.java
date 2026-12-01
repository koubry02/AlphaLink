package com.instanttransfer;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * The camera's own image database (Sony's AvindexStore, what playback reads). Deleting a shot
 * through it keeps playback in step, the way a delete on the camera does. Everything goes through
 * reflection: the provider is in the firmware, and its shape is checked at run time.
 */
final class Avindex {
    private static final String STORE = "com.sony.scalar.provider.AvindexStore";
    private static final String MEDIA = STORE + "$Images$Media";

    private Avindex() {}

    /** Content URIs of the image tables, one per medium (the card). */
    private static List<Uri> uris() throws Exception {
        List<Uri> out = new ArrayList<Uri>();
        Class<?> store = Class.forName(STORE);
        Class<?> media = Class.forName(MEDIA);
        String[] ids = null;
        try {
            ids = (String[]) store.getMethod("getExternalMediaIds").invoke(null);
        } catch (NoSuchMethodException ignored) {}
        Method byId = null;
        try { byId = media.getMethod("getContentUri", String.class); } catch (NoSuchMethodException ignored) {}
        if (ids != null && byId != null)
            for (String id : ids) out.add((Uri) byId.invoke(null, id));
        if (out.isEmpty())
            for (String f : new String[] { "EXTERNAL_CONTENT_URI", "EXTERNAL_DEFAULT_CONTENT_URI", "CONTENT_URI" })
                try { out.add((Uri) media.getField(f).get(null)); } catch (Throwable ignored) {}
        return out;
    }

    /** Row ids in the database that belong to this shot (by file name in any text column). */
    private static List<Long> rows(ContentResolver cr, Uri u, CardScanner.Shot s) {
        List<Long> out = new ArrayList<Long>();
        Cursor c = cr.query(u, null, null, null, null);
        if (c == null) return out;
        try {
            int idCol = c.getColumnIndex("_id");
            String[] names = c.getColumnNames();
            while (c.moveToNext()) {
                boolean match = false;
                for (int i = 0; i < names.length && !match; i++) {
                    String v;
                    try { v = c.getString(i); } catch (Throwable t) { continue; }
                    if (v == null) continue;
                    if (s.jpg != null && v.endsWith(s.jpg.getName())) match = true;
                    if (s.raw != null && v.endsWith(s.raw.getName())) match = true;
                    if (v.endsWith(s.folder + "/" + s.base)) match = true;
                }
                if (match && idCol >= 0) out.add(c.getLong(idCol));
            }
        } finally {
            c.close();
        }
        return out;
    }

    /** True when the database removed this shot's entry. Throws when the database can't be used. */
    static boolean delete(Context ctx, CardScanner.Shot s) throws Exception {
        if (ctx == null) throw new IllegalStateException("no context");
        ContentResolver cr = ctx.getContentResolver();
        boolean any = false;
        for (Uri u : uris()) {
            for (long id : rows(cr, u, s)) {
                int n = cr.delete(Uri.withAppendedPath(u, String.valueOf(id)), null, null);
                if (n <= 0) n = cr.delete(u, "_id=?", new String[] { String.valueOf(id) });
                any |= n > 0;
            }
        }
        if (!any) throw new IllegalStateException("shot not found in the image database");
        return true;
    }

    /** What the database offers on this camera, for diagnostics. */
    static JSONObject probe(Context ctx) throws JSONException {
        JSONObject o = new JSONObject();
        try {
            Class<?> store = Class.forName(STORE);
            JSONArray m = new JSONArray();
            for (Method x : store.getMethods()) if (x.getDeclaringClass() == store) m.put(x.toString());
            o.put("storeMethods", m);
            Class<?> media = Class.forName(MEDIA);
            JSONArray mm = new JSONArray();
            for (Method x : media.getMethods()) if (x.getDeclaringClass() == media) mm.put(x.toString());
            o.put("mediaMethods", mm);
            JSONArray tables = new JSONArray();
            for (Uri u : uris()) {
                JSONObject t = new JSONObject();
                t.put("uri", u.toString());
                Cursor c = ctx == null ? null : ctx.getContentResolver().query(u, null, null, null, null);
                if (c != null) {
                    try {
                        t.put("rows", c.getCount());
                        t.put("columns", new JSONArray(java.util.Arrays.asList(c.getColumnNames())));
                        if (c.moveToFirst()) {
                            JSONObject row = new JSONObject();
                            for (int i = 0; i < c.getColumnCount(); i++)
                                try { row.put(c.getColumnName(i), c.getString(i)); } catch (Throwable ignored) {}
                            t.put("first", row);
                        }
                    } finally {
                        c.close();
                    }
                }
                tables.put(t);
            }
            o.put("tables", tables);
        } catch (Throwable t) {
            o.put("error", String.valueOf(t));
        }
        return o;
    }
}
