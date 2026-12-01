package com.instanttransfer.phone;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.List;
import java.util.Locale;

/** Every look, by category, each with what it does and what it suits. Search by words, import your own. */
final class LooksPage extends Page {
    interface Chosen { void chose(String name); }

    private final String current;
    private final Chosen chosen;
    private LinearLayout results;
    private String query = "";

    LooksPage(MainActivity a, String current, Chosen chosen) {
        super(a, "Looks");
        this.current = current;
        this.chosen = chosen;
        setSubtitle("Search by what you want, like \"warm faded film\" or \"moody night\".");
    }

    @Override
    protected void build() {
        LinearLayout g = group(null);
        EditText search = field(g, "Search looks", query, false, null);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a1, int b, int c) {}
            public void onTextChanged(CharSequence s, int a1, int b, int c) {}
            public void afterTextChanged(Editable s) { query = s.toString(); fill(); }
        });
        LinearLayout imp = group(null);
        int packs = 0;
        for (String[] pk : LookPacks.PACKS) packs += Looks.countPack(a, pk[1]);
        add(imp, action("Look packs", packs > 0 ? packs + " downloaded looks. Get more" : "Over 1,100 more looks to download", new Runnable() {
            public void run() { new PacksPage(a).show(); }
        }));
        add(imp, command("Import a look", ".cube files and HaldCLUT images. They stay on this phone", new Runnable() {
            public void run() {
                a.pickFile(new MainActivity.Picked() {
                    public void picked(android.net.Uri u, String name) {
                        try {
                            java.io.InputStream in = a.getContentResolver().openInputStream(u);
                            try {
                                Looks.Look l = Looks.importFile(a, in, name);
                                a.toast("Added " + l.name + ": " + l.description);
                            } finally { in.close(); }
                            fill();
                        } catch (Exception e) {
                            Page.tell(a, "Couldn't import it", String.valueOf(e.getMessage()));
                        }
                    }
                });
            }
        }));
        results = Ui.column(a);
        list.addView(results);
        fill();
    }

    private boolean matches(Looks.Look l) {
        if (query.trim().length() == 0) return true;
        String hay = (l.name + " " + l.category + " " + l.description + " " + l.tags).toLowerCase(Locale.ROOT);
        for (String w : query.toLowerCase(Locale.ROOT).trim().split("\\s+"))
            if (!hay.contains(w) && !(w.endsWith("s") && hay.contains(w.substring(0, w.length() - 1)))) return false;
        return true;
    }

    private void fill() {
        if (results == null) return;
        results.removeAllViews();
        List<Looks.Look> all = Looks.all(a);
        for (Looks.Look l : all) if (l.description == null) Looks.ensure(a, l);
        int shown = 0;
        final int LIMIT = 300;
        // groups go into the results container: swap the page list for a moment
        for (String cat : Looks.CATEGORIES) {
            LinearLayout card = null;
            for (final Looks.Look l : all) {
                if (!cat.equals(l.category) || !matches(l) || shown >= LIMIT) continue;
                if (card == null) card = section(cat);
                View row = choice(l.name, l.description, l.name.equals(current), new Runnable() {
                    public void run() { chosen.chose(l.name); close(); }
                });
                if (l.imported) row.setOnLongClickListener(new View.OnLongClickListener() {
                    public boolean onLongClick(View v) {
                        Page.ask(a, "Remove " + l.name + "?", "Only the imported copy on this phone goes.", "Remove", true,
                                new Runnable() { public void run() { Looks.remove(a, l.name); fill(); } }, "Cancel", null);
                        return true;
                    }
                });
                add(card, row);
                shown++;
            }
        }
        if (shown >= LIMIT) {
            LinearLayout card = section(null);
            add(card, info("Showing the first " + LIMIT, "Search to narrow it down: a film name, warm, faded, moody, black and white"));
        }
        if (shown == 0) {
            LinearLayout card = section(null);
            add(card, info("No look matches", "Try fewer or other words: warm, cool, film, faded, black and white, moody, portrait"));
        }
    }

    private LinearLayout section(String name) {
        if (name != null) {
            android.widget.TextView h = Ui.text(a, 13, Ui.SECONDARY, true);
            h.setText(name);
            h.setPadding(dp(10), dp(20), 0, dp(8));
            results.addView(h);
        } else {
            results.addView(new View(a), Ui.lp(1, dp(14)));
        }
        LinearLayout card = Ui.column(a);
        card.setBackground(Ui.round(Ui.SURFACE, dp(22)));
        card.setPadding(0, dp(2), 0, dp(2));
        results.addView(card, Ui.lp(Ui.MATCH, Ui.WRAP));
        return card;
    }
}
