package com.instanttransfer.phone;

import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.widget.LinearLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The camera on a USB cable. In MTP mode the library itself uses the cable (MainActivity opens
 * the camera and reads its card); this page shows the camera's details and what else the cable
 * can do: install or update AlphaLink on the camera, free up the card, turn the camera off.
 * In mass storage or app install mode it holds the camera itself, for installing.
 */
final class UsbPage extends Page {
    private final UsbManager usb;
    /** The camera in mass storage or app install mode, held by this page (MTP: Hub.usb). */
    private volatile UsbCamera own;
    private volatile String busy, error, installStatus;
    /** Switched the camera to app install mode: install once it comes back. */
    private volatile boolean installWhenBack;

    UsbPage(MainActivity a) {
        super(a, "Camera on USB");
        usb = (UsbManager) a.getSystemService(android.content.Context.USB_SERVICE);
        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface x) { closed(); }
        });
    }

    private void closed() {
        installWhenBack = false;
        final UsbCamera c = own;
        own = null;
        if (a.usbPage == this) a.usbPage = null;
        if (c != null) UsbCamera.io.execute(new Runnable() { public void run() { c.close(); } });
    }

    /** The page holds the camera (mass storage or installing): MainActivity leaves it alone. */
    boolean ownsDevice() { return own != null; }

    /** Installing, or holding the camera for it: Wi-Fi stays off. */
    boolean holding() { return own != null || installWhenBack; }

    // ---------------------------------------------------------------- from MainActivity

    /** A camera in mass storage or app install mode, opened by MainActivity. */
    void adopt(final UsbCamera c) {
        if (!d.isShowing()) { UsbCamera.io.execute(new Runnable() { public void run() { c.close(); } }); return; }
        own = c;
        error = null;
        if (c.mode == UsbCamera.Mode.INSTALL && installWhenBack) {
            installWhenBack = false;
            busy = "Installing on the camera";
            refresh();
            UsbCamera.io.execute(new Runnable() { public void run() { installNow(c); } });
            return;
        }
        busy = null;
        refresh();
    }

    void detached(UsbDevice dev) {
        UsbCamera c = own;
        if (c != null && dev != null && dev.getDeviceName().equals(c.device.getDeviceName())) {
            own = null;
            final UsbCamera old = c;
            UsbCamera.io.execute(new Runnable() { public void run() { old.close(); } });
            if (!installWhenBack) busy = null;
        }
        refresh();
    }

    void permission(boolean ok) {
        if (!ok) {
            error = "AlphaLink needs your OK to use the camera on the cable. Unplug it and plug it in again to be asked again.";
            installWhenBack = false;
            busy = null;
        }
        refresh();
    }

    void failed(Throwable e) {
        error = "Couldn't use the camera: " + msg(e);
        installWhenBack = false;
        busy = null;
        refresh();
    }

    // ---------------------------------------------------------------- the page

    @Override
    protected void build() {
        final UsbCamera shared = Hub.usb, c = shared != null ? shared : own;
        if (busy != null || installStatus != null) {
            LinearLayout g = group(null);
            add(g, info(busy != null ? busy : "Installing", installStatus != null ? installStatus : ""));
        } else if (c == null && a.usbOpening()) {
            LinearLayout g = group(null);
            add(g, info("Reading the card", "The shots appear in the library as soon as it's read"));
        }
        if (error != null) {
            LinearLayout g = group(null);
            add(g, row(error, null, Ui.ALERT));
        }
        if (c == null) {
            if (busy == null && !a.usbOpening()) {
                LinearLayout g = group("Connect the camera");
                boolean there = UsbCamera.find(usb) != null;
                add(g, info(there ? "Waiting for the camera" : "No camera on the cable",
                        there ? "Tap OK when Android asks to let AlphaLink use it" : "Plug the camera into this phone with a USB cable (USB-C to Micro-USB, or an OTG adapter) and turn the camera on."));
                add(g, command("Look again", null, new Runnable() { public void run() { error = null; a.usbCheck(); refresh(); } }));
                note("On the camera: Menu > Setup > USB Connection > MTP. Then the library reads the card over the cable, Get copies over it, and Wi-Fi stays off until you unplug. Installing AlphaLink on the camera works in any USB mode. The phone powers the camera through the cable.");
            }
            return;
        }

        LinearLayout g = group(c.label());
        if (c.mode == UsbCamera.Mode.MASS_STORAGE) {
            add(g, info("In Mass Storage mode", "For pictures, set the camera to MTP: Menu > Setup > USB Connection > MTP, then plug it in again."));
        } else if (c.mode == UsbCamera.Mode.INSTALL) {
            add(g, info("Ready to install apps", "The camera is waiting for an app"));
        } else {
            StringBuilder s = new StringBuilder();
            if (c.info.version.length() > 0) s.append("Firmware ").append(c.info.version);
            if (c.battery >= 0) s.append(s.length() > 0 ? " · " : "").append("Battery ").append(c.battery).append("%");
            if (c.lens != null) s.append(s.length() > 0 ? " · " : "").append(c.lens);
            add(g, info(c.photos.size() + (c.photos.size() == 1 ? " shot" : " shots") + " on the card", s.toString()));
            if (c.capacity > 0) add(g, info("Card", MainActivity.mb(c.free) + " free of " + MainActivity.mb(c.capacity)));
            if (c.clockOff != Long.MIN_VALUE) {
                if (c.clockWrong() && c.clockSettable)
                    add(g, command("Clock: " + c.clockText, "Wrong. Tap to set it to this phone's time", new Runnable() { public void run() { a.usbSetClock(c); } }));
                else add(g, info("Clock", c.clockText + (c.clockWrong() ? ". Wrong: set it on the camera, MENU > Setup > Date/Time Setup" : ", right")));
            }
        }

        if (shared != null && busy == null) {
            g = group("Pictures");
            int n = 0;
            long bytes = 0;
            for (Photo p : shared.photos) {
                List<Importer.Job> jobs = missing(p);
                if (!jobs.isEmpty()) n++;
                for (Importer.Job j : jobs) bytes += j.size;
            }
            if (n > 0)
                add(g, command("Get " + n + " new " + (n == 1 ? "shot" : "shots"),
                        MainActivity.mb(bytes) + " as " + a.store.format() + ", over the cable. Or pick shots in the library and tap Get", new Runnable() {
                    public void run() { getNew(shared); }
                }));
            else add(g, info("Every shot is on this phone", "As " + a.store.format() + ". Change what's saved in Settings"));
            final int onPhone = onPhoneOnCard(shared);
            if (onPhone > 0)
                add(g, danger("Free up the card", "Deletes the " + onPhone + (onPhone == 1 ? " shot" : " shots") + " already on this phone from the card. Only files the phone has", new Runnable() {
                    public void run() { freeCard(shared); }
                }));
            add(g, command("Read the card again", null, new Runnable() { public void run() { a.usbReread(); } }));
            note("While the camera is on the cable, the library uses it for everything (small pictures, previews, RAW editing, Get, delete) and Wi-Fi stays off.");
        }

        if (busy == null) {
            g = group("AlphaLink on the camera");
            final File apk = UsbCamera.cameraApk(a, a.store);
            final String v = UsbCamera.cameraApkVersion(a, a.store, apk);
            if (apk == null) {
                add(g, info("No camera app on this phone", "Check for updates in Settings > About to download it"));
            } else {
                add(g, command("Install or update AlphaLink " + (v == null ? "" : v), "Puts the camera app on the camera over the cable. Takes about a minute; the camera shows its progress",
                        new Runnable() { public void run() { confirmInstall(); } }));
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

    private List<Importer.Job> missing(Photo p) {
        List<Importer.Job> out = new ArrayList<Importer.Job>();
        for (Importer.Job j : a.jobsFor(p, a.store.format())) if (!a.store.isImported(j.key())) out.add(j);
        return out;
    }

    // ---------------------------------------------------------------- pictures

    /** Queues the new shots in the library's own Get (progress in its sheet). */
    private void getNew(UsbCamera c) {
        int n = 0;
        List<Photo> list = new ArrayList<Photo>(c.photos);
        java.util.Collections.reverse(list); // oldest first, like catching up
        for (Photo p : list) if (!p.gone && !missing(p).isEmpty()) n += a.enqueue(p);
        close();
        if (n == 0) a.toast("Those shots are already on your phone or on their way");
    }

    private int onPhoneOnCard(UsbCamera c) {
        int n = 0;
        for (Photo p : c.photos) if (a.store.anyImported(p)) n++;
        return n;
    }

    private void freeCard(final UsbCamera c) {
        busy = "Checking what's on this phone";
        refresh();
        // a gallery lookup per file: thousands on a full card, so not on the main thread
        new Thread(new Runnable() {
            public void run() {
                final List<Integer> hs = new ArrayList<Integer>();
                int sh = 0;
                for (Photo p : new ArrayList<Photo>(c.photos)) {
                    boolean any = false;
                    int j = c.handle(p.folder, p.base, "JPG"), r = c.handle(p.folder, p.base, "ARW");
                    if (j != 0 && onPhone(p.id + ".JPG")) { hs.add(j); any = true; }
                    if (r != 0 && onPhone(p.id + ".ARW")) { hs.add(r); any = true; }
                    if (any) sh++;
                }
                final int shots = sh;
                a.runOnUiThread(new Runnable() {
                    public void run() {
                        busy = null;
                        refresh();
                        askFree(c, hs, shots);
                    }
                });
            }
        }, "free-card").start();
    }

    private void askFree(final UsbCamera c, final List<Integer> hs, int shots) {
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
                                a.runOnUiThread(new Runnable() { public void run() { a.usbReread(); } });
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

    private void confirmInstall() {
        Page.ask(a, "Install AlphaLink on the camera?",
                "The camera's USB restarts in app install mode, then the camera installs the app; keep the cable in. Android may ask again to use the camera.",
                "Install", false, new Runnable() { public void run() { startInstall(); } }, "Cancel", null);
    }

    private void startInstall() {
        final UsbCamera shared = Hub.usb;
        final UsbCamera c = shared != null ? shared : own;
        if (c == null) return;
        error = null;
        installStatus = null;
        if (c.mode == UsbCamera.Mode.INSTALL) {
            busy = "Installing on the camera";
            refresh();
            UsbCamera.io.execute(new Runnable() { public void run() { installNow(c); } });
            return;
        }
        if (a.importer.queued() > 0) { a.toast("Wait for Get to finish, then install"); return; }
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
                    // it disconnects and comes back as another USB device; MainActivity opens it and hands it here
                    if (c == own) own = null;
                    final String oldName = c.device.getDeviceName();
                    a.runOnUiThread(new Runnable() {
                        public void run() {
                            if (shared != null) a.usbGone(shared); else UsbCamera.io.execute(new Runnable() { public void run() { c.close(); } });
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

    /** Gives up if the camera doesn't come back; MainActivity opens it when it does and hands it here. */
    private void waitForCamera(final String oldName, final long until) {
        if (!installWhenBack || !d.isShowing() || own != null) return;
        if (System.currentTimeMillis() > until) {
            installWhenBack = false;
            busy = null;
            error = "The camera didn't come back on the cable. Unplug it, plug it in again and tap Install.";
            refresh();
            return;
        }
        UsbDevice dev = UsbCamera.find(usb);
        if (dev != null && !dev.getDeviceName().equals(oldName)) a.usbCheck(); // back as a new device
        a.ui.postDelayed(new Runnable() { public void run() { waitForCamera(oldName, until); } }, 1000);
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
