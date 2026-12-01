package com.instanttransfer.phone;

import android.widget.LinearLayout;

/** Look packs: download, see what you have, remove. */
final class PacksPage extends Page {
    private volatile String busy;

    PacksPage(MainActivity a) {
        super(a, "Look packs");
        setSubtitle("Over 1,100 looks collected by the G'MIC project. Each pack is downloaded from gmic.eu when you tap it, then kept on this phone and works offline. Each belongs to its author.");
    }

    @Override
    protected void build() {
        int total = 0;
        for (String[] p : LookPacks.PACKS) total += Looks.countPack(a, p[1]);
        LinearLayout g = group(null);
        if (busy != null) add(g, info("Downloading", busy));
        else add(g, command("Download all packs", total > 0 ? total + " looks so far. About 100 MB to download, around 40 MB kept" : "About 100 MB to download, around 40 MB kept", new Runnable() {
            public void run() { downloadAll(); }
        }));
        g = group("Packs");
        for (final String[] p : LookPacks.PACKS) {
            int n = Looks.countPack(a, p[1]);
            if (n > 0) {
                add(g, danger(p[1], n + " looks, by " + p[2] + ". Tap to remove", new Runnable() {
                    public void run() {
                        Page.ask(a, "Remove " + p[1] + "?", "Its " + Looks.countPack(a, p[1]) + " looks go from this phone. Photos already edited keep their look until you change it.",
                                "Remove", true, new Runnable() { public void run() { Looks.removePack(a, p[1]); refresh(); } }, "Cancel", null);
                    }
                }));
            } else {
                add(g, action(p[1], "By " + p[2], new Runnable() { public void run() { downloadOne(p); } }));
            }
        }
        note("Looks named after film stocks only say which film they imitate. They aren't made or endorsed by the film makers.");
    }

    private void downloadOne(final String[] p) {
        if (busy != null) return;
        busy = "Starting " + p[1];
        refresh();
        new Thread(new Runnable() {
            public void run() {
                String msg;
                try {
                    int n = LookPacks.download(a, p, new LookPacks.Progress() {
                        public void at(final String note) { busy = note; a.runOnUiThread(new Runnable() { public void run() { refresh(); } }); }
                    });
                    msg = n + " looks added from " + p[1];
                } catch (Exception e) {
                    msg = "Couldn't download " + p[1] + ": " + e.getMessage();
                }
                busy = null;
                final String m = msg;
                a.runOnUiThread(new Runnable() { public void run() { a.toast(m); refresh(); } });
            }
        }, "look-pack").start();
    }

    private void downloadAll() {
        if (busy != null) return;
        busy = "Starting";
        refresh();
        new Thread(new Runnable() {
            public void run() {
                int added = 0, failed = 0;
                for (final String[] p : LookPacks.PACKS) {
                    if (Looks.countPack(a, p[1]) > 0) continue;
                    try {
                        added += LookPacks.download(a, p, new LookPacks.Progress() {
                            public void at(final String note) { busy = note; a.runOnUiThread(new Runnable() { public void run() { refresh(); } }); }
                        });
                    } catch (Exception e) {
                        failed++;
                    }
                }
                busy = null;
                final String m = added + " looks added" + (failed > 0 ? ", " + failed + " packs couldn't be downloaded" : "");
                a.runOnUiThread(new Runnable() { public void run() { a.toast(m); refresh(); } });
            }
        }, "look-packs").start();
    }
}
