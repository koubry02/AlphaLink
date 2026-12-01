package com.instanttransfer.phone;

import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The pages behind AlphaLink's menus: More, cameras, filters, sort, shoots, Wi-Fi. */
final class Pages {
    private Pages() {}

    // ---------------------------------------------------------------- choices

    /** A page of options where you pick one; it closes on the pick. */
    static class Choice extends Page {
        private final String[] labels, subs;
        private final String current;
        private final Page.Pick pick;
        private final Page parent;

        Choice(MainActivity a, String title, String[] labels, String[] subs, String current, Page parent, Page.Pick pick) {
            super(a, title);
            this.labels = labels;
            this.subs = subs;
            this.current = current;
            this.parent = parent;
            this.pick = pick;
        }

        @Override
        protected void build() {
            LinearLayout g = group(null);
            for (int i = 0; i < labels.length; i++) {
                final int k = i;
                add(g, choice(labels[i], subs == null ? null : subs[i], labels[i].equals(current), new Runnable() {
                    public void run() {
                        pick.picked(k);
                        close();
                        if (parent != null) parent.refresh();
                    }
                }));
            }
        }
    }

    static void format(final MainActivity a, Page parent) {
        final String[] f = { Store.FORMAT_JPG, Store.FORMAT_RAW, Store.FORMAT_BOTH };
        new Choice(a, "Format", f, new String[] {
                "Ready to share. About 5 to 8 MB each",
                "Sensor data for editing. About 24 MB each. JPG when a shot has no RAW",
                "Both files of each shot" }, a.store.format(), parent, new Page.Pick() {
            public void picked(int w) { a.store.setFormat(f[w]); a.refreshGrid(); }
        }).show();
    }

    static void folders(final MainActivity a, Page parent) {
        new Choice(a, "Folders", Store.FOLDERS, new String[] {
                "Pictures/AlphaLink/camera name/2026-12-10",
                "Pictures/AlphaLink/JPEG and Pictures/AlphaLink/RAW",
                "Everything in Pictures/AlphaLink" }, a.store.folders(), parent, new Page.Pick() {
            public void picked(int w) { a.store.setFolders(Store.FOLDERS[w]); }
        }).show();
    }

    static void sort(final MainActivity a, Page parent) {
        new Choice(a, "Sort", Store.SORTS, new String[] {
                "Grouped into shoots and bursts", "Grouped into shoots and bursts", "By the camera's file numbers", "Biggest files first" },
                a.store.sort(), parent, new Page.Pick() {
            public void picked(int w) { a.store.setSort(Store.SORTS[w]); a.refreshGrid(); a.scrollToTop(); }
        }).show();
    }

    static void columns(final MainActivity a, Page parent) {
        final String[] c = { "3", "4", "5", "6" };
        new Choice(a, "Columns", c, new String[] { "Biggest thumbnails", "The default", null, "Most on screen" },
                String.valueOf(a.store.columns()), parent, new Page.Pick() {
            public void picked(int w) { a.store.setColumns(Integer.parseInt(c[w])); a.refreshGrid(); }
        }).show();
    }

    // ---------------------------------------------------------------- More

    static class More extends Page {
        More(MainActivity a) { super(a, "More"); }

