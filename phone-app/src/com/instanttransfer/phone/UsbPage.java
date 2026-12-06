package com.instanttransfer.phone;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.widget.LinearLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The camera on a USB cable: its pictures straight into AlphaLink, AlphaLink installed or updated
 * on the camera, the camera's details, and turning it off. No Wi-Fi involved.
 */
final class UsbPage extends Page {
    private final UsbManager usb;
    private volatile UsbCamera cam;
    private volatile String busy, error;
    private volatile int doneFiles, allFiles;
    private volatile long doneBytes, allBytes;
    private volatile String installStatus;
    /** Switched the camera to app install mode: install once it comes back. */
    private volatile boolean installWhenBack;
    private final AtomicBoolean stop = new AtomicBoolean();
    private boolean asked;
    /** A camera is being opened on the USB thread. */
    private volatile boolean opening;
    private BroadcastReceiver receiver;
    private int toImport;
    private long importBytes;
    private int onPhoneOnCard;

    UsbPage(MainActivity a) {
        super(a, "Camera on USB");
        usb = (UsbManager) a.getSystemService(Context.USB_SERVICE);
        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface x) { closed(); }
        });
        receiver = new BroadcastReceiver() {
            public void onReceive(Context c, Intent i) {
                if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(i.getAction())) {
                    UsbDevice gone = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                    if (cam != null && gone != null && gone.getDeviceName().equals(cam.device.getDeviceName())) {
                        final UsbCamera old = cam;
                        cam = null;
                        UsbCamera.io.execute(new Runnable() { public void run() { old.close(); } });
                        if (!installWhenBack) { busy = null; stop.set(true); }
                        refresh();
                    }
                    return;
                }
                if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(i.getAction())) { asked = false; look(); return; }
                if (UsbCamera.PERMISSION.equals(i.getAction())) {
                    if (!i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        error = "AlphaLink needs your OK to use the camera on the cable. Tap Look again to be asked again.";
                        installWhenBack = false;
                        refresh();
                    } else {
                        if (!installWhenBack) busy = null;
                        look();
                    }
                }
            }
        };
        IntentFilter f = new IntentFilter(UsbCamera.PERMISSION);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        a.registerReceiver(receiver, f, 4 /* RECEIVER_NOT_EXPORTED */);
    }

    private void closed() {
        stop.set(true);
        try { a.unregisterReceiver(receiver); } catch (Throwable ignored) {}
        final UsbCamera c = cam;
        cam = null;
        if (c != null) UsbCamera.io.execute(new Runnable() { public void run() { c.close(); } });
        if (a.usbPage == this) a.usbPage = null;
    }

    @Override
    void show() {
        super.show();
        look();
    }

    /** Finds the camera on the cable, asks for permission, opens it and reads what it can. */
    void look() {
        if (cam != null || opening || (busy != null && !installWhenBack)) return;
        final UsbDevice dev = UsbCamera.find(usb);
        if (dev == null) { refresh(); return; }
        if (!usb.hasPermission(dev)) {
            if (asked) return;
            asked = true;
            Intent i = new Intent(UsbCamera.PERMISSION).setPackage(a.getPackageName());
            usb.requestPermission(dev, PendingIntent.getBroadcast(a, 7, i, PendingIntent.FLAG_UPDATE_CURRENT | 0x02000000 /* FLAG_MUTABLE */));
            busy = "Waiting for your OK to use the camera";
            refresh();
            return;
        }
        error = null;
        busy = "Opening the camera";
        opening = true;
        refresh();
        UsbCamera.io.execute(new Runnable() {
            public void run() {
                try {
                    final UsbCamera c;
                    try {
                        c = UsbCamera.open(usb, dev);
                        if (!d.isShowing()) { c.close(); return; }
                        cam = c;
                    } finally {
                        opening = false;
                    }
                    if (c.mode == UsbCamera.Mode.MTP) {
                        setBusy("Reading the card");
                        c.readCard(a, a.store, new UsbCamera.Progress() { public void at(String w) { setBusy(w); } });
                        count(c);
                        post(new Runnable() { public void run() { a.libraryChanged(); } });
                        setBusy(null);
                        c.thumbs(new UsbCamera.Progress() { public void at(String w) { } });
                        post(new Runnable() { public void run() { a.libraryChanged(); } });
                    } else if (c.mode == UsbCamera.Mode.INSTALL && installWhenBack) {
                        installNow(c);
                    } else setBusy(null);
                } catch (final Throwable e) {
                    error = "Couldn't use the camera: " + msg(e);
                    setBusy(null);
                }
            }
        });
    }

    private void count(UsbCamera c) {
        int n = 0, on = 0;
        long bytes = 0;
        for (Photo p : c.photos) {
            List<Importer.Job> jobs = missing(p);
            if (!jobs.isEmpty()) n++;
            for (Importer.Job j : jobs) bytes += j.size;
            if (a.store.anyImported(p)) on++;
        }
        toImport = n;
        importBytes = bytes;
        onPhoneOnCard = on;
    }

    private List<Importer.Job> missing(Photo p) {
        List<Importer.Job> out = new ArrayList<Importer.Job>();
        for (Importer.Job j : a.jobsFor(p, a.store.format())) if (!a.store.isImported(j.key())) out.add(j);
        return out;
    }

    @Override
    protected void build() {
        final UsbCamera c = cam;
        if (busy != null || installStatus != null) {
            LinearLayout g = group(null);
            String sub = installStatus != null ? installStatus : "";
            if (allFiles > 0 && busy != null && busy.startsWith("Copying"))
                sub = (doneFiles + 1) + " of " + allFiles + (allBytes > 0 ? ", " + MainActivity.mb(doneBytes) + " of " + MainActivity.mb(allBytes) : "");
            add(g, info(busy != null ? busy : "Installing", sub));
            if (busy != null && busy.startsWith("Copying"))
                add(g, command("Stop", "Files already copied stay", new Runnable() { public void run() { stop.set(true); } }));
        }
        if (error != null) {
            LinearLayout g = group(null);
            add(g, row(error, null, Ui.ALERT));
        }
        if (c == null) {
            if (busy == null) {
                LinearLayout g = group("Connect the camera");
                add(g, info("No camera on the cable", "Plug the camera into this phone with a USB cable (USB-C to Micro-USB, or an OTG adapter) and turn the camera on."));
                add(g, command("Look again", null, new Runnable() { public void run() { asked = false; error = null; look(); } }));
                note("On the camera: Menu > Setup > USB Connection > MTP to get pictures. Installing AlphaLink works in any USB mode. The phone powers the camera through the cable, so it uses some of the phone's battery.");
            }
            return;
        }
        LinearLayout g = group(c.label());
        if (c.mode == UsbCamera.Mode.MASS_STORAGE) {
            add(g, info("In Mass Storage mode", "To get pictures, set the camera to MTP: Menu > Setup > USB Connection > MTP, then plug it in again."));
        } else if (c.mode == UsbCamera.Mode.INSTALL) {
            add(g, info("Ready to install apps", "The camera is waiting for an app"));
        } else {
            StringBuilder s = new StringBuilder();
            if (c.info.version.length() > 0) s.append("Firmware ").append(c.info.version);
            if (c.battery >= 0) s.append(s.length() > 0 ? " · " : "").append("Battery ").append(c.battery).append("%");
            if (c.lens != null) s.append(s.length() > 0 ? " · " : "").append(c.lens);
            add(g, info(c.photos.size() + (c.photos.size() == 1 ? " shot" : " shots") + " on the card", s.toString()));
            if (c.capacity > 0) add(g, info("Card", MainActivity.mb(c.free) + " free of " + MainActivity.mb(c.capacity)));
        }

        if (c.mode == UsbCamera.Mode.MTP && busy == null) {
            g = group("Pictures");
            if (toImport > 0)
                add(g, command("Get " + toImport + " new " + (toImport == 1 ? "shot" : "shots"),
                        MainActivity.mb(importBytes) + " as " + a.store.format() + ", into Pictures/AlphaLink. Over the cable, no Wi-Fi", new Runnable() {
                    public void run() { importNew(); }
                }));
            else add(g, info("Every shot is on this phone", "As " + a.store.format() + ". Change what's saved in Settings"));
            add(g, action("See them in the library", "The card's shots are in AlphaLink now, with their small pictures", new Runnable() { public void run() { close(); } }));
            if (onPhoneOnCard > 0)
                add(g, danger("Free up the card", "Deletes the " + onPhoneOnCard + (onPhoneOnCard == 1 ? " shot" : " shots") + " already on this phone from the card. Only files the phone has", new Runnable() {
                    public void run() { freeCard(); }
                }));
            add(g, command("Read the card again", null, new Runnable() { public void run() { reopen(); } }));
        }

        if (busy == null) {
            g = group("AlphaLink on the camera");
            final File apk = UsbCamera.cameraApk(a, a.store);
            final String v = UsbCamera.cameraApkVersion(a, a.store, apk);
            if (apk == null) {
                add(g, info("No camera app on this phone", "Check for updates in Settings > About to download it"));
            } else {
                add(g, command("Install or update AlphaLink " + (v == null ? "" : v), "Puts the camera app on the camera over the cable. Takes about a minute; the camera shows its progress",
                        new Runnable() { public void run() { confirmInstall(apk); } }));
            }
            note("Sony's own app installer on the camera does the installing. It's the method Sony-PMCA-RE found (MIT licence, by ma1co).");
        }

        if (c.mode == UsbCamera.Mode.MTP && busy == null && SonyUsb.isExtCmd(c.info)) {
            g = group("Camera");
            add(g, command("Turn the camera off", null, new Runnable() {
                public void run() {
                    UsbCamera.io.execute(new Runnable() {
                        public void run() {
                            try { SonyUsb.powerOff(c.ptp); toastLater("Turning the camera off"); }
                            catch (Throwable e) { toastLater("The camera didn't turn off: " + msg(e)); }
                        }
                    });
                }
            }));
        }
    }

    private void reopen() {
        final UsbCamera c = cam;
        cam = null;
        if (c != null) UsbCamera.io.execute(new Runnable() { public void run() { c.close(); } });
        look();
    }

    // ---------------------------------------------------------------- pictures

    private void importNew() {
        final UsbCamera c = cam;
        if (c == null || busy != null) return;
        final List<Importer.Job> jobs = new ArrayList<Importer.Job>();
        long bytes = 0;
        for (Photo p : c.photos) for (Importer.Job j : missing(p)) { jobs.add(j); bytes += j.size; }
        if (jobs.isEmpty()) return;
        stop.set(false);
        allFiles = jobs.size();
        allBytes = bytes;
        doneFiles = 0;
        doneBytes = 0;
        busy = "Copying from the camera";
        refresh();
        a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        UsbCamera.io.execute(new Runnable() {
            public void run() {
                final long[] before = { 0 };
                final int[] at = { -1 };
                int[] r = c.importJobs(a, a.store, jobs, new UsbCamera.Copied() {
                    public void at(String name, long done, long total, int file, int files) {
                        if (file != at[0]) { if (at[0] >= 0) before[0] += jobs.get(at[0]).size; at[0] = file; }
                        doneFiles = file;
                        doneBytes = before[0] + done;
                        post(new Runnable() { public void run() { refresh(); } });
                    }
                }, stop);
                final int ok = r[0], bad = r[1];
                count(c);
                setBusy(null);
                post(new Runnable() {
                    public void run() {
                        a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                        a.libraryChanged();
                        a.toast(ok + (ok == 1 ? " file" : " files") + " saved" + (bad > 0 ? ", " + bad + " couldn't be copied" : ""));
                    }
                });
            }
        });
    }

    private void freeCard() {
        final UsbCamera c = cam;
        if (c == null) return;
        final List<Integer> hs = new ArrayList<Integer>();
        int shots = 0;
        for (Photo p : c.photos) {
            int[] h = c.handles.get(p.folder + "/" + p.base);
            if (h == null) continue;
            boolean any = false;
            if (h[0] != 0 && onPhone(p.id + ".JPG")) { hs.add(h[0]); any = true; }
            if (h[1] != 0 && onPhone(p.id + ".ARW")) { hs.add(h[1]); any = true; }
            if (any) shots++;
        }
        if (hs.isEmpty()) { a.toast("Nothing on the card is on this phone yet"); return; }
        Page.ask(a, "Delete " + hs.size() + (hs.size() == 1 ? " file" : " files") + " from the card?",
                "From " + shots + (shots == 1 ? " shot" : " shots") + ". This phone keeps its copies. Files the phone doesn't have stay on the card.",
                "Delete from the card", true, new Runnable() {
                    public void run() {
                        busy = "Deleting from the card";
                        refresh();
                        UsbCamera.io.execute(new Runnable() {
                            public void run() {
                                final int n = c.delete(hs);
                                toastLater(n == hs.size() ? n + " deleted from the card" : n + " of " + hs.size() + " deleted. The camera may protect some files");
                                busy = null;
                                post(new Runnable() { public void run() { reopen(); } });
                            }
                        });
                    }
                }, "Cancel", null);
    }

    private boolean onPhone(String key) {
        android.net.Uri u = a.store.importedUri(key);
        return u != null && a.thumbs.exists(u);
    }

    // ---------------------------------------------------------------- installing

    private void confirmInstall(final File apk) {
        Page.ask(a, "Install AlphaLink on the camera?",
                "The camera's USB restarts in app install mode, then the camera installs the app; keep the cable in. Android may ask again to use the camera.",
                "Install", false, new Runnable() { public void run() { startInstall(); } }, "Cancel", null);
    }

    private void startInstall() {
        final UsbCamera c = cam;
        if (c == null) return;
        error = null;
        installStatus = null;
        if (c.mode == UsbCamera.Mode.INSTALL) {
            busy = "Installing";
            refresh();
            UsbCamera.io.execute(new Runnable() { public void run() { installNow(c); } });
            return;
        }
        installWhenBack = true;
        busy = "Switching the camera to app install mode";
        refresh();
        UsbCamera.io.execute(new Runnable() {
            public void run() {
                try {
                    if (c.mode == UsbCamera.Mode.MASS_STORAGE) SonyUsb.switchToAppInstallerFromMassStorage(usb, c.device);
                    else if (SonyUsb.isExtCmd(c.info)) SonyUsb.switchToAppInstaller(c.ptp);
                    else throw new java.io.IOException("This camera doesn't take apps this way");
                    setBusy("Waiting for the camera to come back");
                    // it disconnects and comes back as another USB device
                    final String oldName = c.device.getDeviceName();
                    cam = null;
                    c.close();
                    post(new Runnable() {
                        public void run() {
                            asked = false;
                            waitForCamera(oldName, System.currentTimeMillis() + 30000);
                        }
                    });
                } catch (Throwable e) {
                    installWhenBack = false;
                    error = "Couldn't switch the camera: " + msg(e);
                    setBusy(null);
                }
            }
        });
    }

    /** Polls for the camera to come back as a new USB device, then opens it (look() installs). */
    private void waitForCamera(final String oldName, final long until) {
        if (!installWhenBack || !d.isShowing() || cam != null) return;
        UsbDevice dev = UsbCamera.find(usb);
        if (dev != null && !dev.getDeviceName().equals(oldName)) {
            look();
            return;
        }
        if (System.currentTimeMillis() > until) {
            installWhenBack = false;
            busy = null;
            error = "The camera didn't come back on the cable. Unplug it, plug it in again and tap Install.";
            refresh();
            return;
        }
        a.ui.postDelayed(new Runnable() { public void run() { waitForCamera(oldName, until); } }, 700);
    }

    /** On the USB thread, with the camera in app install mode. */
    private void installNow(UsbCamera c) {
        installWhenBack = false;
        File apk = UsbCamera.cameraApk(a, a.store);
        if (apk == null) { error = "No camera app on this phone"; setBusy(null); return; }
        setBusy("Installing on the camera");
        try {
            String r = SonyUsb.install(c.ptp, apk, new SonyUsb.Status() {
                public void at(String what, int percent) {
                    installStatus = (what == null || what.length() == 0 ? "Installing" : what) + (percent >= 0 ? " " + percent + "%" : "");
                    post(new Runnable() { public void run() { refresh(); } });
                }
            });
            installStatus = null;
            if (r == null) toastLater("AlphaLink is on the camera. Find it in the camera's Application list");
            else error = r;
        } catch (Throwable e) {
            installStatus = null;
            error = "The installation stopped: " + msg(e);
        }
        setBusy(null);
    }

    // ---------------------------------------------------------------- helpers

    private void setBusy(String s) {
        busy = s;
        post(new Runnable() { public void run() { refresh(); } });
    }

    private void post(Runnable r) {
        final Runnable run = r;
        a.runOnUiThread(new Runnable() { public void run() { if (d.isShowing()) run.run(); } });
    }

    private void toastLater(final String s) {
        a.runOnUiThread(new Runnable() { public void run() { a.toast(s); } });
    }

    private static String msg(Throwable e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}
