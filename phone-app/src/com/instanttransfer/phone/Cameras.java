package com.instanttransfer.phone;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The cameras this phone knows. A camera is known by the id its AlphaLink reports; until then
 * (or with a camera app older than 4.0) by an id made from its Wi-Fi name.
 */
final class Cameras {
    static final class Cam {
        String id, ssid, password, name, model, version;
        long lastSeen, offset; // offset: phone clock minus camera clock, ms
        int shots;
        boolean setup; // its first-connection page was done

        JSONObject json() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("ssid", ssid); o.put("password", password); o.put("name", name);
            o.put("model", model); o.put("version", version); o.put("lastSeen", lastSeen);
            o.put("offset", offset); o.put("shots", shots); o.put("setup", setup);
            return o;
        }

        static Cam of(JSONObject o) {
            Cam c = new Cam();
            c.id = o.optString("id"); c.ssid = o.optString("ssid", null); c.password = o.optString("password", null);
            c.name = o.optString("name", null); c.model = o.optString("model", null); c.version = o.optString("version", null);
            c.lastSeen = o.optLong("lastSeen"); c.offset = o.optLong("offset"); c.shots = o.optInt("shots");
            c.setup = o.optBoolean("setup");
            return c;
        }

        /** The nickname, else the model, else the Wi-Fi name. */
        String label() {
            if (name != null && name.length() > 0) return name;
            if (model != null && model.length() > 0) return model.replace("ILCE-", "α");
            if (ssid != null) return ssid.contains(":") ? ssid.substring(ssid.indexOf(':') + 1).replace("ILCE-", "α") : ssid;
            return "Camera";
        }

        boolean synthetic() { return id.startsWith("s"); }
    }

    private Cameras() {}

    static String syntheticId(String ssid) {
        return "s" + Integer.toHexString(ssid == null ? 0 : ssid.hashCode());
    }

    static List<Cam> all(Store s) {
        List<Cam> out = new ArrayList<Cam>();
        try {
            JSONArray a = new JSONArray(s.str("cameras") == null ? "[]" : s.str("cameras"));
            for (int i = 0; i < a.length(); i++) out.add(Cam.of(a.getJSONObject(i)));
        } catch (Exception ignored) {}
        return out;
    }

    static void save(Store s, List<Cam> list) {
        try {
            JSONArray a = new JSONArray();
            for (Cam c : list) a.put(c.json());
            s.setStr("cameras", a.toString());
        } catch (Exception ignored) {}
    }

    static Cam get(Store s, String id) {
        if (id == null) return null;
        for (Cam c : all(s)) if (c.id.equals(id)) return c;
        return null;
    }

    static Cam current(Store s) {
        return get(s, s.str("camera"));
    }

    static void put(Store s, Cam cam) {
        List<Cam> list = all(s);
        boolean found = false;
        for (int i = 0; i < list.size(); i++)
            if (list.get(i).id.equals(cam.id)) { list.set(i, cam); found = true; }
        if (!found) list.add(cam);
        save(s, list);
    }

    static void remove(Store s, String id) {
        List<Cam> list = all(s);
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).id.equals(id)) list.remove(i);
        save(s, list);
        if (id.equals(s.str("camera"))) s.setStr("camera", list.isEmpty() ? null : list.get(0).id);
    }

    /**
     * Wi-Fi details from the N mark or typed in: the camera with that network becomes current,
     * or a new one is added. The first camera also takes over shots imported before 4.0.
     */
    static Cam useWifi(Store s, String ssid, String password) {
        for (Cam c : all(s))
            if (ssid.equals(c.ssid)) {
                c.password = password;
                put(s, c);
                s.setStr("camera", c.id);
                return c;
            }
        Cam c = new Cam();
        c.id = syntheticId(ssid);
        c.ssid = ssid;
        c.password = password;
        boolean first = all(s).isEmpty();
        put(s, c);
        s.setStr("camera", c.id);
        if (first) s.adoptLegacy(c.id);
        return c;
    }

    /**
     * The camera answered with its real id. A camera known only by its Wi-Fi name so far takes
     * that id (and its history moves along); a known id just gets fresh details.
     */
    static Cam identify(Store s, Cam cur, String realId, String model, String version, long offset) {
        if (realId != null && realId.length() > 0 && !realId.equals(cur.id)) {
            Cam known = get(s, realId);
            if (known != null) {
                if (cur.synthetic()) { s.movePrefix(cur.id, realId); Library.move(s, cur.id, realId); remove(s, cur.id); }
                known.ssid = cur.ssid;
                known.password = cur.password;
                cur = known;
            } else {
                String old = cur.id;
                remove(s, old);
                cur.id = realId;
                s.movePrefix(old, realId);
                Library.move(s, old, realId);
            }
        }
        if (model != null) cur.model = model;
        if (version != null) cur.version = version;
        cur.offset = offset;
        cur.lastSeen = System.currentTimeMillis();
        put(s, cur);
        s.setStr("camera", cur.id);
        return cur;
    }
}
