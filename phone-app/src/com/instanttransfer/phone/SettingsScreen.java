package com.instanttransfer.phone;

import android.view.WindowManager;
import android.widget.LinearLayout;

/** Settings: a short list of topics, each its own page. */
public class SettingsScreen extends Page {
    public SettingsScreen(MainActivity activity) {
        super(activity, "Settings");
    }

    @Override
    protected void build() {
        LinearLayout g = group(null);
        add(g, action("Getting shots", a.store.format() + ", " + a.store.folders().toLowerCase(java.util.Locale.ROOT) + " folders", open("Getting shots")));
        add(g, action("Editing", "Default file: " + Editor.sourceSetting(a).toLowerCase(java.util.Locale.ROOT), open("Editing")));
        add(g, action("Gallery", a.store.columns() + " columns, " + a.store.sort().toLowerCase(java.util.Locale.ROOT) + ", " + themeLabel(a.store.str("theme")).toLowerCase(java.util.Locale.ROOT) + " theme", open("Gallery")));
        int n = Cameras.all(a.store).size();
        add(g, action("Connection", n + (n == 1 ? " camera" : " cameras") + (a.store.ssid() == null ? "" : ", Wi-Fi set"), open("Connection")));
        add(g, action("Location", a.store.opt("location") ? (a.store.opt("stripLocation") ? "On, removed when sharing" : "On") : "Off", open("Location")));
        add(g, action("Battery", a.store.opt("batterySaver") ? "Battery saver on" : "Battery saver off", open("Battery")));
        add(g, action("Updates", "AlphaLink " + Updates.installedVersion(a) + (a.store.opt("autoUpdate") ? ", checks daily" : ""), open("Updates")));
        add(g, action("Backup", "Google Photos keeps your AlphaLink folders", open("Google Photos")));
        add(g, action("Camera on USB", "Pictures, installing AlphaLink on the camera, camera details. With a cable, no Wi-Fi", new Runnable() { public void run() { a.openUsb(); } }));
        add(g, action("Downloads", "AI models, look packs, space used", new Runnable() { public void run() { new DownloadsPage(a, SettingsScreen.this).show(); } }));

        g = group("More");
        add(g, action("Feedback", "Vibration, screen, speed", open("Feedback")));
        add(g, action("About", "Version, credits", new Runnable() { public void run() { new About(a, SettingsScreen.this).show(); } }));
    }

    static String themeLabel(String v) {
        return "light".equals(v) ? "Light" : "dark".equals(v) ? "Dark" : "Match the phone";
    }

    private Runnable open(final String topic) {
        return new Runnable() {
            public void run() { new Topic(a, topic, SettingsScreen.this).show(); }
        };
    }

    /** One topic's switches and choices. */
    static class Topic extends Page {
        private final String topic;
        private final Page parent;

        Topic(MainActivity a, String topic, Page parent) {
            super(a, topic.equals("Google Photos") ? "Backup" : topic);
            this.topic = topic;
            this.parent = parent;
        }

        @Override
        void close() {
            super.close();
            parent.refresh();
        }

        /** The home network's name (filled in from the phone's Wi-Fi) and password, for the camera. */
        private void homeWifi() {
            final Sheet sh = new Sheet(a);
            sh.title("Home Wi-Fi", null, null);
            String cur = a.store.str("homeSsid");
            if (cur == null) try {
                android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) a.getApplicationContext().getSystemService(android.content.Context.WIFI_SERVICE);
                String n = wm.getConnectionInfo().getSSID();
                if (n != null && !n.contains("unknown ssid") && !n.contains("DIRECT-")) cur = n.replace("\"", "");
            } catch (Exception ignored) {}
            final android.widget.EditText name = box(sh, "Network name", cur, false);
            final android.widget.EditText pw = box(sh, "Password", a.store.str("homePass"), true);
            sh.note("Saved on this phone and given to the camera when Send as you shoot starts. 2.4 GHz only.");
            sh.primary("Save", new Runnable() {
                public void run() {
                    String n = name.getText().toString().trim(), p = pw.getText().toString();
                    if (n.length() == 0 || p.length() < 8) return;
                    a.store.setStr("homeSsid", n);
                    a.store.setStr("homePass", p);
                    sh.dismiss();
                    refresh();
                }
            });
            sh.show();
        }

