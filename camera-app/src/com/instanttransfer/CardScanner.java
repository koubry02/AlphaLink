package com.instanttransfer;

import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Lists photos on the memory card by reading DCIM directly, so both JPG and ARW are visible.
 * A shot is the pair DSCxxxxx.JPG / DSCxxxxx.ARW in the same folder.
 *
 * Scans are incremental: every read crosses the camera's slow FUSE layer, so only folder
 * listings are repeated and only new files are looked at. While the camera shoots (background
 * mode), a new file counts once its size has stayed the same across two scans, so the phone
 * never gets a half-written shot. The first scan takes everything as it is.
 */
public class CardScanner {
    public static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9_]{1,32}");

    public static class Shot {
        public final String folder;
        public final String base;
        public File jpg;
        public File raw;
        public long jpgSize, rawSize; // known from the scan: no extra card reads per listing
        public long time;

        Shot(String folder, String base) {
            this.folder = folder;
            this.base = base;
        }

        public String id() {
            return folder + "/" + base;
        }
    }

    /** What is known about one file on the card. */
    private static final class Entry {
        final File file;
        long size;
        long time;
        boolean settled;

        Entry(File f) {
            file = f;
        }
    }

    private final File dcim;
    private final Map<String, Entry> files = new HashMap<String, Entry>(); // "FOLDER/NAME.EXT"
    private List<Shot> shots = new ArrayList<Shot>();
    private boolean first = true;
    private long generation = 0;

    public CardScanner() {
        dcim = new File(Environment.getExternalStorageDirectory(), "DCIM");
    }

    public File getDcim() {
        return dcim;
    }

    public synchronized List<Shot> getShots() {
        return shots;
    }

    public synchronized long getGeneration() {
        return generation;
    }

    /**
     * Brings the list up to date. Returns false if the card couldn't be read (retry later).
     * When the list changes, the generation goes up and waiting clients are woken.
     */
    public boolean scan() {
        String[] folders = dcim.list();
        if (folders == null)
            return false;
        Set<String> seen = new HashSet<String>();
        boolean changed = false;
        for (String folder : folders) {
            if (!SAFE_NAME.matcher(folder).matches())
                continue;
            File dir = new File(dcim, folder);
            String[] names = dir.list();
            if (names == null)
                continue;
            for (String name : names) {
                int dot = name.lastIndexOf('.');
                if (dot <= 0)
                    continue;
                String ext = name.substring(dot + 1).toUpperCase();
                if (!ext.equals("JPG") && !ext.equals("ARW"))
                    continue;
                if (!SAFE_NAME.matcher(name.substring(0, dot)).matches())
                    continue;
                String key = folder + "/" + name;
                seen.add(key);
                Entry e;
                synchronized (this) {
                    e = files.get(key);
                }
                if (e != null && e.settled)
                    continue; // known and complete: the camera never rewrites a finished shot
                File f = new File(dir, name);
                long size = f.length();
                if (e == null) {
                    e = new Entry(f);
                    e.size = size;
                    e.time = f.lastModified();
                    e.settled = first && size > 0; // first scan: the card is as it is
                    synchronized (this) {
                        files.put(key, e);
                    }
                    if (e.settled) changed = true;
                } else if (size > 0 && size == e.size) {
                    e.settled = true; // unchanged since the last scan: writing has finished
                    e.time = f.lastModified();
                    changed = true;
                } else {
                    e.size = size; // still growing
                }
            }
        }
        synchronized (this) {
            if (files.keySet().retainAll(seen))
                changed = true; // deleted on the camera
            first = false;
            if (changed || generation == 0) {
                shots = build();
                generation++;
                notifyAll();
            }
        }
        return true;
    }

    /** Forgets a deleted file at once, without waiting for the next scan. */
    public synchronized void forget(String folder, String name) {
        if (files.remove(folder + "/" + name) != null) {
            shots = build();
            generation++;
            notifyAll();
        }
    }

    private List<Shot> build() {
        Map<String, Shot> found = new HashMap<String, Shot>();
        for (Map.Entry<String, Entry> me : files.entrySet()) {
            Entry e = me.getValue();
            if (!e.settled)
                continue;
            String key = me.getKey();
            int slash = key.indexOf('/'), dot = key.lastIndexOf('.');
            String folder = key.substring(0, slash), base = key.substring(slash + 1, dot);
            boolean jpg = key.substring(dot + 1).equalsIgnoreCase("JPG");
            String id = folder + "/" + base;
            Shot s = found.get(id);
            if (s == null) {
                s = new Shot(folder, base);
                found.put(id, s);
            }
            if (jpg) { s.jpg = e.file; s.jpgSize = e.size; } else { s.raw = e.file; s.rawSize = e.size; }
            s.time = Math.max(s.time, e.time);
        }
        List<Shot> list = new ArrayList<Shot>(found.values());
        Collections.sort(list, new Comparator<Shot>() {
            public int compare(Shot a, Shot b) {
                // Newest first. DSC numbers break ties because a5100 mtimes have 2 s resolution.
                if (a.time != b.time)
                    return a.time > b.time ? -1 : 1;
                return b.id().compareTo(a.id());
            }
        });
        return list;
    }

    /** Blocks until the generation differs from `known`, or the timeout passes. */
    public synchronized long waitForChange(long known, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (generation == known) {
            long left = end - System.currentTimeMillis();
            if (left <= 0)
                break;
            try {
                wait(left);
            } catch (InterruptedException e) {
                break;
            }
        }
        return generation;
    }

    public synchronized Shot find(String folder, String base) {
        for (Shot s : shots)
            if (s.folder.equals(folder) && s.base.equals(base))
                return s;
        return null;
    }
}
