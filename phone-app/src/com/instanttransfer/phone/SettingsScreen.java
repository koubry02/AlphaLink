package com.instanttransfer.phone;

import android.app.Dialog;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Settings, grouped by what you're doing rather than how it's built. Every v1 switch is here. */
public class SettingsScreen {
    private final MainActivity a;
    private final Dialog d;
    private final LinearLayout list;

    public SettingsScreen(MainActivity activity) {
        a = activity;
        d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        final ScrollView scroll = new ScrollView(a);
        scroll.setBackgroundColor(Ui.BLACK);
        list = Ui.column(a);
        list.setPadding(dp(14), 0, dp(14), dp(24));
        scroll.addView(list);
        scroll.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                v.setPadding(0, in.getSystemWindowInsetTop(), 0, in.getSystemWindowInsetBottom());
                return in;
            }
        });
        build();
        d.setContentView(scroll);
    }

    private int dp(float v) {
        return Ui.dp(a, v);
    }

    public void show() {
        d.show();
    }

    private void build() {
        list.removeAllViews();
        TextView back = Ui.link(a, "Done", Ui.MARKER);
        back.setPadding(dp(10), 0, dp(10), 0);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { d.dismiss(); }
        });
        LinearLayout top = Ui.row(a);
        top.addView(new View(a), Ui.weight(1));
        top.addView(back);
        list.addView(top, Ui.lp(Ui.MATCH, dp(52)));
        TextView title = Ui.title(a, "Settings");
        title.setPadding(dp(10), dp(20), 0, dp(8));
        list.addView(title);

        LinearLayout g = group("Getting shots");
        addRow(g, valueRow("Format", a.store.format(), new Click() {
            public void run(TextView value) { a.cycleFormat(); value.setText(a.store.format()); }
        }));
        addRow(g, valueRow("Folders", a.store.folders(), new Click() {
            public void run(TextView value) {
                String cur = a.store.folders();
                int i = 0;
                for (int k = 0; k < Store.FOLDERS.length; k++) if (Store.FOLDERS[k].equals(cur)) i = k;
                a.store.setFolders(Store.FOLDERS[(i + 1) % Store.FOLDERS.length]);
                value.setText(a.store.folders());
            }
        }));
        switches(g, "Getting shots");

        g = group("Google Photos");
        addRow(g, actionRow("Back up with Google Photos", "Opens Photos. Turn on the JPEG folder; RAW is optional", new Runnable() {
            public void run() { a.openGooglePhotos(); }
        }));
        addRow(g, infoRow("Saved to", "Pictures/AlphaLink. Camera / date puts each camera's shots in a folder per day"));

        g = group("Gallery");
        addRow(g, valueRow("Columns", String.valueOf(a.store.columns()), new Click() {
            public void run(TextView value) {
                int c = a.store.columns() + 1;
                a.store.setColumns(c > 6 ? 3 : c);
                value.setText(String.valueOf(a.store.columns()));
                a.refreshGrid();
            }
        }));
        addRow(g, valueRow("Sort", a.store.sort(), new Click() {
            public void run(TextView value) {
                String cur = a.store.sort();
                int i = 0;
                for (int k = 0; k < Store.SORTS.length; k++) if (Store.SORTS[k].equals(cur)) i = k;
                a.store.setSort(Store.SORTS[(i + 1) % Store.SORTS.length]);
                value.setText(a.store.sort());
                a.refreshGrid();
            }
        }));
        switches(g, "Gallery");

        g = group("Connection");
        switches(g, "Connection");
        addRow(g, actionRow("Cameras", Cameras.all(a.store).size() + " known. Rename, disconnect or forget", new Runnable() {
            public void run() { a.showCameras(); }
        }));
        addRow(g, actionRow("Camera Wi-Fi", a.store.ssid() == null ? "Not set. Tap the camera's N mark" : a.store.ssid(), new Runnable() {
            public void run() { a.askCredentials(); }
        }));

        g = group("Feedback");
        switches(g, "Feedback");

        g = group("Location");
        switches(g, "Location");
        addRow(g, actionRow(TrackService.running() ? "Stop recording location" : "Record location while away",
                "For shots taken without the app open. Stops after 6 hours", new Runnable() {
            public void run() { a.toggleTrack(); d.dismiss(); }
        }));

        g = group("Battery");
        switches(g, "Battery");
        addRow(g, infoRow("On the camera", "Always on: AlphaLink closes after 10 idle minutes (3 under 20%), dims while sending, and slows down when the battery is low"));

        g = group("Updates");
        switches(g, "Updates");
        addRow(g, actionRow("Check now", "This phone has AlphaLink " + Updates.installedVersion(a), new Runnable() {
            public void run() { a.checkForUpdates(true); }
        }));
    }

    private LinearLayout group(String name) {
        TextView h = Ui.text(a, 13, Ui.SECONDARY, true);
        h.setText(name);
        h.setPadding(dp(10), dp(18), 0, dp(8));
        list.addView(h);
        LinearLayout card = Ui.column(a);
        card.setBackground(Ui.round(Ui.SURFACE, dp(22)));
        card.setPadding(0, dp(2), 0, dp(2));
        list.addView(card, Ui.lp(Ui.MATCH, Ui.WRAP));
        return card;
    }

    private void switches(LinearLayout card, String group) {
        for (final String[] o : Store.OPTIONS) {
            if (!o[3].equals(group)) continue;
            final Ui.Switch sw = new Ui.Switch(a, a.store.opt(o[0]));
            LinearLayout row = row(o[1], o[4]);
            row.addView(sw);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    boolean on = !sw.isOn();
                    sw.setOn(on);
                    a.store.setOpt(o[0], on);
                    if (o[0].equals("screenOn") && !on)
                        a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    if (o[0].equals("bigThumbs")) a.thumbs.clear();
                    if (o[0].equals("background")) BackgroundService.apply(a);
                    a.refreshGrid();
                }
            });
            addRow(card, row);
        }
    }

    private interface Click {
        void run(TextView value);
    }

    private LinearLayout row(String label, String explanation) {
        LinearLayout row = Ui.row(a);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(18), dp(12), dp(18), dp(12));
        row.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, Ui.round(0xFFFFFFFF, dp(22))));
        LinearLayout texts = Ui.column(a);
        TextView l = Ui.text(a, 15, Ui.TEXT, false);
        l.setText(label);
        texts.addView(l);
        if (explanation != null && explanation.length() > 0) {
            TextView e = Ui.text(a, 12.5f, Ui.SECONDARY, false);
            e.setText(explanation);
            e.setLineSpacing(0, 1.25f);
            e.setPadding(0, dp(3), dp(8), 0);
            texts.addView(e);
        }
        row.addView(texts, Ui.weight(1));
        return row;
    }

    private void addRow(LinearLayout card, View row) {
        if (card.getChildCount() > 0) {
            View line = new View(a);
            line.setBackgroundColor(0xFF2A2B2E);
            LinearLayout.LayoutParams lp = Ui.lp(Ui.MATCH, 1);
            lp.setMargins(dp(18), 0, dp(18), 0);
            card.addView(line, lp);
        }
        card.addView(row);
    }

    private View valueRow(String label, String value, final Click c) {
        LinearLayout row = row(label, null);
        final TextView v = Ui.text(a, 14, Ui.MARKER, true);
        v.setText(value);
        row.addView(v);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View x) { c.run(v); }
        });
        LinearLayout wrap = Ui.column(a);
        wrap.addView(row);
        return wrap;
    }

    private View actionRow(String label, String explanation, final Runnable r) {
        LinearLayout row = row(label, explanation);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View x) { r.run(); }
        });
        return row;
    }

    private View infoRow(String label, String explanation) {
        LinearLayout row = row(label, explanation);
        row.setBackground(null);
        return row;
    }
}
