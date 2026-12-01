package com.instanttransfer.phone;

import android.content.Context;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Look packs to download: the colour presets collected by the G'MIC project (gmic.eu), over
 * 1,100 looks in all. AlphaLink fetches a pack from its source when you ask, turns each look
 * into its own format with a description, and keeps it on the phone, offline from then on.
 */
final class LookPacks {
    /** {id, title, made by, category for its looks (null: worked out per look)} */
    static final String[][] PACKS = {
            { "bw", "Films: black and white", "Pat David", "Black and white" },
            { "colorslide", "Films: colour slide", "Pat David", "Film" },
            { "negative_color", "Films: colour negative", "Pat David", "Film" },
            { "negative_new", "Films: negative, newer stocks", "Pat David", "Film" },
            { "negative_old", "Films: negative, older stocks", "Pat David", "Film" },
            { "instant_consumer", "Films: instant", "Pat David", "Vintage" },
            { "instant_pro", "Films: instant, pro", "Pat David and Stuart Sowerby", "Vintage" },
            { "print", "Films: print stocks", "Juan Melara", "Film" },
            { "fujixtransiii", "Films: X-Trans III simulations", "Stuart Sowerby", "Film" },
            { "creative", "Creative", "RawTherapee", null },
            { "picturefx", "PictureFX", "Marc Roovers", null },
            { "pixlsus", "PIXLS.US", "PIXLS.US contributors", null },
            { "editingcorp", "EditingCorp", "EditingCorp", null },
            { "abigailgonzalez", "Abigail Gonzalez", "Abigail Gonzalez", null },
            { "alexjordan", "Alex Jordan", "Alex Jordan", null },
            { "berat", "Berat", "Berat", null },
            { "debrup_travel_films", "Travel and films", "Debrup", null },
            { "ericellerbrock", "Eric Ellerbrock", "Eric Ellerbrock", null },
            { "inavision", "InAvision", "InAvision", null },
            { "jtsemple", "J.T. Semple", "J.T. Semple", null },
            { "kylerholland", "Kyler Holland", "Kyler Holland", null },
            { "ohadperetz", "Ohad Peretz", "Ohad Peretz", null },
            { "shamoonabbasi", "Shamoon Abbasi", "Shamoon Abbasi", null },
            { "toddblankenship", "Todd Blankenship", "Todd Blankenship", null },
            { "youssefhossam", "Youssef Hossam", "Youssef Hossam", null },
            { "others", "Others", "various authors", null },
    };

    private LookPacks() {}

    static String url(String id) {
        return "https://gmic.eu/color_presets/" + id + "/" + id + "_cube.zip";
    }

    interface Progress { void at(String note); }

    /** Downloads one pack and adds its looks. Returns how many. Call off the main thread. */
    static int download(Context c, String[] pack, Progress pr) throws Exception {
        HttpURLConnection h = Updates.open(c, url(pack[0]));
        h.setReadTimeout(60000);
        int code = h.getResponseCode();
        if (code != 200) throw new Exception("The pack isn't available right now (" + code + ")");
        InputStream in = h.getInputStream();
        int n = 0;
        try {
            ZipInputStream z = new ZipInputStream(in);
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                String name = e.getName();
                if (e.isDirectory() || !name.toLowerCase(Locale.ROOT).endsWith(".cube")) continue;
                String base = name.replaceAll("^.*/", "").replaceAll("(?i)\\.cube$", "").replace('_', ' ').trim();
                try {
                    byte[] t = Looks.fromCube(new NoClose(z));
                    Looks.addFromPack(c, tidy(base), t, pack[3], pack[1], false);
                    n++;
                    if (n % 10 == 0) pr.at(n + " looks from " + pack[1]);
                } catch (Exception skip) {
                    // a file that isn't a 3D table: leave it out
                }
            }
        } finally {
            in.close();
            Looks.saveIndexNow(c);
        }
        if (n == 0) throw new Exception("No looks found in the pack");
        return n;
    }

    /** "fuji_superia_400" style names to "Fuji Superia 400". */
    private static String tidy(String s) {
        StringBuilder b = new StringBuilder();
        boolean up = true;
        for (char ch : s.toCharArray()) {
            if (ch == ' ' || ch == '-') { b.append(' '); up = true; continue; }
            b.append(up ? Character.toUpperCase(ch) : ch);
            up = false;
        }
        return b.toString().replaceAll("\\s+", " ").trim();
    }

    /** Reading one zip entry without closing the whole zip. */
    private static final class NoClose extends java.io.FilterInputStream {
        NoClose(InputStream in) { super(in); }
        @Override public void close() {}
    }
}
