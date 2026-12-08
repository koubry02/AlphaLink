package com.instanttransfer.phone;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** One shot on the camera card: a JPG, an ARW, or both. */
public class Photo {
    /** id is "camera/folder/base": two cameras can both have 100MSDCF/_DSC0001. */
    public final String id, cam, folder, base;
    public final long time, jpg, raw;
    /** Deleted from the camera's card; the phone still has it. */
    public final boolean gone;
    /** A picture from this phone: its real kind ("DNG", "HEIC", "PNG", "JPG"...), else "". */
    public final String type;

    Photo(JSONObject o, String cam) {
        this.cam = cam;
        id = cam + "/" + o.optString("id");
        folder = o.optString("folder");
        base = o.optString("base");
        time = o.optLong("time");
        jpg = o.optLong("jpg", 0);
        raw = o.optLong("raw", 0);
        gone = o.optBoolean("gone");
        type = o.optString("type", "");
    }

    public boolean hasJpg() {
        return jpg > 0;
    }

    public boolean hasRaw() {
        return raw > 0;
    }

    public String badge() {
        if (type.length() > 0) return type;
        if (hasJpg() && hasRaw()) return "RAW+JPG";
        return hasRaw() ? "RAW" : "JPG";
    }

    /** A phone's RAW (DNG), kept as its only file: developed like a RAW, not opened as a picture. */
    public boolean isDng() {
        return "DNG".equals(type);
    }

    /** The kind of its picture file, for labels: "JPG", or a phone picture's own ("HEIC", "PNG"...). */
    public String pictureType() {
        return type.length() > 0 ? type : "JPG";
    }

    static List<Photo> parseList(JSONObject root, String cam) {
        List<Photo> out = new ArrayList<Photo>();
        JSONArray arr = root.optJSONArray("photos");
        if (arr != null)
            for (int i = 0; i < arr.length(); i++)
                out.add(new Photo(arr.optJSONObject(i), cam));
        return out;
    }

    /** Folder and name on the camera's card, for camera requests: "100MSDCF/_DSC0001". */
    public String path() {
        return folder + "/" + base;
    }
}