        private android.widget.EditText box(Sheet sh, String hint, String value, boolean secret) {
            android.widget.EditText e = new android.widget.EditText(a);
            e.setSingleLine(true);
            e.setHint(hint);
            e.setHintTextColor(Ui.HINT);
            if (value != null) e.setText(value);
            if (secret) e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            e.setTextColor(Ui.TEXT);
            e.setTextSize(16);
            e.setBackground(Ui.round(Ui.SURFACE, Ui.dp(a, 14)));
            e.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), 0);
            e.setMinHeight(Ui.dp(a, 52));
            sh.add(e);
            ((android.widget.LinearLayout.LayoutParams) e.getLayoutParams()).bottomMargin = Ui.dp(a, 10);
            return e;
        }

        @Override
        protected void build() {
            LinearLayout g;
            if (topic.equals("Getting shots")) {
                g = group(null);
                add(g, value("Format", a.store.format(), new Runnable() { public void run() { Pages.format(a, Topic.this); } }));
                add(g, value("Folders", a.store.folders(), new Runnable() { public void run() { Pages.folders(a, Topic.this); } }));
                switches(group("Options"), "Getting shots");
                g = group("Send as you shoot");
                final boolean home = "home".equals(a.store.str("bgNet"));
                add(g, value("Network", home ? "Home Wi-Fi" : "This phone's hotspot", new Runnable() {
                    public void run() {
                        Page.choose(a, "Camera and phone meet on", new String[] { "This phone's hotspot", "Home Wi-Fi" },
                                new String[] { "Made and shared by AlphaLink, nothing to type. Works anywhere",
                                        "Both on your Wi-Fi at home. The camera only sees 2.4 GHz" },
                                new Page.Pick() {
                                    public void picked(int w) {
                                        a.store.setStr("bgNet", w == 1 ? "home" : null);
                                        if (w == 1 && a.store.str("homePass") == null) homeWifi(); else refresh();
                                    }
                                });
                    }
                }));
                if (home) add(g, value("Home Wi-Fi", a.store.str("homeSsid") == null ? "Not set" : a.store.str("homeSsid"),
                        new Runnable() { public void run() { homeWifi(); } }));
                add(g, toggle("Also send RAW", "Bigger files, more battery", a.store.opt("bgRaw"), new Page.Flip() {
                    public void set(boolean on) { a.store.setOpt("bgRaw", on); }
                }));
                note("Start it each time from the camera menu (tap the camera pill) while connected. It ends when you switch it off there, connect the usual way, open AlphaLink on the camera, or the camera is off for a few minutes.");
                g = group("Collections");
                final int h = Collections.hours(a.store);
                add(g, value("Turn off after", h == 0 ? "Never" : h + " h with nothing new", new Runnable() {
                    public void run() {
                        final int[] hs = { 2, 6, 12, 24, 0 };
                        Page.choose(a, "Stop collecting after", new String[] { "2 hours", "6 hours", "12 hours", "A day", "Never" },
                                new String[] { "With no new shots", "With no new shots (usual)", "With no new shots", "With no new shots", "Until you turn it off" },
                                new Page.Pick() {
                                    public void picked(int w) { a.store.setStr("colHours", String.valueOf(hs[w])); refresh(); }
                                });
                    }
                }));
                note("A collection is a folder in Pictures/AlphaLink. Shots taken while it's on go into it, even ones still on the camera.");
            } else if (topic.equals("Editing")) {
                g = group(null);
                add(g, value("Default file for RAW + JPG shots", Editor.sourceSetting(a), new Runnable() {
                    public void run() {
                        Page.choose(a, "Default file when a shot has both", new String[] { "Ask each time", "The RAW", "The JPG" },
                                new String[] { "Choose when the editor opens", "Full range: more room in highlights and shadows", "The camera's own colours, opens at once" },
                                new Page.Pick() {
                                    public void picked(int w) {
                                        a.store.setStr("editSource", w == 0 ? null : w == 1 ? "raw" : "jpg");
                                        refresh();
                                    }
                                });
                    }
                }));
                add(g, value("Larger with AI", "best".equals(a.store.str("upscaler")) ? "Real-ESRGAN" : "Snapdragon", new Runnable() {
                    public void run() {
                        Page.choose(a, "Which model makes photos larger", new String[] { "Snapdragon", "Real-ESRGAN" },
                                new String[] { "Qualcomm's QuickSRNet: quick, keeps the photo's own texture (2 MB)", "Cleanest and smoothest, takes minutes on a full photo (62 MB)" },
                                new Page.Pick() { public void picked(int w) { a.store.setStr("upscaler", w == 1 ? "best" : "fast"); refresh(); } });
                    }
                }));
                final int learned = AutoEdit.learned(a.store);
                add(g, command("Forget my style", learned == 0 ? "Nothing learned yet" : "Match my style learned from " + learned + " of your edits. Starts again from nothing", new Runnable() {
                    public void run() {
                        Page.ask(a, "Forget your style?", "Match my style starts learning again from your next edits. Your edits themselves stay.", "Forget", true,
                                new Runnable() { public void run() { AutoEdit.forget(a.store); refresh(); } }, "Cancel", null);
                    }
                }));
                switches(group("Options"), "Editing");
                note("Edits stay as numbers next to the shot; the original file is never changed. Save writes an edited copy to Pictures/AlphaLink/Edited.");
            } else if (topic.equals("Gallery")) {
                g = group(null);
                add(g, value("Columns", String.valueOf(a.store.columns()), new Runnable() { public void run() { Pages.columns(a, Topic.this); } }));
                add(g, value("Sort", a.store.sort(), new Runnable() { public void run() { Pages.sort(a, Topic.this); } }));
                add(g, value("Theme", themeLabel(a.store.str("theme")), new Runnable() {
                    public void run() {
                        Page.choose(a, "Theme", new String[] { "Match the phone", "Dark", "Light" },
                                new String[] { "Dark or light, as the phone is set", "Black and yellow", "White, easier to read in daylight" },
                                new Page.Pick() {
                                    public void picked(int w) {
                                        String v = w == 0 ? null : w == 1 ? "dark" : "light";
                                        String was = a.store.str("theme");
                                        if (v == null ? was == null : v.equals(was)) return;
                                        a.store.setStr("theme", v);
                                        a.themeChanged();
                                    }
                                });
                    }
                }));
                note("The photo viewer and the editor follow it too. Tap a photo in the viewer to see it on black.");
                switches(group("Options"), "Gallery");
            } else if (topic.equals("Connection")) {
                g = group(null);
                add(g, action("Cameras", "Name, connect, disconnect or forget", new Runnable() { public void run() { new Pages.CamerasPage(a).show(); } }));
                add(g, action("Camera Wi-Fi", a.store.ssid() == null ? "Not set. Tap the camera's N mark" : a.store.ssid(), new Runnable() { public void run() { new Pages.Wifi(a).show(); } }));
                switches(group("Options"), "Connection");
            } else if (topic.equals("Location")) {
                switches(group(null), "Location");
                g = group("Away from the camera");
                add(g, toggle("Record location", "For shots taken without the app open. Stops after 6 hours", TrackService.running(), new Flip() {
                    public void set(boolean on) { if (on != TrackService.running()) a.toggleTrack(); }
                }));
                note("Locations stay on this phone. They're written into the JPGs AlphaLink saves, and left out of copies you share when that's on.");
            } else if (topic.equals("Battery")) {
                switches(group("Phone"), "Battery");
                g = group("Camera");
                add(g, info("Always battery-aware", "AlphaLink on the camera closes after 10 idle minutes (3 under 20%) and dims its screen while sending. Under 20% one file moves at a time; under 10% transfers pause after the current file."));
            } else if (topic.equals("Updates")) {
                switches(group(null), "Updates");
                g = group(null);
                add(g, command("Check now", "This phone has AlphaLink " + Updates.installedVersion(a), new Runnable() { public void run() { a.checkForUpdates(true); } }));
                note("Updates come from the project's GitHub releases. The camera app is kept on the phone and sent to the camera over its Wi-Fi or a USB cable, where the camera's own installer puts it in.");
            } else if (topic.equals("Google Photos")) {
                g = group(null);
                add(g, command("Back up with Google Photos", "Opens Photos. Turn on your AlphaLink folders there; RAW is optional", new Runnable() { public void run() { a.openGooglePhotos(); } }));
                note("Files are saved under Pictures/AlphaLink. With Camera / date folders, each camera has its own folder with one folder per day.");
            } else {
                switches(group(null), topic);
            }
        }

        private boolean advanced;

        /** Switches for people who tune transfers; folded away until asked for. */
        private static final java.util.List<String> ADVANCED = java.util.Arrays.asList(
                "fastTransfer", "parallel", "compress", "resume", "retry", "bigThumbs", "prefetch", "autoReconnect", "stats");

        private void switches(LinearLayout card, String group) {
            int hidden = 0;
            for (String[] o : Store.OPTIONS) if (o[3].equals(group) && ADVANCED.contains(o[0])) hidden++;
            switches(card, group, false);
            if (hidden == 0) return;
            if (!advanced) {
                add(card, action("Advanced", hidden + (hidden == 1 ? " more setting" : " more settings"), new Runnable() { public void run() { advanced = true; refresh(); } }));
                return;
            }
            switches(group("Advanced"), group, true);
        }

        private void switches(LinearLayout card, String group, boolean adv) {
            for (final String[] o : Store.OPTIONS) {
                if (!o[3].equals(group) || ADVANCED.contains(o[0]) != adv) continue;
                if (o[0].equals("ultraHdr") && !UltraHdr.supported()) continue; // Android 14+ only
                if (o[0].equals("saveHeic") && !Heic.supported()) continue; // needs the phone's HEIC encoder
                add(card, toggle(o[1], o[4], a.store.opt(o[0]), new Flip() {
                    public void set(boolean on) {
                        a.store.setOpt(o[0], on);
                        if (o[0].equals("screenOn") && !on) a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                        if (o[0].equals("bigThumbs")) a.thumbs.clear();
                        if (o[0].equals("location")) {
                            if (on) a.requestPermissions(new String[] { "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION" }, 2);
                            else Geo.stop(a);
                        }
                        a.refreshGrid();
                    }
                }));
            }
        }
    }

    /** Version and the open-source work AlphaLink builds on. */
    static class About extends Page {
        private final Page parent;

        About(MainActivity a) { this(a, null); }

        About(MainActivity a, Page parent) { super(a, "About"); this.parent = parent; }

        @Override
        protected void build() {
            LinearLayout g = group(null);
            add(g, info("AlphaLink " + Updates.installedVersion(a), "Photos from a Sony α5100 to this phone over Wi-Fi or USB. An independent project, not made or endorsed by Sony."));
            add(g, command("Project page", "github.com/" + Updates.REPO, new Runnable() {
                public void run() {
                    try { a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/" + Updates.REPO))); } catch (Exception ignored) {}
                }
            }));
            g = group("Built on");
            add(g, info("OpenMemories and Sony-PMCA-RE (MIT)", "Running apps on Sony cameras, how OpenMemories Tweak turns on Wi-Fi, and installing apps on the camera over USB"));
            add(g, info("OpenMemories App Store", "How the camera's own installer is given an app, used for camera updates over Wi-Fi"));
            add(g, info("dcraw and LibRaw", "How Sony RAW files are read, and the white-balance data inside them"));
            add(g, info("Adobe DNG specification", "The DNG files AlphaLink saves"));
            add(g, info("LiteRT (TensorFlow Lite) and Google MediaPipe models (Apache 2.0)", "Finding a tapped subject, faces and closed eyes, on the phone. The models download once"));
            add(g, info("DeepLab EdgeTPU, TensorFlow Models (Apache 2.0)", "Finding the sky and its clouds, people, plants, water, buildings and more, trained on ADE20K. Downloaded once from NXP's mirror"));
            add(g, info("Qualcomm AI Hub", "Phone-ready versions of the depth, erase and larger models below. Downloaded once"));
            add(g, info("Depth Anything V2, small (MIT)", "How near each part of a photo is, for lens blur, fog and near or far masks"));
            add(g, info("LaMa, dilated (Apache 2.0)", "Erase: fills in what you paint over from what's around it"));
            add(g, info("Real-ESRGAN (BSD 3-Clause) and QuickSRNet (BSD 3-Clause)", "Making photos larger: Real-ESRGAN's cleanest result, or Qualcomm's own fast one"));
            add(g, info("MediaPipe multiclass selfie segmenter (Apache 2.0)", "Hair, skin, face and clothes masks"));
            add(g, info("darktable and ART", "How Sony's lens correction tables inside RAW files are read"));
            add(g, info("WhatsApp sticker sample", "How sticker packs are handed to WhatsApp"));

            g = group("Development");
            add(g, command("Capture screens for review", "Opens the main screens by itself, the editor and sheets too, and shares them as images. Takes about half a minute", new Runnable() {
                public void run() { close(); if (parent != null) parent.close(); ScreenCapture.run(a); }
            }));
        }
    }
}
