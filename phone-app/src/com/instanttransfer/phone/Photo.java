package com.instanttransfer.phone;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** One shot on the camera card: a JPG, an ARW, or both. */
public class Photo {
    public final String id, folder, base;
    public final long time, jpg, raw;

    Photo(JSONObject o) {
        id = o.optString("id");
        folder = o.optString("folder");
        base = o.optString("base");
        time = o.optLong("time");
        jpg = o.optLong("jpg", 0);
        raw = o.optLong("raw", 0);
    }

    public boolean hasJpg() {
        return jpg > 0;
    }

    public boolean hasRaw() {
        return raw > 0;
    }

    public String badge() {
        if (hasJpg() && hasRaw()) return "RAW+JPG";
        return hasRaw() ? "RAW" : "JPG";
    }

    static List<Photo> parseList(JSONObject root) {
        List<Photo> out = new ArrayList<Photo>();
        JSONArray arr = root.optJSONArray("photos");
        if (arr != null)
            for (int i = 0; i < arr.length(); i++)
                out.add(new Photo(arr.optJSONObject(i)));
        return out;
    }
}
