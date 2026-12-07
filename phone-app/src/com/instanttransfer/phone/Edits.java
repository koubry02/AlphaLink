package com.instanttransfer.phone;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A photo's edits: each one its own settings and, once saved, its own copy. The original is never
 * touched. Kept as "versions:ID" (a list of {p: settings, uri: saved copy, t: when}) and
 * "version:ID" (the one last worked on); "edit:ID" mirrors that one for the rest of the app.
 */
final class Edits {
    private Edits() {}

    static JSONArray all(Store s, String id) {
        JSONArray vs;
        try { vs = new JSONArray(s.str("versions:" + id) == null ? "[]" : s.str("versions:" + id)); } catch (Exception e) { vs = new JSONArray(); }
        String cur = s.str("edit:" + id);
        try {
            if (vs.length() == 0 && cur != null) { // from before edits had versions
                JSONObject o = new JSONObject();
                o.put("p", cur);
                if (s.str("edited:" + id) != null && !s.str("edited:" + id).equals("1")) o.put("uri", s.str("edited:" + id));
                o.put("t", System.currentTimeMillis());
                vs.put(o);
                put(s, id, vs, 0);
            } else if (cur != null && vs.length() > 0) { // changed elsewhere (edits applied to many shots)
                JSONObject o = vs.getJSONObject(current(s, id, vs));
                if (!cur.equals(o.optString("p"))) { o.put("p", cur); put(s, id, vs, current(s, id, vs)); }
            }
        } catch (Exception ignored) {}
        return vs;
    }

    static int count(Store s, String id) {
        return all(s, id).length();
    }

    static int current(Store s, String id, JSONArray vs) {
        int c = 0;
        try { c = Integer.parseInt(s.str("version:" + id)); } catch (Exception ignored) {}
        return Math.max(0, Math.min(vs.length() - 1, c));
    }

    static void put(Store s, String id, JSONArray vs, int cur) {
        if (vs.length() == 0) {
            s.setStr("versions:" + id, null);
            s.setStr("version:" + id, null);
            s.setStr("edit:" + id, null);
            return;
        }
        cur = Math.max(0, Math.min(vs.length() - 1, cur));
        s.setStr("versions:" + id, vs.toString());
        s.setStr("version:" + id, String.valueOf(cur));
        try { s.setStr("edit:" + id, vs.getJSONObject(cur).getString("p")); } catch (Exception ignored) {}
    }

    static EditParams params(JSONArray vs, int i) {
        try { return EditParams.of(new JSONObject(vs.getJSONObject(i).getString("p"))); } catch (Exception e) { return null; }
    }

    static String uri(JSONArray vs, int i) {
        try { return vs.getJSONObject(i).optString("uri", null); } catch (Exception e) { return null; }
    }

    /** True when the saved copy at uri was written as an HDR photo. */
    static boolean hdr(Store s, String uri) {
        return uri != null && s.str("hdr:" + uri) != null;
    }

    /**
     * For a saved copy made larger with AI: its tag ("AI 2×"), "AI …" while it's being made larger,
     * or null for a copy at its own size.
     */
    static String largerTag(Store s, String uri) {
        String v = uri == null ? null : s.str("larger:" + uri);
        if (v == null) return null;
        if (!v.equals("wait")) return "AI " + v;
        Integer p = UpscaleService.progress.get(uri);
        return p == null ? null : p < 0 ? "AI \u2026" : "AI " + p + "%";
    }

    /** What a saved copy being made larger is at, for its caption, or null when it isn't. */
    static String largerState(Store s, String uri) {
        if (uri == null || !"wait".equals(s.str("larger:" + uri))) return null;
        Integer p = UpscaleService.progress.get(uri);
        return p == null ? null : p < 0 ? "larger soon" : "getting larger";
    }

    /** The tag of the shot's newest saved edit when it was made larger (see largerTag), or null. */
    static String latestLarger(Store s, String id) {
        android.net.Uri u = EditView.latest(s, id);
        return u == null ? null : largerTag(s, u.toString());
    }

    /** True when the shot's newest saved edit is an HDR photo. */
    static boolean latestHdr(Store s, String id) {
        android.net.Uri u = EditView.latest(s, id);
        return u != null && hdr(s, u.toString());
    }

    static void remove(Store s, String id, int i) {
        JSONArray vs = all(s, id), out = new JSONArray();
        for (int k = 0; k < vs.length(); k++) if (k != i) try { out.put(vs.get(k)); } catch (Exception ignored) {}
        int cur = current(s, id, vs);
        put(s, id, out, cur > i ? cur - 1 : cur);
        if (out.length() == 0) s.setStr("edited:" + id, null);
    }
}