        @Override
        protected void build() {
            boolean live = a.link.isUp() && Hub.liveCam != null;
            LinearLayout g = group(a.store.ssid() == null ? "Camera" : a.cameraLabel());
            if (live) {
                add(g, info("Connected", a.connectedLine()));
                add(g, command("Update the camera app", "Sends the newest AlphaLink to the camera over its Wi-Fi", new Runnable() {
                    public void run() { close(); a.updateCamera(true); }
                }));
                add(g, command("Disconnect", "Closes AlphaLink on the camera and turns its Wi-Fi off", new Runnable() {
                    public void run() { close(); a.disconnectCamera(); }
                }));
            } else if (a.store.ssid() != null) {
                add(g, command("Connect", "Open AlphaLink on the camera first", new Runnable() {
                    public void run() { close(); a.connectAgain(); }
                }));
            }
            add(g, action("Cameras", "All cameras this phone knows", new Runnable() { public void run() { new CamerasPage(a).show(); } }));

            int picks = 0, rejects = 0;
            for (Photo p : a.all) {
                if (!a.thumbs.live(p)) continue;
                int f = a.store.flag(p.id);
                if (f == 1 && !a.store.isPhotoImported(p)) picks++;
                if (f == -1) rejects++;
            }
            g = group("Picks and rejects");
            if (picks == 0 && rejects == 0) {
                add(g, info("Nothing marked on the connected camera", "Mark shots with Pick or Reject in the viewer, or with the S Pen button"));
            }
            if (picks > 0) {
                add(g, command("Get " + picks + (picks == 1 ? " pick" : " picks"), "The picks that aren't on the phone yet", new Runnable() {
                    public void run() { close(); a.getPicks(); }
                }));
            }
            if (rejects > 0) {
                add(g, danger("Delete " + rejects + (rejects == 1 ? " reject" : " rejects") + " from the camera", "Asks first", new Runnable() {
                    public void run() { close(); a.deleteRejects(); }
                }));
            }

            if (a.store.opt("location")) {
                g = group("Location");
                add(g, toggle("Record location", "For shots taken without the app open. Stops after 6 hours", TrackService.running(), new Flip() {
                    public void set(boolean on) { if (on != TrackService.running()) a.toggleTrack(); }
                }));
            }

            g = group("AlphaLink");
            add(g, command("Check for updates", "This phone has " + Updates.installedVersion(a), new Runnable() {
                public void run() { a.checkForUpdates(true); }
            }));
            add(g, action("Settings", null, new Runnable() { public void run() { close(); new SettingsScreen(a).show(); } }));
        }
    }

    // ---------------------------------------------------------------- cameras

    static class CamerasPage extends Page {
        CamerasPage(MainActivity a) { super(a, "Cameras"); }

