package com.instanttransfer.phone;

import android.widget.LinearLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything AlphaLink downloads or keeps beyond your photos, in one place: the AI models, the
 * look packs, app updates and what's kept to be quick. Download, update or delete each.
 */
final class DownloadsPage extends Page {
    /** {model, name, what it does, rough size} */
    private static final String[][] MODELS = {
            { Ai.FACES, "Faces and eyes", "Finds closed eyes when checking shots", "4 MB" },
            { Ai.SUBJECT, "Subject", "Selects what you tap in the editor, cuts out stickers", "6 MB" },
            { Ai.SKY, "Sky and scene", "Finds the sky, people, plants, water, buildings and more for masks", "4 MB" },
            { Ai.PARTS, "Hair, skin and clothes", "Finds hair, skin, faces and clothes for masks", "16 MB" },
            { Ai.DEPTH, "Depth", "How near each part of a photo is: lens blur, fog, near or far masks", "95 MB" },
            { Ai.ERASE, "Erase", "Fills in what you paint over in the editor's Erase", "170 MB" },
            { Ai.SR_FAST, "Larger: Snapdragon", "Qualcomm's QuickSRNet. Makes photos larger fast, keeps texture", "2 MB" },
            { Ai.SR_BEST, "Larger: Real-ESRGAN", "Makes photos larger, cleanest, slower", "62 MB" },
    };

    /** Rough download size of a model, for asking before a big one. */
    static String sizeOf(String model) {
        for (String[] m : MODELS) if (m[0].equals(model)) return m[3];
        return "";
    }

    private volatile String busy;
    /** model to "update available" / "up to date" / "couldn't check", after a check */
    private final java.util.Map<String, String> checked = new java.util.HashMap<String, String>();

    DownloadsPage(MainActivity a, Page parent) {
        super(a, "Downloads");
        setSubtitle("Downloaded from the internet only when you ask or a feature needs it, then kept on this phone and used offline. Never through the camera's Wi-Fi.");
    }

    @Override
    protected void build() {
        LinearLayout g = group("AI models");
        if (busy != null) add(g, info("Working", busy));
        for (final String[] m : MODELS) {
            long size = Ai.size(a, m[0]);
            boolean have = Ai.have(a, m[0]);
            String state = checked.get(m[0]);
            String sub = m[2] + ". " + (have ? "On this phone, " + MainActivity.mb(size) + (state != null ? ", " + state : "") : "Not downloaded (about " + m[3] + ")");
            add(g, action(m[1], sub, new Runnable() { public void run() { modelMenu(m); } }));
        }
        add(g, command("Check for model updates", "Asks the download server, nothing is downloaded", new Runnable() { public void run() { checkUpdates(); } }));

        g = group("Look packs");
        int looks = 0, packs = 0;
        for (String[] p : LookPacks.PACKS) { int n = Looks.countPack(a, p[1]); looks += n; if (n > 0) packs++; }
        add(g, action("Look packs", packs == 0 ? "None downloaded. " + LookPacks.PACKS.length + " packs, over 1,100 looks"
                : packs + " of " + LookPacks.PACKS.length + " packs, " + looks + " looks. Download more or remove", new Runnable() {
            public void run() { new PacksPage(a).show(); }
        }));

        g = group("Kept to be quick");
        final File[] raw = { new File(a.getCacheDir(), "raw") }, prev = { new File(a.getCacheDir(), "rawprev") };
        final File out = ShareProvider.dir(a);
        add(g, clearRow("RAW files for editing", "Copies of RAWs from the camera, so editing them again is instant", raw));
        add(g, clearRow("RAW previews", "The pictures inside RAW files, for the library and viewer", prev));
        add(g, clearRow("AI results", "Depth found in photos and erased parts filled in, so edits open fast. Kept under 200 MB",
                new File[] { new File(a.getCacheDir(), "depth"), new File(a.getCacheDir(), "erase") }));
        add(g, clearRow("Shared and update files", "Files made for sharing, and downloaded AlphaLink updates", new File[] { out }));
        note("Clearing these frees space and changes nothing else: they come back when needed. Your photos, edits and saved copies are never in here.");
    }

    private android.view.View clearRow(final String name, String what, final File[] dirs) {
        long n = 0;
        for (File d : dirs) n += du(d);
        final long size = n;
        if (size == 0) return info(name, what + ". Empty");
        return action(name, what + ". " + MainActivity.mb(size) + ". Tap to clear", new Runnable() {
            public void run() {
                Page.ask(a, "Clear " + name.toLowerCase(java.util.Locale.ROOT) + "?", MainActivity.mb(size) + " freed. They come back when needed.",
                        "Clear", true, new Runnable() {
                            public void run() {
                                for (File d : dirs) wipe(d);
                                a.toast(MainActivity.mb(size) + " freed");
                                refresh();
                            }
                        }, "Cancel", null);
            }
        });
    }

    private void modelMenu(final String[] m) {
        final boolean have = Ai.have(a, m[0]);
        final List<String> labels = new ArrayList<String>(), subs = new ArrayList<String>();
        final List<Runnable> acts = new ArrayList<Runnable>();
        if (!have) {
            labels.add("Download"); subs.add("About " + m[3]);
            acts.add(new Runnable() { public void run() { download(m, false); } });
        } else {
            labels.add("Update"); subs.add("Downloads the newest version again (about " + m[3] + ")");
            acts.add(new Runnable() { public void run() { download(m, true); } });
            labels.add("Delete"); subs.add("Frees " + MainActivity.mb(Ai.size(a, m[0])) + ". Downloads again when a feature needs it");
            acts.add(new Runnable() {
                public void run() {
                    Ai.delete(a, m[0]);
                    checked.remove(m[0]);
                    a.toast(m[1] + " model deleted");
                    refresh();
                }
            });
        }
        Page.choose(a, m[1] + " model", labels.toArray(new String[0]), subs.toArray(new String[0]), new Page.Pick() {
            public void picked(int w) { acts.get(w).run(); }
        });
    }

    private void download(final String[] m, final boolean force) {
        if (busy != null) return;
        busy = (force ? "Updating " : "Downloading ") + m[1].toLowerCase(java.util.Locale.ROOT) + " model";
        refresh();
        new Thread(new Runnable() {
            public void run() {
                final String err = Ai.fetch(a, m[0], force);
                busy = null;
                if (err == null) checked.put(m[0], "up to date");
                a.runOnUiThread(new Runnable() {
                    public void run() {
                        a.toast(err == null ? m[1] + " model ready" : err);
                        refresh();
                    }
                });
            }
        }, "model").start();
    }

    private void checkUpdates() {
        if (busy != null) return;
        busy = "Checking for updates";
        refresh();
        new Thread(new Runnable() {
            public void run() {
                for (String[] m : MODELS) {
                    if (!Ai.have(a, m[0])) continue;
                    String remote = Ai.remoteVersion(a, m[0]), local = Ai.localVersion(a, m[0]);
                    checked.put(m[0], remote == null ? "couldn't check (no internet?)" : remote.equals(local) ? "up to date" : "update available");
                }
                busy = null;
                a.runOnUiThread(new Runnable() { public void run() { refresh(); } });
            }
        }, "model-check").start();
    }

    private static long du(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long n = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) n += du(k);
        return n;
    }

    private static void wipe(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) { if (k.isDirectory()) wipe(k); k.delete(); }
    }
}