        @Override
        protected void build() {
            List<Cameras.Cam> cams = Cameras.all(a.store);
            LinearLayout g = group(null);
            if (cams.isEmpty()) add(g, info("No camera yet", "Open AlphaLink on the camera, then tap this phone on its N mark"));
            java.text.DateFormat df = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM);
            for (final Cameras.Cam c : cams) {
                boolean on = c.id.equals(Hub.liveCam) && a.link.isUp();
                String sub = (on ? "Connected. " : "") + c.shots + " shots"
                        + (c.lastSeen > 0 ? ", seen " + df.format(new java.util.Date(c.lastSeen)) : "");
                add(g, action(c.label(), sub, new Runnable() { public void run() { new CameraPage(a, c.id, CamerasPage.this).show(); } }));
            }
            note("To add a camera, open AlphaLink on it and tap this phone on its N mark.");
        }
    }

    static class CameraPage extends Page {
        private final String id;
        private final Page parent;
        private EditText name;

        CameraPage(MainActivity a, String id, Page parent) {
            super(a, "Camera");
            this.id = id;
            this.parent = parent;
        }

        @Override
        void close() {
            save();
            super.close();
            if (parent != null) parent.refresh();
        }

        private void save() {
            Cameras.Cam c = Cameras.get(a.store, id);
            if (c == null || name == null) return;
            String v = name.getText().toString().trim();
            String now = v.length() == 0 ? null : v;
            if (now == null ? c.name == null : now.equals(c.name)) return;
            c.name = now;
            Cameras.put(a.store, c);
            a.refreshGrid();
            a.cameraRenamed();
        }

        @Override
        protected void prepare() {
            Cameras.Cam c = Cameras.get(a.store, id);
            if (c != null) title = c.label();
        }

        @Override
        protected void build() {
            final Cameras.Cam c = Cameras.get(a.store, id);
            if (c == null) { list.post(new Runnable() { public void run() { close(); } }); return; }
            final boolean on = c.id.equals(Hub.liveCam) && a.link.isUp();
            LinearLayout g = group("Name");
            name = field(g, c.label(), c.name, false, new Text() { public void done(String v) { save(); refresh(); } });
            note("Shown in AlphaLink and used for this camera's folder in Pictures/AlphaLink (new files only).");

            g = group(null);
            if (on) {
                add(g, command("Disconnect", "Closes AlphaLink on the camera and turns its Wi-Fi off", new Runnable() {
                    public void run() { a.disconnectCamera(); close(); }
                }));
                add(g, command("Update the camera app", null, new Runnable() { public void run() { a.updateCamera(true); } }));
            } else {
                add(g, command("Connect", "Open AlphaLink on the camera first", new Runnable() {
                    public void run() { a.switchTo(c.id); close(); }
                }));
            }

            g = group("Details");
            java.text.DateFormat df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT);
            add(g, info("Model", c.model != null ? c.model : "Not known yet"));
            add(g, info("AlphaLink on the camera", c.version != null && c.version.length() > 0 ? c.version : "Older than 4.0"));
            add(g, info("Wi-Fi", c.ssid != null ? c.ssid : "Not set"));
            add(g, info("Shots on its card", c.shots + (c.lastSeen > 0 ? ", as of " + df.format(new java.util.Date(c.lastSeen)) : "")));
            if (Math.abs(c.offset) > 90000)
                add(g, info("Clock", "The camera's clock is " + human(c.offset) + (c.offset > 0 ? " behind" : " ahead") + ". AlphaLink corrects for it"));

            g = group(null);
            add(g, danger("Forget this camera", "Its Wi-Fi, shot list, picks and places go. Photos on the phone stay", new Runnable() {
                public void run() {
                    Page.ask(a, "Forget " + c.label() + "?", "Its Wi-Fi details, shot list, picks and places go. Photos already on the phone stay in your gallery.",
                            "Forget", true, new Runnable() { public void run() { name = null; a.forgetCamera(c.id); close(); } }, "Cancel", null);
                }
            }));
        }

        private static String human(long ms) {
            long m = Math.abs(ms) / 60000;
            if (m < 60) return m + " min";
            if (m < 48 * 60) return (m / 60) + " h " + (m % 60) + " min";
            return (m / 1440) + " days";
        }
    }

    // ---------------------------------------------------------------- filter

    static class Filter extends Page {
        private final Set<String> f;

        Filter(MainActivity a) {
            super(a, "Filter");
            f = a.filters();
        }

        @Override
        protected void build() {
            LinearLayout g = group("Marks");
            box(g, "Picks", "Only shots you picked");
            box(g, "Hide rejects", null);
            g = group("Files");
            box(g, "RAW+JPG", null);
            box(g, "JPG only", null);
            box(g, "RAW only", null);
            g = group("Other");
            box(g, "Turned by you", "Shots you rotated");
            box(g, "Bursts", "Only burst stacks");
            box(g, "With a place", "Shots with a location");
            box(g, "Edited", "Shots you changed in the editor");
            List<Cameras.Cam> cams = Cameras.all(a.store);
            if (cams.size() > 1) {
                g = group("Cameras");
                for (final Cameras.Cam c : cams) {
                    final String k = "cam:" + c.id;
                    add(g, check(c.label(), null, f.contains(k), new Flip() {
                        public void set(boolean on) { if (on) f.add(k); else f.remove(k); a.saveFilters(f); }
                    }));
                }
            }
            primary(f.isEmpty() ? "Show all" : "Clear filters", new Runnable() {
                public void run() { f.clear(); a.saveFilters(f); close(); }
            });
        }

        private void box(LinearLayout g, final String k, String sub) {
            add(g, check(k, sub, f.contains(k), new Flip() {
                public void set(boolean on) { if (on) f.add(k); else f.remove(k); a.saveFilters(f); }
            }));
        }
    }

    // ---------------------------------------------------------------- shoot

    static class ShootPage extends Page {
        private final MainActivity.Shoot sh;
        private EditText name;

        ShootPage(MainActivity a, MainActivity.Shoot sh) {
            super(a, "Shoot");
            this.sh = sh;
        }

        @Override
        void close() {
            save();
            super.close();
        }

        private void save() {
            if (name == null) return;
            String v = name.getText().toString().trim();
            a.store.setStr("shoot:" + sh.key, v.length() == 0 ? null : v);
            a.refreshGrid();
        }

        @Override
        protected void prepare() {
            title = a.shootLabel(sh);
            setSubtitle(a.shootDate(sh) + ", " + sh.count + (sh.count == 1 ? " shot" : " shots"));
        }

        @Override
        protected void build() {
            LinearLayout g = group("Name");
            name = field(g, "e.g. Old town, day 2", a.store.str("shoot:" + sh.key), false, new Text() { public void done(String v) { save(); refresh(); } });
            g = group(null);
            add(g, command("Select the whole shoot", null, new Runnable() { public void run() { close(); a.selectShoot(sh); } }));
            add(g, command("Edit the whole shoot", "Auto edit, paste an edit or a preset, save copies", new Runnable() {
                public void run() { close(); a.editMany(a.shootPhotos(sh)); }
            }));
            if (sh.hasPlace)
                add(g, command("Open in Maps", String.format(Locale.US, "%.4f, %.4f", sh.lat, sh.lon), new Runnable() {
                    public void run() { Geo.openMap(a, sh.lat, sh.lon, a.shootLabel(sh)); }
                }));
        }
    }

    // ---------------------------------------------------------------- first connection

    /** A camera's first connection: its name and the usual choices, on one page. */
    static class Setup extends Page {
        private final String id;
        private String typed;
        private boolean done;

        Setup(MainActivity a, String id) {
            super(a, "New camera");
            this.id = id;
            setSubtitle("Connected. Name it and set how shots come over. All of this can change later in Settings.");
            Cameras.Cam c = Cameras.get(a.store, id);
            typed = c == null ? "" : c.label();
        }

        @Override
        void close() {
            finish();
            super.close();
        }

        private void finish() {
            if (done) return;
            done = true;
            Cameras.Cam c = Cameras.get(a.store, id);
            if (c == null) return;
            String v = typed == null ? "" : typed.trim();
            if (v.length() > 0 && !v.equals(c.label())) c.name = v;
            c.setup = true;
            Cameras.put(a.store, c);
            a.cameraRenamed();
            a.refreshGrid();
        }

        @Override
        protected void build() {
            LinearLayout g = group("Name");
            final EditText e = field(g, "e.g. Travel camera", typed, false, null);
            e.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a1, int b, int c) {}
                public void onTextChanged(CharSequence s, int a1, int b, int c) {}
                public void afterTextChanged(android.text.Editable s) { typed = s.toString(); }
            });
            note("Used on screen and for its folder in Pictures/AlphaLink.");

            g = group("Get");
            final String[] f = { Store.FORMAT_JPG, Store.FORMAT_RAW, Store.FORMAT_BOTH };
            String[] fs = { "Ready to share, about 5 to 8 MB each", "For editing, about 24 MB each", "Both files of each shot" };
            for (int i = 0; i < f.length; i++) {
                final int k = i;
                add(g, choice(f[i], fs[i], f[i].equals(a.store.format()), new Runnable() {
                    public void run() { a.store.setFormat(f[k]); refresh(); }
                }));
            }

            g = group("Save to");
            String[] ds = { "A folder per camera and day", "JPEG and RAW folders", "Everything in one folder" };
            for (int i = 0; i < Store.FOLDERS.length; i++) {
                final int k = i;
                add(g, choice(Store.FOLDERS[i], ds[i], Store.FOLDERS[i].equals(a.store.folders()), new Runnable() {
                    public void run() { a.store.setFolders(Store.FOLDERS[k]); refresh(); }
                }));
            }

            g = group("Each time you connect");
            for (final String k : new String[] { "auto", "deleteAfter", "location" }) {
                for (final String[] o : Store.OPTIONS) {
                    if (!o[0].equals(k)) continue;
                    add(g, toggle(o[1], o[4], a.store.opt(k), new Flip() {
                        public void set(boolean on) {
                            a.store.setOpt(k, on);
                            if (k.equals("location") && on)
                                a.requestPermissions(new String[] { "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION" }, 2);
                        }
                    }));
                }
            }
            primary("Done", new Runnable() { public void run() { close(); } });
        }
    }

    // ---------------------------------------------------------------- Wi-Fi

    static class Wifi extends Page {
        private EditText ssid, pw;

        Wifi(MainActivity a) {
            super(a, "Camera Wi-Fi");
            setSubtitle("Tapping the N mark fills these in. Otherwise press DISP on the camera to see them.");
        }

        @Override
        protected void build() {
            LinearLayout g = group("Network name");
            ssid = field(g, "DIRECT-xxxx:ILCE-5100", a.store.ssid(), false, null);
            g = group("Password");
            pw = field(g, "8 characters or more", a.store.password(), true, null);
            primary("Connect", new Runnable() {
                public void run() {
                    String s = ssid.getText().toString().trim(), p = pw.getText().toString().trim();
                    if (s.length() == 0 || p.length() < 8) {
                        a.toast("Enter the network name and its 8+ character password");
                        return;
                    }
                    close();
                    a.useWifi(s, p);
                }
            });
        }
    }
}
