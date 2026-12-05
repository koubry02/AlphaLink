package com.instanttransfer.phone;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.net.Uri;
import android.nfc.NfcAdapter;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.text.InputType;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * AlphaLink, phone side (v2 design: the gallery is a contact sheet).
 * Tap the phone on the camera's N mark: Sony's tag names this app's package, so Android opens it,
 * it reads the camera's Wi-Fi from the tag, joins it and shows the card.
 */
public class MainActivity extends Activity implements CameraLink.Listener, Importer.Listener {
    private static final int HAPTIC_CONFIRM = 16; // HapticFeedbackConstants.CONFIRM (API 30)
    private static final int FAILS_BEFORE_ERROR = 3;

    Store store;
    CameraLink link;
    Importer importer;
    ThumbLoader thumbs;
    final Handler ui = new Handler();

    // screens
    private FrameLayout host;
    private View firstRun, joining, error, gallery;
    private TextView joiningSub;
    private TextView errorTitle, errorSub;
    private LinearLayout errorChecks;

    // gallery parts
    private TextView connText, title, sub, segAll, segNew, cancelSel, selectNew, settingsLink;
    private Ui.Dot connDot;
    private LinearLayout connRow, selRow;
    private SheetList grid;
    private TextView formatChip, primaryBtn, sortChip, filterChip;
    private final Adapter adapter = new Adapter();

    // overlays
    private TransferSheet sheet;
    private LinearLayout snack;
    private TextView snackText;
    private Uri lastSaved;
    private String lastSavedMime;

    Viewer viewer;

    /** True while the gallery is on screen (the location track follows it). */
    static volatile boolean visible;
    static final String INSTALLED = "com.instanttransfer.INSTALLED";

    // data: the connected camera's shots plus what the phone remembers of every camera
    List<Photo> all = new ArrayList<Photo>();
    final List<Photo> shown = new ArrayList<Photo>();
    final Set<String> selected = new LinkedHashSet<String>();
    private volatile boolean listedThisLink;
    private static final long HEARTBEAT_MS = 5000;

    // connection
    private volatile boolean polling;
    private Thread poller;
    private boolean userDisconnected;
    private int attempts;
    private volatile int pollFails;
    private boolean everListed;

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Hub.init(this);
        store = Hub.store;
        link = Hub.link;
        thumbs = Hub.thumbs;
        importer = Hub.importer;
        Hub.listen(this);
        store.setOpt("background", false); // background mode is parked for now
        BackgroundService.apply(this);
        buildUi();
        store.cameraId(); // registers a camera set up before 4.0
        all = Library.loadAll(store);
        everListed = !all.isEmpty();
        java.util.List<String> perms = new java.util.ArrayList<String>(java.util.Arrays.asList(
                "android.permission.NEARBY_WIFI_DEVICES",
                "android.permission.ACCESS_LOCAL_NETWORK",
                "android.permission.POST_NOTIFICATIONS"));
        if (store.opt("location")) {
            perms.add("android.permission.ACCESS_FINE_LOCATION");
            perms.add("android.permission.ACCESS_COARSE_LOCATION");
        }
        requestPermissions(perms.toArray(new String[0]), 1);
        checkForUpdates(false);

        if (!handleNfc(getIntent())) {
            if (link.isLan()) { showGallery(); onLinkUp(); } // background mode already found the camera
            else {
                showStart(); // the tap screen first; the gallery is one tap away in its header
                if (store.ssid() != null && store.opt("autoConnect")) { quiet = true; connect(); }
            }
            refreshGrid();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        for (int i = 0; i < perms.length && i < results.length; i++) {
            if (results[i] != 0 && perms[i].endsWith("ACCESS_LOCAL_NETWORK"))
                showError(false);
            if (results[i] == 0 && perms[i].endsWith("FINE_LOCATION") && store.opt("location"))
                Geo.start(this, store.opt("batterySaver"));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        if (store.opt("location")) Geo.start(this, store.opt("batterySaver"));
        NfcAdapter nfc = NfcAdapter.getDefaultAdapter(this);
        if (nfc != null) {
            PendingIntent pi = PendingIntent.getActivity(this, 0,
                    new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    0x02000000 /* FLAG_MUTABLE: NFC fills in the tag */);
            nfc.enableForegroundDispatch(this, pi, null, null);
        }
        refreshGrid();
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        if (!TrackService.running()) Geo.stop(this);
        NfcAdapter nfc = NfcAdapter.getDefaultAdapter(this);
        if (nfc != null)
            nfc.disableForegroundDispatch(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (INSTALLED.equals(intent.getAction())) { installResult(intent); return; }
        handleNfc(intent);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopPolling();
        Hub.unlisten(this);
        // the importer and a background-mode link live on for the background service
        if (!link.isLan()) link.disconnect();
    }

    @Override
    public void onBackPressed() {
        if (!selected.isEmpty()) {
            selected.clear();
            refreshGrid();
            return;
        }
        if (sheet.isShown()) {
            sheet.hide();
            return;
        }
        super.onBackPressed();
    }

    // ---------------------------------------------------------------- NFC

    private boolean handleNfc(final Intent intent) {
        String a = intent == null ? null : intent.getAction();
        if (!NfcAdapter.ACTION_NDEF_DISCOVERED.equals(a) && !NfcAdapter.ACTION_TAG_DISCOVERED.equals(a)
                && !NfcAdapter.ACTION_TECH_DISCOVERED.equals(a))
            return false;
        new Thread(new Runnable() {
            public void run() {
                final SonyNfc.Credentials c = SonyNfc.fromIntent(intent);
                ui.post(new Runnable() {
                    public void run() {
                        if (c != null) {
                            store.setCamera(c.ssid, c.password);
                            attempts = 0;
                        }
                        if (store.ssid() != null) {
                            userDisconnected = false;
                            connect();
                        } else {
                            showStart();
                            toast("Couldn't read the camera's Wi-Fi from the tag. Enter it instead.");
                        }
                    }
                });
            }
        }).start();
        return true;
    }

    // ---------------------------------------------------------------- connection

    void connect() {
        if (store.ssid() == null || store.password() == null) {
            askCredentials();
            return;
        }
        userDisconnected = false;
        boolean prefix = attempts % 2 == 1; // every other try: accept any DIRECT-... network
        attempts++;
        joiningSub.setText(prefix ? "Any DIRECT- camera network" : store.ssid());
        joiningTitle.setText("Joining " + cameraLabel());
        if (!quiet && !link.isUp() && !everListed && error.getVisibility() != View.VISIBLE)
            show(joining);
        setConn(Ui.SECONDARY, "Joining " + cameraLabel());
        link.connect(store.ssid(), store.password(), prefix, this);
    }

    public void onLinkUp() {
        quiet = false;
        attempts = 0;
        pollFails = 0;
        importer.linkChanged();
        setConn(Ui.OK, connectedText());
        ui.removeCallbacks(linkTicker);
        ui.postDelayed(linkTicker, 4000);
        if (store.opt("screenOn"))
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!everListed) {
            title.setText("Reading the card");
            sub.setText("Thumbnails load first; nothing large moves yet");
        }
        showGallery();
        startPolling();
    }

    // camera status from /api/info: card space and battery (when the camera reports it)
    private volatile long cardFree = -1;
    private volatile int cameraBattery = -1;

    private volatile String cameraVersion;
    private boolean warnedLow, warnedCritical;

    private void readStatus(String json) {
        try {
            JSONObject o = new JSONObject(json);
            cardFree = o.optLong("cardFree", -1);
            cameraBattery = o.optInt("battery", -1);
            Hub.cameraBattery = cameraBattery;
            if (o.has("versionName")) cameraVersion = o.optString("versionName");
            reportCameraUpdate(o.optJSONObject("update"));
        } catch (Exception ignored) {}
        if (cameraBattery >= 0 && cameraBattery < 20 && !warnedLow) {
            warnedLow = true;
            ui.post(new Runnable() { public void run() { toast("Camera battery under 20%: one file at a time, nothing loaded ahead"); } });
        }
        if (Hub.criticalBattery() && !warnedCritical) {
            warnedCritical = true;
            ui.post(new Runnable() { public void run() { lowBatteryDialog(); } });
        }
    }

    /** Once per outcome: how the last camera update went (the camera remembers it across restarts). */
    private void reportCameraUpdate(JSONObject u) {
        if (u == null) return;
        final String state = u.optString("state");
        if (state.equals("installing")) return;
        String key = "update.cameraReported";
        String seen = u.optLong("time") + state;
        if (seen.equals(store.str(key))) return;
        store.setStr(key, seen);
        final String msg = u.optString("message");
        ui.post(new Runnable() {
            public void run() {
                if (state.equals("installed")) toast("AlphaLink on the camera is now " + (cameraVersion != null ? cameraVersion : "up to date"));
                else Page.tell(MainActivity.this, "Camera not updated", msg.length() > 0 ? msg : "The camera didn't install the update");
            }
        });
    }

    private void lowBatteryDialog() {
        Page.ask(this, "Camera battery under 10%",
                "The file in progress finishes, then nothing new starts, so the camera doesn't switch off in the middle of one.",
                "OK", false, null, "Continue anyway", new Runnable() { public void run() { Hub.ignoreLowBattery = true; } });
    }

    /**
     * First answer from a camera: which camera it is (its id, or its Wi-Fi name with an app
     * older than 4.0) and how far its clock is from the phone's.
     */
    private String identify(String json) {
        try {
            JSONObject o = new JSONObject(json);
            Cameras.Cam cur = Cameras.current(store);
            if (cur == null) cur = Cameras.useWifi(store, store.ssid() == null ? "camera" : store.ssid(), store.password());
            long camNow = o.optLong("time", 0);
            long offset = camNow > 0 ? System.currentTimeMillis() - camNow : cur.offset;
            cur = Cameras.identify(store, cur, o.optString("id", null), o.optString("model", null),
                    o.has("versionName") ? o.optString("versionName") : null, offset);
            return cur.id;
        } catch (Exception e) {
            return store.cameraId();
        }
    }

    /** The current camera's nickname, else its model. */
    String cameraLabel() {
        Cameras.Cam c = Cameras.current(store);
        return c != null ? c.label() : "the camera";
    }

    /** "Connected", then camera battery, card space and the Wi-Fi link rate where known. */
    private String connectedText() {
        StringBuilder t = new StringBuilder("Connected");
        if (cameraBattery >= 0) t.append(", battery ").append(cameraBattery).append("%");
        if (cardFree >= 0) t.append(String.format(Locale.US, ", card %.1f GB free", cardFree / 1e9));
        int mbps = store.opt("stats") ? link.linkSpeedMbps() : -1;
        if (mbps > 0) t.append(", Wi-Fi ").append(mbps).append(" Mbps");
        return t.toString();
    }

    /** The link rate moves with distance; refresh it while connected. */
    private final Runnable linkTicker = new Runnable() {
        public void run() {
            if (!link.isUp()) return;
            if (pollFails == 0 && everListed) setConn(Ui.OK, connectedText());
            ui.postDelayed(this, 4000);
        }
    };

    public void onLinkDown(String reason) {
        Hub.liveCam = null;
        Hub.cameraBattery = -1;
        ui.removeCallbacks(linkTicker);
        refreshGrid();
        stopPolling();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (userDisconnected)
            return;
        if (attempts >= 6 && (everListed || quiet)) { // not around: stop trying until asked, the library stays usable
            setConn(Ui.SECONDARY, cameraLabel() + " not found. Open AlphaLink on it, then tap Connect");
            refreshGrid();
            return;
        }
        if (store.opt("autoReconnect") && store.ssid() != null) {
            setConn(Ui.MARKER, "Reconnecting to " + cameraLabel());
            if (!everListed && attempts >= 2 && !quiet)
                showError(true);
            ui.postDelayed(new Runnable() {
                public void run() {
                    if (!userDisconnected && !link.isUp())
                        connect();
                }
            }, 3000);
        } else {
            setConn(Ui.ALERT, "Not connected");
            if (!everListed)
                showError(true);
        }
    }

    /**
     * Reads the shot list once, then checks every few seconds that the camera app still answers.
     * The card can't change during a session (the camera doesn't shoot while AlphaLink runs).
     */
    private void startPolling() {
        stopPolling();
        polling = true;
        listedThisLink = false;
        poller = new Thread(new Runnable() {
            public void run() {
                while (polling) {
                    try {
                        if (!listedThisLink) {
                            String info = new String(link.get("/api/info", 8000), "UTF-8");
                            final String cam = identify(info);
                            readStatus(info);
                            byte[] b = link.get("/api/photos", 20000);
                            final List<Photo> list = Photo.parseList(new JSONObject(new String(b, "UTF-8")), cam);
                            Library.saveList(cam, b);
                            Hub.liveCam = cam;
                            listedThisLink = true;
                            ui.post(new Runnable() {
                                public void run() {
                                    if (polling) onPhotos(list);
                                }
                            });
                        } else {
                            readStatus(new String(link.get("/api/info", 8000), "UTF-8"));
                        }
                        pollFails = 0;
                        Thread.sleep(HEARTBEAT_MS);
                    } catch (InterruptedException e) {
                        return;
                    } catch (Exception e) {
                        if (++pollFails >= FAILS_BEFORE_ERROR)
                            ui.post(new Runnable() {
                                public void run() {
                                    if (polling && link.isUp()) showError(false);
                                }
                            });
                        try {
                            Thread.sleep(1500);
                        } catch (InterruptedException ie) {
                            return;
                        }
                    }
                }
            }
        }, "poller");
        poller.start();
    }

    private void stopPolling() {
        polling = false;
        if (poller != null)
            poller.interrupt();
        poller = null;
    }

    private void onPhotos(List<Photo> list) {
        // this camera's live list, plus what's remembered of the others
        List<Photo> merged = new ArrayList<Photo>(list);
        String cam = Hub.liveCam;
        for (Cameras.Cam c : Cameras.all(store)) if (!c.id.equals(cam)) merged.addAll(Library.loadList(c.id));
        all = merged;
        Cameras.Cam c = Cameras.get(store, cam);
        if (c != null) { c.shots = list.size(); Cameras.put(store, c); }
        if (c != null && !c.setup && !setupShown) { // first time this camera connects: name it, set the usual things
            setupShown = true;
            new Pages.Setup(this, c.id).show();
        }
        everListed = true;
        if (store.auto()) catchUp(list);
        offerCameraUpdate();
        setConn(Ui.OK, connectedText());
        showGallery();
        refreshGrid();
    }

    /**
     * With "Get new shots when you connect" on, each connection queues everything newer than the
     * newest shot already on the phone. A card the phone has never imported from is left alone, so
     * connecting never starts a whole-card import.
     */
    private void catchUp(List<Photo> list) {
        long newest = -1;
        for (Photo p : list)
            if (store.anyImported(p)) newest = Math.max(newest, p.time);
        if (newest < 0) return;
        List<Photo> later = new ArrayList<Photo>();
        for (Photo p : list)
            if (p.time > newest && !store.isPhotoImported(p)) later.add(p);
        java.util.Collections.sort(later, new java.util.Comparator<Photo>() {
            public int compare(Photo x, Photo y) { return x.time < y.time ? -1 : x.time > y.time ? 1 : 0; }
        });
        int n = 0;
        for (Photo p : later) n += enqueue(p);
        if (n > 0) toast("Getting " + later.size() + (later.size() == 1 ? " new shot" : " new shots"));
    }

    // ---------------------------------------------------------------- importing

    /** Files the chosen format asks for. RAW falls back to JPG when there is no ARW, and vice versa. */
    /** Deletes the selected shots (JPG and RAW) from the camera's card, after a confirmation. */
    private void confirmDelete() {
        final List<Photo> picked = new ArrayList<Photo>();
        int notOnPhone = 0;
        for (Photo p : all)
            if (selected.contains(p.id) && thumbs.live(p)) {
                picked.add(p);
                if (!store.isPhotoImported(p)) notOnPhone++;
            }
        if (!link.isUp() || picked.isEmpty()) {
            toast("Connect to " + cameraLabel() + " to delete from it");
            return;
        }
        String msg = "The files are removed from the camera's card. This can't be undone.";
        if (notOnPhone > 0)
            msg += "\n\n" + notOnPhone + (notOnPhone == 1 ? " of them isn't" : " of them aren't") + " on this phone yet.";
        Page.ask(this, "Delete " + picked.size() + (picked.size() == 1 ? " shot" : " shots") + " from the camera?", msg,
                "Delete", true, new Runnable() { public void run() { deleteOnCamera(picked); } }, "Cancel", null);
    }

    private void deleteOnCamera(final List<Photo> picked) {
        selected.clear();
        refreshGrid();
        final boolean firstTime = store.str("deletedOnce") == null;
        new Thread(new Runnable() {
            public void run() {
                int done = 0;
                String how = null, dbError = null;
                for (Photo p : picked) {
                    try {
                        JSONObject r = new JSONObject(new String(link.get("/api/delete?shot=" + p.path(), 15000), "UTF-8"));
                        if (r.optBoolean("deleted")) done++;
                        if (!"gone".equals(r.optString("via"))) how = r.optString("via", "file");
                        if (r.has("dbError")) dbError = r.optString("dbError");
                    } catch (Exception e) {
                        // old camera app: file by file
                        boolean ok = true;
                        for (String ext : new String[] { "JPG", "ARW" }) {
                            if (ext.equals("JPG") ? !p.hasJpg() : !p.hasRaw()) continue;
                            try {
                                ok &= new String(link.get("/api/delete?file=" + p.path() + "." + ext, 10000), "UTF-8").contains("true");
                            } catch (Exception e2) {
                                ok = false;
                            }
                        }
                        if (ok) done++;
                    }
                }
                final int n = done;
                final String via = how, err = dbError;
                listedThisLink = false; // read the card again
                ui.post(new Runnable() {
                    public void run() {
                        toast(n == picked.size() ? "Deleted " + n + (n == 1 ? " shot" : " shots") + " from the camera"
                                : "Deleted " + n + " of " + picked.size() + ". The others are still on the camera");
                        if (firstTime && n > 0) {
                            store.setStr("deletedOnce", "1");
                            boolean db = "database".equals(via);
                            Page.tell(MainActivity.this, db ? "Deleted through the camera's database" : "Deleted as files",
                                    db ? "The camera's own image database removed the shots, like a delete on the camera. Check playback once to be sure."
                                            : "The camera's image database couldn't be used" + (err != null ? " (" + err + ")" : "")
                                            + ", so the files were deleted directly. Check the camera's playback once. If it asks to recover its image database, run that on the camera.");
                        }
                    }
                });
            }
        }, "delete").start();
    }

    List<Importer.Job> jobsFor(Photo p, String f) {
        List<Importer.Job> out = new ArrayList<Importer.Job>();
        boolean jpg = f.equals(Store.FORMAT_JPG) || f.equals(Store.FORMAT_BOTH);
        boolean raw = f.equals(Store.FORMAT_RAW) || f.equals(Store.FORMAT_BOTH);
        if (raw && !p.hasRaw()) jpg = true;
        if (jpg && !p.hasJpg() && p.hasRaw()) raw = true;
        if (jpg && p.hasJpg()) out.add(new Importer.Job(p, "JPG"));
        if (raw && p.hasRaw()) out.add(new Importer.Job(p, "ARW"));
        return out;
    }

    int enqueue(Photo p) {
        return enqueueJobs(jobsFor(p, store.format()));
    }

    int enqueueJobs(List<Importer.Job> jobs) {
        int n = 0;
        for (Importer.Job j : jobs)
            if (importer.add(j)) {
                n++;
                sheet.added(j);
            }
        if (n > 0) {
            hideSnack();
            sheet.show();
        }
        refreshGrid();
        return n;
    }

    private void primaryClicked() {
        if (!selected.isEmpty()) {
            int n = 0, away = 0;
            for (Photo p : all)
                if (selected.contains(p.id)) {
                    if (thumbs.live(p)) n += enqueue(p);
                    else if (!store.isPhotoImported(p)) away++;
                }
            selected.clear();
            if (away > 0) toast(away + (away == 1 ? " shot is" : " shots are") + " on a camera that isn't connected");
            else if (n == 0) toast("Those shots are already on your phone");
        } else if (importer.queued() > 0) {
            sheet.show();
        } else if (!link.isUp()) {
            if (store.ssid() != null) connect(); else showStart();
        } else {
            int n = 0;
            for (Photo p : all)
                if (thumbs.live(p) && !store.isPhotoImported(p)) n += enqueue(p);
            if (n == 0) toast("Everything is already on your phone");
        }
        refreshGrid();
    }

    /** Shots on the connected camera that aren't on the phone yet. */
    private int newOnCamera() {
        int n = 0;
        for (Photo p : all) if (thumbs.live(p) && !store.isPhotoImported(p)) n++;
        return n;
    }

    public void onProgress(String name, long done, long total, double mbps, int queued, long eta) {
        sheet.progress(name, done, total, mbps, eta);
        updateDock();
    }

    public void onImported(Importer.Job job, Uri uri) {
        if (store.opt("haptic"))
            grid.performHapticFeedback(HAPTIC_CONFIRM);
        lastSaved = uri;
        lastSavedMime = job.ext.equals("ARW") ? "image/x-sony-arw" : "image/jpeg";
        if (job.key().equals(shareWhenSaved)) {
            shareWhenSaved = null;
            share(uri, lastSavedMime, job.fileName());
        }
        sheet.finished(job, true);
        refreshGrid();
        if (viewer != null) viewer.refresh();
    }

    public void onFailed(Importer.Job job, String reason) {
        if (job.key().equals(shareWhenSaved)) {
            shareWhenSaved = null;
            toast("Couldn't get " + job.fileName() + " to share it");
        }
        sheet.finished(job, false);
        if (viewer != null) viewer.refresh();
        toast("Couldn't get " + job.fileName() + ": " + reason);
        refreshGrid();
    }

    public void onIdle() {
        int shots = sheet.batchShots(), failed = sheet.batchFailed();
        sheet.reset();
        sheet.hide();
        updateDock();
        if (shots > 0)
            showSnack(shots + (shots == 1 ? " shot" : " shots") + " saved to " + Importer.FOLDER.replaceAll("/$", "")
                    + (failed > 0 ? ", " + failed + " failed" : ""));
    }

    // ---------------------------------------------------------------- opening files

    void openInGallery(Uri uri, String mime) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, mime);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            i.setPackage("com.sec.android.gallery3d"); // Samsung Gallery
            startActivity(i);
            return;
        } catch (Exception ignored) {}
        try {
            i.setPackage(null);
            startActivity(i);
        } catch (Exception e) {
            toast("No app can open this file");
        }
    }

    // ---------------------------------------------------------------- share

    private String shareWhenSaved; // file key to share as soon as it lands on the phone

    /** Share a shot: asks JPG or RAW when it has both; fetches the file first if needed. */
    void shareShot(final Photo p) {
        if (p.hasJpg() && p.hasRaw()) {
            Page.choose(this, "Share " + p.base, new String[] { "JPG", "RAW" },
                    new String[] { mb(p.jpg) + ", ready for WhatsApp and the like", mb(p.raw) + ", sent as a file" }, new Page.Pick() {
                        public void picked(int which) { shareFile(p, which == 0 ? "JPG" : "ARW"); }
                    });
        } else {
            shareFile(p, p.hasJpg() ? "JPG" : "ARW");
        }
    }

    private void shareFile(Photo p, String ext) {
        String key = p.id + "." + ext;
        Uri u = store.importedUri(key);
        if (u != null && thumbs.exists(u)) {
            share(u, ext.equals("ARW") ? "image/x-sony-arw" : "image/jpeg", p.base + "." + ext);
            return;
        }
        if (!thumbs.live(p)) {
            toast("Connect to the camera to get " + p.base + "." + ext + " first");
            return;
        }
        shareWhenSaved = key;
        Importer.Job job = new Importer.Job(p, ext);
        if (store.isImported(key)) store.forgetImported(key); // deleted from the gallery since: get it again
        if (importer.addFirst(job)) sheet.added(job);
        toast("Getting " + p.base + "." + ext + ", then sharing");
    }

    /**
     * Shares a saved file. A JPG with a location goes as a copy without it when "Remove location
     * when sharing" is on; the file in the gallery keeps it.
     */
    void share(final Uri uri, final String mime, final String name) {
        if (!mime.equals("image/jpeg") || !store.opt("stripLocation")) { shareNow(uri, mime, name); return; }
        new Thread(new Runnable() {
            public void run() {
                Uri out = uri;
                try {
                    java.io.File f = new java.io.File(ShareProvider.dir(MainActivity.this), name);
                    java.io.InputStream in = getContentResolver().openInputStream(uri);
                    java.io.OutputStream o = new java.io.FileOutputStream(f);
                    try {
                        byte[] b = new byte[65536];
                        int n;
                        while ((n = in.read(b)) > 0) o.write(b, 0, n);
                    } finally {
                        in.close();
                        o.close();
                    }
                    Geo.strip(f);
                    out = ShareProvider.uriFor(f);
                } catch (Exception e) {
                    android.util.Log.w("AlphaLink", "share copy failed: " + e);
                }
                final Uri u = out;
                ui.post(new Runnable() { public void run() { shareNow(u, mime, name); } });
            }
        }, "share").start();
    }

    private void shareNow(Uri uri, String mime, String name) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(mime);
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "Share " + name));
    }

    void openGooglePhotos() {
        Intent i = getPackageManager().getLaunchIntentForPackage("com.google.android.apps.photos");
        if (i == null) {
            toast("Google Photos isn't installed");
            return;
        }
        startActivity(i);
        Toast.makeText(this, "In Photos: profile picture, Photos settings, Backup, Back up device folders, then JPEG", Toast.LENGTH_LONG).show();
    }

    // ---------------------------------------------------------------- UI: build

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BLACK);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                        in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
                return in;
            }
        });
        host = new FrameLayout(this);
        root.addView(host, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));

        firstRun = buildFirstRun();
        joining = buildJoining();
        error = buildError();
        gallery = buildGallery();
        for (View v : new View[] { firstRun, joining, error, gallery }) {
            v.setVisibility(View.GONE);
            host.addView(v, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        }

        sheet = new TransferSheet(this);
        root.addView(sheet.view(), new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM));

        snack = Ui.row(this);
        snack.setBackground(Ui.round(0xFFE9EAEC, dp(14)));
        snack.setPadding(dp(18), dp(4), dp(8), dp(4));
        snackText = Ui.text(this, 14, 0xFF1A1B1D, false);
        snack.addView(snackText, Ui.weight(1));
        TextView open = Ui.link(this, "Open", 0xFF8A5A00);
        open.setPadding(dp(12), 0, dp(12), 0);
        open.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (lastSaved != null) openInGallery(lastSaved, lastSavedMime);
                hideSnack();
            }
        });
        snack.addView(open);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM);
        slp.setMargins(dp(14), 0, dp(14), dp(86));
        snack.setVisibility(View.GONE);
        root.addView(snack, slp);

        setContentView(root);
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private LinearLayout viewingArea(int top) {
        LinearLayout v = Ui.column(this);
        v.setPadding(dp(24), dp(top), dp(24), dp(14));
        return v;
    }

    /** Connecting quietly from the tap screen: no joining or error screens, just its status line. */
    private boolean quiet, setupShown;
    private TextView joiningTitle;
    private TextView startLibrary, startConnect, startStatus;
    private Ui.Dot startDot;

    private View buildFirstRun() {
        LinearLayout col = Ui.column(this);
        LinearLayout bar = Ui.row(this);
        bar.setPadding(dp(20), dp(14), dp(12), 0);
        startDot = new Ui.Dot(this, Ui.SECONDARY);
        bar.addView(startDot, Ui.lp(dp(8), dp(8)));
        startStatus = Ui.text(this, 13.5f, Ui.SECONDARY, false);
        startStatus.setPadding(dp(10), 0, 0, 0);
        startStatus.setSingleLine(true);
        startStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(startStatus, Ui.weight(1));
        startLibrary = Ui.link(this, "Library", Ui.TEXT);
        startLibrary.setPadding(dp(12), 0, dp(12), 0);
        startLibrary.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showGallery(); }
        });
        bar.addView(startLibrary);
        col.addView(bar, Ui.lp(Ui.MATCH, dp(48)));
        LinearLayout head = viewingArea(30);
        head.addView(Ui.title(this, "Tap your phone on the camera"));
        TextView s = Ui.text(this, 15, Ui.SECONDARY, false);
        s.setText("Start AlphaLink on the a5100, then hold the middle of this phone's back against the N mark.");
        s.setLineSpacing(0, 1.3f);
        s.setPadding(0, dp(10), 0, 0);
        head.addView(s);
        col.addView(head);
        col.addView(new TapIllustration(this), new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        LinearLayout act = Ui.column(this);
        act.setPadding(dp(24), 0, dp(24), dp(24));
        TextView hint = Ui.text(this, 13, Ui.SECONDARY, false);
        hint.setText("AlphaLink shows its Wi-Fi name and password on the camera if you'd rather type them.");
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(0, 1.3f);
        hint.setPadding(0, 0, 0, dp(14));
        act.addView(hint);
        startConnect = Ui.primary(this, "Connect");
        startConnect.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { quiet = false; attempts = 0; connect(); }
        });
        LinearLayout.LayoutParams clp = Ui.lp(Ui.MATCH, Ui.WRAP);
        clp.bottomMargin = dp(10);
        act.addView(startConnect, clp);
        TextView enter = Ui.ghost(this, "Enter Wi-Fi details");
        enter.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { askCredentials(); }
        });
        act.addView(enter, Ui.lp(Ui.MATCH, Ui.WRAP));
        col.addView(act);
        return col;
    }

    /** The tap screen: where AlphaLink opens. Library in its header goes to the gallery. */
    void showStart() {
        boolean known = store.ssid() != null;
        startConnect.setVisibility(known ? View.VISIBLE : View.GONE);
        startConnect.setText("Connect to " + cameraLabel());
        startLibrary.setVisibility(known || !all.isEmpty() ? View.VISIBLE : View.GONE);
        if (!known) { startDot.setColor(Ui.SECONDARY); startStatus.setText("No camera yet"); }
        show(firstRun);
    }

    private View buildJoining() {
        LinearLayout col = Ui.column(this);
        LinearLayout head = viewingArea(70);
        joiningTitle = Ui.title(this, "Joining the camera");
        head.addView(joiningTitle);
        joiningSub = Ui.text(this, 15, Ui.SECONDARY, false);
        joiningSub.setPadding(0, dp(10), 0, 0);
        head.addView(joiningSub);
        Ui.Bar bar = new Ui.Bar(this);
        LinearLayout.LayoutParams blp = Ui.lp(Ui.MATCH, dp(4));
        blp.topMargin = dp(24);
        head.addView(bar, blp);
        col.addView(head);
        View spacer = new View(this);
        col.addView(spacer, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        TextView hint = Ui.text(this, 13, Ui.SECONDARY, false);
        hint.setText("Android asks once to join the camera's network. After that it joins without asking.");
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(0, 1.3f);
        hint.setPadding(dp(24), 0, dp(24), dp(14));
        col.addView(hint);
        LinearLayout act = Ui.column(this);
        act.setPadding(dp(24), 0, dp(24), dp(24));
        TextView cancel = Ui.ghost(this, "Cancel");
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                userDisconnected = true;
                link.disconnect();
                show(store.ssid() == null ? firstRun : gallery);
                setConn(Ui.SECONDARY, "Not connected");
            }
        });
        act.addView(cancel, Ui.lp(Ui.MATCH, Ui.WRAP));
        col.addView(act);
        return col;
    }

    private View buildError() {
        LinearLayout col = Ui.column(this);
        LinearLayout head = viewingArea(70);
        errorTitle = Ui.title(this, "Can't reach the camera");
        head.addView(errorTitle);
        errorSub = Ui.text(this, 15, Ui.SECONDARY, false);
        errorSub.setLineSpacing(0, 1.3f);
        errorSub.setPadding(0, dp(10), 0, 0);
        head.addView(errorSub);
        col.addView(head);
        errorChecks = Ui.column(this);
        errorChecks.setPadding(dp(16), dp(8), dp(16), 0);
        col.addView(errorChecks, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        LinearLayout act = Ui.column(this);
        act.setPadding(dp(24), 0, dp(24), dp(24));
        TextView retry = Ui.primary(this, "Try again");
        retry.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                attempts = 0;
                link.disconnect();
                connect();
            }
        });
        act.addView(retry, Ui.lp(Ui.MATCH, Ui.WRAP));
        col.addView(act);
        return col;
    }

    private void addCheck(String head, String body, String action, View.OnClickListener l) {
        LinearLayout c = Ui.column(this);
        c.setBackground(Ui.round(Ui.SURFACE, dp(18)));
        c.setPadding(dp(16), dp(14), dp(16), dp(action == null ? 14 : 4));
        TextView h = Ui.text(this, 15, Ui.TEXT, true);
        h.setText(head);
        c.addView(h);
        TextView b = Ui.text(this, 13, Ui.SECONDARY, false);
        b.setText(body);
        b.setLineSpacing(0, 1.3f);
        b.setPadding(0, dp(5), 0, 0);
        c.addView(b);
        if (action != null) {
            TextView a = Ui.link(this, action, Ui.MARKER);
            a.setOnClickListener(l);
            c.addView(a);
        }
        LinearLayout.LayoutParams lp = Ui.lp(Ui.MATCH, Ui.WRAP);
        lp.bottomMargin = dp(10);
        errorChecks.addView(c, lp);
    }

    /** @param joinFailed true: couldn't join the Wi-Fi; false: joined, but the camera app didn't answer */
    void showError(boolean joinFailed) {
        errorChecks.removeAllViews();
        if (joinFailed) {
            errorTitle.setText("Can't join the camera's Wi-Fi");
            errorSub.setText("The phone couldn't find or join " + (store.ssid() == null ? "the camera" : store.ssid()) + ".");
            addCheck("AlphaLink isn't open on the camera", "Start it from Application List. The phone keeps trying and connects by itself.", null, null);
            addCheck("Airplane Mode is on, on the camera", "MENU, Wireless, Airplane Mode: Off.", null, null);
            addCheck("The Wi-Fi details are wrong", "Tap the N mark again, or type them from the camera's details panel.", "Enter Wi-Fi details",
                    new View.OnClickListener() { public void onClick(View v) { askCredentials(); } });
        } else {
            errorTitle.setText("Can't reach the camera");
            errorSub.setText("The phone joined " + (store.ssid() == null ? "the camera" : store.ssid()) + " but AlphaLink on the camera didn't answer.");
            addCheck("AlphaLink isn't open on the camera", "Start it from Application List. The phone reconnects by itself.", null, null);
            addCheck("The camera went to sleep", "Half-press the shutter to wake it.", null, null);
            addCheck("Nearby devices is off", "Android 17 blocks the camera without it.", "Open settings", new View.OnClickListener() {
                public void onClick(View v) {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                }
            });
        }
        show(error);
    }

    private View buildGallery() {
        FrameLayout frame = new FrameLayout(this);
        LinearLayout col = Ui.column(this);
        frame.addView(col, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));

        LinearLayout head = viewingArea(18);
        // connection line + settings, or selection actions
        connRow = Ui.row(this);
        connDot = new Ui.Dot(this, Ui.SECONDARY);
        connRow.addView(connDot, Ui.lp(dp(7), dp(7)));
        connText = Ui.text(this, 13, Ui.SECONDARY, false);
        connText.setOnClickListener(new View.OnClickListener() { // not connected: back to the tap screen
            public void onClick(View v) { if (!link.isUp()) showStart(); }
        });
        connText.setPadding(dp(8), 0, 0, 0);
        connText.setText("Not connected");
        connRow.addView(connText, Ui.weight(1));
        TextView more = Ui.link(this, "More", Ui.TEXT);
        more.setPadding(dp(12), 0, 0, 0);
        more.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showMore(); }
        });
        connRow.addView(more);
        settingsLink = Ui.link(this, "Settings", Ui.TEXT);
        settingsLink.setPadding(dp(12), 0, 0, 0);
        settingsLink.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { new SettingsScreen(MainActivity.this).show(); }
        });
        connRow.addView(settingsLink);
        head.addView(connRow, Ui.lp(Ui.MATCH, dp(48)));

        selRow = Ui.row(this);
        cancelSel = Ui.link(this, "Cancel", Ui.TEXT);
        cancelSel.setPadding(0, 0, dp(12), 0);
        cancelSel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { selected.clear(); refreshGrid(); }
        });
        selRow.addView(cancelSel);
        selRow.addView(new View(this), Ui.weight(1));
        TextView deleteSel = Ui.link(this, "Delete", Ui.ALERT);
        deleteSel.setPadding(dp(12), 0, 0, 0);
        deleteSel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmDelete(); }
        });
        selRow.addView(deleteSel);
        TextView editSel = Ui.link(this, "Edit", Ui.TEXT);
        editSel.setPadding(dp(12), 0, 0, 0);
        editSel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                List<Photo> list = new ArrayList<Photo>();
                for (Photo p : all) if (selected.contains(p.id)) list.add(p);
                editMany(list);
            }
        });
        selRow.addView(editSel);
        TextView pickSel = Ui.link(this, "Pick", Ui.TEXT);
        pickSel.setPadding(dp(12), 0, 0, 0);
        pickSel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                for (String id : selected) store.setFlag(id, 1);
                toast(selected.size() + (selected.size() == 1 ? " shot" : " shots") + " picked");
                selected.clear();
                refreshGrid();
            }
        });
        selRow.addView(pickSel);
        selectNew = Ui.link(this, "Select all", Ui.MARKER);
        selectNew.setPadding(dp(12), 0, 0, 0);
        selectNew.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                for (int k = 0; k < shown.size(); k++) selected.addAll(idsAt(k));
                refreshGrid();
            }
        });
        selRow.addView(selectNew);
        selRow.setVisibility(View.GONE);
        head.addView(selRow, Ui.lp(Ui.MATCH, dp(48)));

        title = Ui.title(this, "AlphaLink");
        LinearLayout.LayoutParams tlp = Ui.lp(Ui.MATCH, Ui.WRAP);
        tlp.topMargin = dp(18);
        head.addView(title, tlp);
        sub = Ui.text(this, 15, Ui.SECONDARY, false);
        sub.setPadding(0, dp(8), 0, 0);
        head.addView(sub);
        col.addView(head);

        // All / Not on phone
        LinearLayout seg = Ui.row(this);
        seg.setBackground(Ui.round(Ui.SURFACE, dp(24)));
        seg.setPadding(dp(4), dp(4), dp(4), dp(4));
        segAll = segment("All", false);
        segNew = segment("Not on phone", true);
        seg.addView(segAll, Ui.weight(1));
        seg.addView(segNew, Ui.weight(1));
        // segmented filter + sort, on one line
        LinearLayout filterRow = Ui.row(this);
        filterRow.addView(seg, Ui.weight(1));
        sortChip = Ui.chip(this, "");
        sortChip.setMinHeight(dp(48));
        sortChip.setTextSize(13.5f);
        sortChip.setPadding(dp(14), 0, dp(14), 0);
        sortChip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSortMenu(v); }
        });
        LinearLayout.LayoutParams scl = Ui.lp(Ui.WRAP, Ui.WRAP);
        scl.leftMargin = dp(8);
        filterRow.addView(sortChip, scl);
        filterChip = Ui.chip(this, "Filter");
        filterChip.setMinHeight(dp(48));
        filterChip.setTextSize(13.5f);
        filterChip.setPadding(dp(14), 0, dp(14), 0);
        filterChip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showFilters(); }
        });
        LinearLayout.LayoutParams fcl = Ui.lp(Ui.WRAP, Ui.WRAP);
        fcl.leftMargin = dp(8);
        filterRow.addView(filterChip, fcl);
        LinearLayout.LayoutParams sl = Ui.lp(Ui.MATCH, Ui.WRAP);
        sl.setMargins(dp(16), dp(2), dp(16), dp(10));
        col.addView(filterRow, sl);

        grid = new SheetList(this);
        grid.setDivider(null);
        grid.setDividerHeight(0);
        grid.setPadding(dp(2), 0, dp(2), dp(96));
        grid.setClipToPadding(false);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setAdapter(adapter);
        col.addView(grid, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        // dock: format chip + one primary action, in the thumb zone
        LinearLayout dock = Ui.row(this);
        dock.setPadding(dp(16), dp(14), dp(16), dp(16));
        dock.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0x00000000, 0xFF000000, 0xFF000000 }));
        formatChip = Ui.chip(this, store.format());
        formatChip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                cycleFormat();
            }
        });
        dock.addView(formatChip);
        primaryBtn = Ui.primary(this, "Get");
        primaryBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { primaryClicked(); }
        });
        LinearLayout.LayoutParams plp = Ui.weight(1);
        plp.leftMargin = dp(10);
        dock.addView(primaryBtn, plp);
        frame.addView(dock, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM));
        return frame;
    }

    void showSortMenu(View anchor) {
        Pages.sort(this, null);
    }

    void scrollToTop() {
        if (grid != null) grid.setSelection(0);
    }

    /** Orders the gallery by the chosen sort. The camera sends newest first. */
    private void sortShown() {
        final String s = store.sort();
        java.util.Collections.sort(shown, new java.util.Comparator<Photo>() {
            public int compare(Photo x, Photo y) {
                if (s.equals("Oldest first")) return x.time != y.time ? (x.time < y.time ? -1 : 1) : x.id.compareTo(y.id);
                if (s.equals("File name")) return x.base.compareTo(y.base) != 0 ? x.base.compareTo(y.base) : x.folder.compareTo(y.folder);
                if (s.equals("Largest first")) {
                    long a = x.jpg + x.raw, b = y.jpg + y.raw;
                    return a != b ? (a > b ? -1 : 1) : y.id.compareTo(x.id);
                }
                return x.time != y.time ? (x.time > y.time ? -1 : 1) : y.id.compareTo(x.id);
            }
        });
    }

    void cycleFormat() {
        String f = store.format();
        store.setFormat(f.equals(Store.FORMAT_JPG) ? Store.FORMAT_RAW
                : f.equals(Store.FORMAT_RAW) ? Store.FORMAT_BOTH : Store.FORMAT_JPG);
        refreshGrid();
    }

    private TextView segment(String label, final boolean onlyNew) {
        TextView t = Ui.text(this, 13.5f, Ui.SECONDARY, true);
        t.setText(label);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(40));
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                store.setOnlyNew(onlyNew);
                refreshGrid();
            }
        });
        return t;
    }

    // ---------------------------------------------------------------- UI: state

    private void show(View screen) {
        for (View v : new View[] { firstRun, joining, error, gallery })
            v.setVisibility(v == screen ? View.VISIBLE : View.GONE);
    }

    private void showGallery() {
        show(gallery);
    }

    private void setConn(int color, String text) {
        connDot.setColor(color);
        connText.setText(text);
        if (startDot != null) { startDot.setColor(color); startStatus.setText(text); }
    }

    private void toggle(Photo p) {
        List<Photo> stack = stacks.get(p.id);
        if (stack != null) { // a collapsed burst: select or clear all of it
            boolean all = true;
            for (Photo q : stack) all &= selected.contains(q.id);
            for (Photo q : stack) if (all) selected.remove(q.id); else selected.add(q.id);
        } else if (!selected.remove(p.id)) {
            selected.add(p.id);
        }
        refreshGrid();
    }

    /** Adds a shot (or a whole burst) to the selection without ever removing it: S Pen drag-select. */
    void addToSelection(String id) {
        List<Photo> stack = stacks.get(id);
        boolean changed = false;
        if (stack != null) for (Photo q : stack) changed |= selected.add(q.id);
        else changed = selected.add(id);
        if (changed) refreshGrid();
    }

    /** Tap on a frame: opens it, or selects while selecting (or when "Tap opens the photo" is off). */
    void cellTapped(int pos) {
        if (pos < 0 || pos >= shown.size()) return;
        Photo p = shown.get(pos);
        List<Photo> stack = stacks.get(p.id);
        if (!selected.isEmpty() || !store.opt("tapPreview")) toggle(p);
        else if (stack != null) new Viewer(MainActivity.this, stack, 0).show(); // swipe through the burst
        else new Viewer(MainActivity.this, pos).show();
    }

    void cellLongPressed(int pos) {
        if (pos < 0 || pos >= shown.size()) return;
        if (!store.opt("tapPreview") && selected.isEmpty()) { new Viewer(MainActivity.this, pos).show(); return; }
        toggle(shown.get(pos));
        grid.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        grid.beginDragSelect(pos); // keep the finger down and drag to select a range
    }

    // ---------------------------------------------------------------- drag to select a range

    private Set<String> dragBase;
    private boolean dragAdding;
    private int dragAnchor = -1, dragLast = -1;

    private List<String> idsAt(int pos) {
        List<String> out = new ArrayList<String>();
        if (pos < 0 || pos >= shown.size()) return out;
        List<Photo> st = stacks.get(shown.get(pos).id);
        if (st != null) for (Photo q : st) out.add(q.id); else out.add(shown.get(pos).id);
        return out;
    }

    void dragSelectStart(int pos) {
        dragSelectStart(pos, false);
    }

    /** add: the S Pen always adds; a finger adds or clears depending on what the long press did. */
    void dragSelectStart(int pos, boolean add) {
        if (add) for (String id : idsAt(pos)) selected.add(id);
        dragAnchor = pos;
        dragLast = pos;
        dragAdding = add || selected.containsAll(idsAt(pos));
        dragBase = new HashSet<String>(selected);
        if (add) refreshGrid();
    }

    void dragSelectTo(int pos) {
        if (dragBase == null || pos == dragLast) return;
        dragLast = pos;
        Set<String> next = new HashSet<String>(dragBase);
        for (int k = Math.min(dragAnchor, pos); k <= Math.max(dragAnchor, pos); k++)
            for (String id : idsAt(k)) { if (dragAdding) next.add(id); else next.remove(id); }
        selected.clear();
        selected.addAll(next);
        refreshGrid();
    }

    /** Pinch on the sheet: -1 bigger frames, +1 smaller. Keeps the first frame on screen in view. */
    void changeColumns(int delta) {
        int n = Math.max(2, Math.min(7, store.columns() + delta));
        if (n == store.columns()) return;
        int first = -1;
        int row = grid.getFirstVisiblePosition();
        for (int i = row; i < rows.size() && first < 0; i++) if (rows.get(i).head == null) first = rows.get(i).from;
        store.setColumns(n);
        refreshGrid();
        grid.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        if (first >= 0)
            for (int i = 0; i < rows.size(); i++) {
                Row r = rows.get(i);
                if (r.head == null && first >= r.from && first < r.to) { grid.setSelection(i > 0 && rows.get(i - 1).head != null ? i - 1 : i); break; }
            }
    }

    /** S Pen button held while tapping: select, never open. */
    void cellPenTapped(int pos) {
        if (pos >= 0 && pos < shown.size()) toggle(shown.get(pos));
    }

    // ---------------------------------------------------------------- bursts

    /** Collapsed bursts on screen: cover id to every shot in the burst, cover first. */
    final java.util.Map<String, List<Photo>> stacks = new java.util.HashMap<String, List<Photo>>();

    private static int number(Photo p) {
        int n = 0, i = p.base.length() - 1, mul = 1;
        while (i >= 0 && Character.isDigit(p.base.charAt(i)) && mul <= 100000) { n += (p.base.charAt(i) - '0') * mul; mul *= 10; i--; }
        return mul == 1 ? -1 : n;
    }

    private boolean dateSort() {
        String sort = store.sort();
        return sort.equals(Store.SORTS[0]) || sort.equals(Store.SORTS[1]);
    }

    /**
     * Shots in a row (consecutive file numbers in one folder, at most 2 s apart: the camera's
     * clock steps in 2 s) collapse into one stack. Only in date order, where a row means a burst.
     */
    private void groupBursts() {
        stacks.clear();
        if (!store.opt("bursts") || !dateSort()) return;
        List<Photo> out = new ArrayList<Photo>();
        List<Photo> run = new ArrayList<Photo>();
        for (Photo p : shown) {
            if (!run.isEmpty()) {
                Photo last = run.get(run.size() - 1);
                int a = number(last), b = number(p);
                boolean next = a >= 0 && b >= 0 && Math.abs(a - b) == 1 && last.folder.equals(p.folder)
                        && last.cam.equals(p.cam) && Math.abs(last.time - p.time) <= 2000;
                if (!next) { flushRun(run, out); run = new ArrayList<Photo>(); }
            }
            run.add(p);
        }
        flushRun(run, out);
        shown.clear();
        shown.addAll(out);
    }

    private void flushRun(List<Photo> run, List<Photo> out) {
        if (run.isEmpty()) return;
        if (run.size() >= 3) { // two shots in a row is usually just two shots
            out.add(run.get(0));
            stacks.put(run.get(0).id, run);
        } else {
            out.addAll(run);
        }
    }

    // ---------------------------------------------------------------- filters

    static final String[] FILTERS = { "Picks", "Hide rejects", "RAW+JPG", "JPG only", "RAW only", "Turned by you", "Bursts", "With a place", "Edited" };

    Set<String> filters() {
        Set<String> f = new HashSet<String>();
        String v = store.str("filters");
        if (v != null) for (String k : v.split("\\|")) if (k.length() > 0) f.add(k);
        return f;
    }

    private void showFilters() {
        new Pages.Filter(this).show();
    }

    void saveFilters(Set<String> f) {
        StringBuilder b = new StringBuilder();
        for (String k : f) b.append(k).append('|');
        store.setStr("filters", b.toString());
        refreshGrid();
        grid.setSelection(0);
    }

    private boolean passes(Photo p, Set<String> f) {
        if (f.isEmpty()) return true;
        int flag = store.flag(p.id);
        if (f.contains("Picks") && flag != 1) return false;
        if (f.contains("Hide rejects") && flag == -1) return false;
        boolean anyType = f.contains("RAW+JPG") || f.contains("JPG only") || f.contains("RAW only");
        if (anyType) {
            boolean both = p.hasJpg() && p.hasRaw();
            if (!((f.contains("RAW+JPG") && both) || (f.contains("JPG only") && p.hasJpg() && !p.hasRaw())
                    || (f.contains("RAW only") && p.hasRaw() && !p.hasJpg()))) return false;
        }
        if (f.contains("Turned by you") && store.rotation(p.id) == 0) return false;
        if (f.contains("With a place") && store.gps(p.id) == null) return false;
        if (f.contains("Edited") && store.str("edit:" + p.id) == null && store.str("edited:" + p.id) == null) return false;
        boolean anyCam = false, camOk = false;
        for (String k : f) if (k.startsWith("cam:")) { anyCam = true; camOk |= k.substring(4).equals(p.cam); }
        return !anyCam || camOk;
    }

    // ---------------------------------------------------------------- shoots

    private static final long SHOOT_GAP = 2 * 3600 * 1000L;

    /** Rows of the contact sheet: a shoot heading, or up to "columns" frames. */
    private static final class Row {
        Shoot head;
        int from, to; // frames shown[from..to)
    }

    static final class Shoot {
        String key;
        long start, end;
        int count;
        String cam;
        double lat, lon;
        boolean hasPlace;
        int from, to;
    }

    private final List<Row> rows = new ArrayList<Row>();

    private String shootTitle(Shoot s) { return store.str("shoot:" + s.key); }

    /** Splits the sheet into shoots (a new one after a two-hour break) and rows of frames. */
    private void buildRows() {
        rows.clear();
        int cols = Math.max(1, store.columns());
        boolean shoots = store.opt("shoots") && dateSort() && shown.size() > 0;
        int i = 0;
        while (i < shown.size()) {
            int j = i + 1;
            if (shoots) {
                while (j < shown.size() && Math.abs(last(shown.get(j - 1)) - first(shown.get(j))) <= SHOOT_GAP
                        && shown.get(j).cam.equals(shown.get(i).cam)) j++;
                Shoot sh = new Shoot();
                sh.from = i;
                sh.to = j;
                sh.cam = shown.get(i).cam;
                sh.start = Math.min(first(shown.get(i)), first(shown.get(j - 1)));
                sh.end = Math.max(last(shown.get(i)), last(shown.get(j - 1)));
                sh.key = sh.cam + ":" + (Math.min(first(shown.get(i)), first(shown.get(j - 1))) / 60000);
                double la = 0, lo = 0;
                int n = 0;
                for (int k = i; k < j; k++) {
                    List<Photo> st = stacks.get(shown.get(k).id);
                    sh.count += st != null ? st.size() : 1;
                    double[] g = store.gps(shown.get(k).id);
                    if (g != null) { la += g[0]; lo += g[1]; n++; }
                }
                if (n > 0) { sh.lat = la / n; sh.lon = lo / n; sh.hasPlace = true; }
                Row h = new Row();
                h.head = sh;
                rows.add(h);
            } else {
                j = shown.size();
            }
            for (int k = i; k < j; k += cols) {
                Row r = new Row();
                r.from = k;
                r.to = Math.min(j, k + cols);
                rows.add(r);
            }
            i = j;
        }
    }

    /** Earliest and latest time of a frame (a burst spans its shots). */
    private long first(Photo p) {
        List<Photo> st = stacks.get(p.id);
        long t = p.time;
        if (st != null) for (Photo q : st) t = Math.min(t, q.time);
        return t;
    }

    private long last(Photo p) {
        List<Photo> st = stacks.get(p.id);
        long t = p.time;
        if (st != null) for (Photo q : st) t = Math.max(t, q.time);
        return t;
    }

    /** Tap on a shoot heading: select the whole shoot (or clear it). */
    private void toggleShoot(Shoot sh) {
        boolean allIn = true;
        List<String> ids = new ArrayList<String>();
        for (int k = sh.from; k < sh.to && k < shown.size(); k++) {
            List<Photo> st = stacks.get(shown.get(k).id);
            if (st != null) for (Photo q : st) ids.add(q.id); else ids.add(shown.get(k).id);
        }
        for (String id : ids) allIn &= selected.contains(id);
        for (String id : ids) if (allIn) selected.remove(id); else selected.add(id);
        refreshGrid();
    }

    private void shootMenu(final Shoot sh) {
        new Pages.ShootPage(this, sh).show();
    }

    /** The shots of a shoot (bursts opened up). */
    List<Photo> shootPhotos(Shoot sh) {
        List<Photo> out = new ArrayList<Photo>();
        for (int k = sh.from; k < sh.to && k < shown.size(); k++) {
            List<Photo> st = stacks.get(shown.get(k).id);
            if (st != null) out.addAll(st); else out.add(shown.get(k));
        }
        return out;
    }

    /** Editing several shots at once: from the selection bar or a shoot's page. */
    void editMany(final List<Photo> list) {
        if (list.isEmpty()) return;
        final EditParams clip = BatchEdit.clipboard(this);
        int edited = 0;
        for (Photo p : list) if (store.str("edit:" + p.id) != null) edited++;
        final int ed = edited;
        List<String> labels = new ArrayList<String>(), subs = new ArrayList<String>();
        final List<Runnable> acts = new ArrayList<Runnable>();
        labels.add("Auto edit each"); subs.add("Light and colour per shot, the way you usually edit");
        acts.add(new Runnable() { public void run() {
            toast("Editing " + list.size() + " shots");
            new Thread(new Runnable() { public void run() {
                final int n = BatchEdit.autoEach(MainActivity.this, list);
                ui.post(new Runnable() { public void run() { toast(n + " shots auto-edited. Save copies when you're happy"); refreshGrid(); } });
            } }).start();
        } });
        if (clip != null) {
            labels.add("Paste the copied edit"); subs.add("Light, colour, effects and look. Crops stay");
            acts.add(new Runnable() { public void run() { BatchEdit.applyLook(MainActivity.this, list, clip); toast("Pasted onto " + list.size() + " shots"); refreshGrid(); } });
        }
        labels.add("Apply a preset"); subs.add("A built-in one or your own");
        acts.add(new Runnable() { public void run() { presetMany(list); } });
        if (ed > 0) {
            labels.add("Save copies of " + ed + " edited"); subs.add("New JPGs in Pictures/AlphaLink/Edited");
            acts.add(new Runnable() { public void run() { saveMany(list); } });
            labels.add("Clear edits"); subs.add("Back to the originals in AlphaLink. Saved copies stay");
            acts.add(new Runnable() { public void run() { BatchEdit.clear(MainActivity.this, list); toast("Edits cleared"); refreshGrid(); } });
        }
        Page.choose(this, "Edit " + list.size() + (list.size() == 1 ? " shot" : " shots"), labels.toArray(new String[0]), subs.toArray(new String[0]), new Page.Pick() {
            public void picked(int w) { acts.get(w).run(); }
        });
    }

    private void presetMany(final List<Photo> list) {
        final List<String> names = new ArrayList<String>();
        final List<String> jsons = new ArrayList<String>();
        for (String[] b : Editor.BUILT_IN) { names.add(b[0]); jsons.add(b[1]); }
        try {
            org.json.JSONArray u = new org.json.JSONArray(store.str("presets") == null ? "[]" : store.str("presets"));
            for (int i = 0; i < u.length(); i++) { names.add(u.getJSONObject(i).getString("name")); jsons.add(u.getJSONObject(i).getString("params")); }
        } catch (Exception ignored) {}
        Page.choose(this, "Apply a preset", names.toArray(new String[0]), null, new Page.Pick() {
            public void picked(int w) {
                try {
                    BatchEdit.applyLook(MainActivity.this, list, EditParams.of(new JSONObject(jsons.get(w))));
                    toast(names.get(w) + " applied to " + list.size() + " shots");
                    refreshGrid();
                } catch (Exception ignored) {}
            }
        });
    }

    private void saveMany(final List<Photo> list) {
        toast("Saving copies. Keep AlphaLink open");
        new Thread(new Runnable() {
            public void run() {
                final int n = BatchEdit.saveAll(MainActivity.this, list, new BatchEdit.Progress() {
                    public void at(final int done, final int total, final String note) {
                        ui.post(new Runnable() { public void run() { setConn(Ui.MARKER, "Saving " + done + " of " + total + ": " + note); } });
                    }
                });
                ui.post(new Runnable() {
                    public void run() {
                        setConn(link.isUp() ? Ui.OK : Ui.SECONDARY, link.isUp() ? connectedText() : "Not connected");
                        Page.tell(MainActivity.this, n + (n == 1 ? " copy saved" : " copies saved"), "They're in Pictures/AlphaLink/Edited. The originals are unchanged.");
                    }
                });
            }
        }, "batch-save").start();
    }

    void selectShoot(Shoot sh) {
        toggleShoot(sh);
    }

    String shootDate(Shoot sh) {
        Cameras.Cam c = Cameras.get(store, sh.cam);
        long off = c == null ? 0 : c.offset;
        java.text.SimpleDateFormat day = new java.text.SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault());
        java.text.SimpleDateFormat hm = new java.text.SimpleDateFormat("HH:mm", Locale.getDefault());
        return day.format(new java.util.Date(sh.start)) + ", " + hm.format(new java.util.Date(sh.start)) + "–" + hm.format(new java.util.Date(sh.end));
    }

    String shootLabel(Shoot sh) {
        String t = shootTitle(sh);
        return t != null ? t : shootDate(sh);
    }

    private final Map<String, String> places = new HashMap<String, String>();
    private final Set<String> placeAsked = new HashSet<String>();

    /** Town for a shoot's place, looked up in the background once. */
    private String place(final Shoot sh) {
        if (!sh.hasPlace) return null;
        final String k = String.format(Locale.US, "%.2f,%.2f", sh.lat, sh.lon);
        if (places.containsKey(k)) return places.get(k);
        if (placeAsked.add(k))
            new Thread(new Runnable() {
                public void run() {
                    final String n = Geo.placeName(MainActivity.this, sh.lat, sh.lon);
                    if (n != null) ui.post(new Runnable() { public void run() { places.put(k, n); adapter.notifyDataSetChanged(); } });
                }
            }, "place").start();
        return null;
    }

    // ---------------------------------------------------------------- refresh

    void refreshGrid() {
        if (grid == null) return;
        shown.clear();
        boolean onlyNew = store.onlyNew();
        Set<String> f = filters();
        for (Photo p : all)
            if ((!onlyNew || !store.isPhotoImported(p) || selected.contains(p.id)) && passes(p, f))
                shown.add(p);
        sortShown();
        if (f.contains("Bursts")) {
            groupBursts();
            List<Photo> keep = new ArrayList<Photo>();
            for (Photo p : shown) if (stacks.containsKey(p.id)) keep.add(p);
            shown.clear();
            shown.addAll(keep);
        } else {
            groupBursts();
        }
        buildRows();
        buildSections();
        adapter.notifyDataSetChanged();
        sortChip.setText(store.sort() + "  ▾");
        filterChip.setText(f.isEmpty() ? "Filter" : "Filter " + f.size());
        filterChip.setTextColor(f.isEmpty() ? Ui.TEXT : Ui.MARKER);

        segAll.setBackground(onlyNew ? null : Ui.round(Ui.LINE, dp(20)));
        segAll.setTextColor(onlyNew ? Ui.SECONDARY : Ui.TEXT);
        segNew.setBackground(onlyNew ? Ui.round(Ui.LINE, dp(20)) : null);
        segNew.setTextColor(onlyNew ? Ui.TEXT : Ui.SECONDARY);
        formatChip.setText(store.format());

        boolean selecting = !selected.isEmpty();
        connRow.setVisibility(selecting ? View.GONE : View.VISIBLE);
        selRow.setVisibility(selecting ? View.VISIBLE : View.GONE);
        if (selecting) {
            title.setText(selected.size() + " selected");
            long bytes = 0;
            for (Photo p : all)
                if (selected.contains(p.id))
                    for (Importer.Job j : jobsFor(p, store.format())) bytes += j.size;
            sub.setText(mb(bytes) + " as " + store.format());
        } else if (link.isUp() && Hub.liveCam != null) {
            int live = 0;
            for (Photo p : all) if (thumbs.live(p)) live++;
            int notOnPhone = newOnCamera();
            title.setText(live + (live == 1 ? " shot on " : " shots on ") + cameraLabel());
            sub.setText(live == 0 ? "The card is empty" : notOnPhone == 0 ? "All on your phone" : notOnPhone + " not on your phone yet");
        } else if (all.isEmpty()) {
            title.setText(store.ssid() == null ? "AlphaLink" : cameraLabel());
            sub.setText(store.ssid() == null ? "Tap your phone on the camera's N mark" : "Open AlphaLink on the camera, then tap Connect");
        } else if (!all.isEmpty()) {
            title.setText("Library");
            int onPhone = 0;
            for (Photo p : all) if (store.anyImported(p)) onPhone++;
            sub.setText(all.size() + " shots, " + onPhone + " on this phone. Connect to get the rest");
        }
        if (!link.isUp() && pollFails == 0 && userDisconnected) setConn(Ui.SECONDARY, "Not connected");
        updateDock();
    }

    private void updateDock() {
        if (primaryBtn == null) return;
        int queued = importer.queued();
        if (!selected.isEmpty()) {
            primaryBtn.setText("Get " + selected.size());
            Ui.setPrimaryEnabled(primaryBtn, true);
        } else if (queued > 0) {
            primaryBtn.setText(sheet.dockLabel());
            Ui.setPrimaryEnabled(primaryBtn, true);
        } else if (!link.isUp()) {
            primaryBtn.setText(store.ssid() == null ? "Set up a camera" : "Connect to " + cameraLabel());
            Ui.setPrimaryEnabled(primaryBtn, true);
        } else {
            int n = newOnCamera();
            primaryBtn.setText(n > 0 ? "Get " + n + " new" : everListed ? "All on your phone" : "Get");
            Ui.setPrimaryEnabled(primaryBtn, n > 0);
        }
    }

    private final List<String> sectionLabels = new ArrayList<String>();
    private final List<Integer> sectionFirstRow = new ArrayList<Integer>();
    private int[] rowSection = new int[0];

    /** Labels for the fast scroller's bubble: month and year in date order, else first letter or size. */
    private void buildSections() {
        sectionLabels.clear();
        sectionFirstRow.clear();
        rowSection = new int[rows.size()];
        java.text.SimpleDateFormat month = new java.text.SimpleDateFormat("MMM yyyy", Locale.getDefault());
        String sort = store.sort();
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            int idx = r.head != null ? r.head.from : r.from;
            String label = "";
            if (idx < shown.size()) {
                Photo p = shown.get(idx);
                if (dateSort()) label = month.format(new java.util.Date(p.time));
                else if (sort.equals(Store.SORTS[3])) label = mb(p.jpg + p.raw);
                else label = p.base.length() > 4 ? p.base.substring(p.base.length() - 4, p.base.length() - 2) + "xx" : p.base;
            }
            if (sectionLabels.isEmpty() || !sectionLabels.get(sectionLabels.size() - 1).equals(label)) {
                sectionLabels.add(label);
                sectionFirstRow.add(i);
            }
            rowSection[i] = sectionLabels.size() - 1;
        }
    }

    private class Adapter extends BaseAdapter implements android.widget.SectionIndexer {
        public Object[] getSections() { return sectionLabels.toArray(); }
        public int getPositionForSection(int s) {
            if (sectionFirstRow.isEmpty()) return 0;
            return sectionFirstRow.get(Math.max(0, Math.min(s, sectionFirstRow.size() - 1)));
        }
        public int getSectionForPosition(int pos) {
            return pos >= 0 && pos < rowSection.length ? rowSection[pos] : 0;
        }
        public int getCount() { return rows.size(); }
        public Object getItem(int i) { return rows.get(i); }
        public long getItemId(int i) { return i; }
        public int getViewTypeCount() { return 2; }
        public int getItemViewType(int i) { return rows.get(i).head != null ? 0 : 1; }
        public boolean isEnabled(int i) { return false; } // cells and headings handle their own taps

        public View getView(int pos, View convert, ViewGroup parent) {
            Row r = rows.get(pos);
            return r.head != null ? heading(r.head, convert) : frames(r, convert);
        }
    }

    private View heading(final Shoot sh, View convert) {
        LinearLayout v = convert instanceof LinearLayout && "head".equals(convert.getTag()) ? (LinearLayout) convert : null;
        TextView t1, t2;
        if (v == null) {
            v = Ui.column(this);
            v.setTag("head");
            v.setPadding(dp(12), dp(18), dp(12), dp(8));
            t1 = Ui.text(this, 15, Ui.TEXT, true);
            t2 = Ui.text(this, 12.5f, Ui.SECONDARY, false);
            t2.setPadding(0, dp(3), 0, 0);
            v.addView(t1);
            v.addView(t2);
        } else {
            t1 = (TextView) v.getChildAt(0);
            t2 = (TextView) v.getChildAt(1);
        }
        String title = shootTitle(sh);
        String pl = place(sh);
        t1.setText(title != null ? title : pl != null ? pl : shootDate(sh));
        StringBuilder b = new StringBuilder();
        if (title != null || pl != null) b.append(shootDate(sh)).append(" · ");
        b.append(sh.count).append(sh.count == 1 ? " shot" : " shots");
        if (title != null && pl != null) b.append(" · ").append(pl);
        if (Cameras.all(store).size() > 1) {
            Cameras.Cam c = Cameras.get(store, sh.cam);
            if (c != null) b.append(" · ").append(c.label());
        }
        t2.setText(b.toString());
        v.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { toggleShoot(sh); } });
        v.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View x) { shootMenu(sh); return true; } });
        return v;
    }

    private View frames(Row r, View convert) {
        int cols = Math.max(1, store.columns());
        LinearLayout row = convert instanceof LinearLayout && "row".equals(convert.getTag()) && ((LinearLayout) convert).getChildCount() == cols
                ? (LinearLayout) convert : null;
        if (row == null) {
            row = Ui.row(this);
            row.setTag("row");
            row.setPadding(0, 0, 0, dp(3));
            for (int k = 0; k < cols; k++) {
                FrameCell c = new FrameCell(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
                if (k > 0) lp.leftMargin = dp(3);
                row.addView(c, lp);
            }
        }
        for (int k = 0; k < cols; k++) {
            FrameCell c = (FrameCell) row.getChildAt(k);
            int pos = r.from + k;
            if (pos >= r.to) {
                c.setVisibility(View.INVISIBLE);
                c.position = -1;
                continue;
            }
            c.setVisibility(View.VISIBLE);
            bindCell(c, pos);
        }
        return row;
    }

    private void bindCell(final FrameCell c, final int pos) {
        Photo p = shown.get(pos);
        c.position = pos;
        c.photo = p;
        thumbs.thumb(p, c.image, store.opt("bigThumbs"));
        boolean queued = importer.isPending(p.id + ".JPG") || importer.isPending(p.id + ".ARW");
        List<Photo> stack = stacks.get(p.id);
        String badge = p.badge();
        boolean sel = selected.contains(p.id), onPhone = store.isPhotoImported(p), live = thumbs.live(p);
        if (stack != null) { // a burst: count on the label, selected/on phone only when all of it is
            badge = stack.size() + " shots  " + badge;
            for (Photo q : stack) {
                sel &= selected.contains(q.id);
                onPhone &= store.isPhotoImported(q);
                queued |= importer.isPending(q.id + ".JPG") || importer.isPending(q.id + ".ARW");
            }
        }
        boolean away = !onPhone && !live && !store.anyImported(p);
        if (away) badge = "On camera";
        c.bind(p.id, badge, store.opt("badges") || stack != null || away, sel, onPhone, queued, store.flag(p.id), away);
        c.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { cellTapped(c.position); } });
        c.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { cellLongPressed(c.position); return true; } });
    }

    // ---------------------------------------------------------------- S Pen: hover preview

    private android.widget.PopupWindow hoverCard;
    private final Runnable hoverShow = new Runnable() { public void run() { showHoverCard(); } };
    private FrameCell hoverCell;

    /** The pen hovers over a frame: after a moment a bigger preview floats beside it. */
    void penHover(FrameCell c, boolean enter) {
        if (enter) {
            if (c == hoverCell) return;
            hidePenHover();
            hoverCell = c;
            ui.postDelayed(hoverShow, 450);
        } else if (c == hoverCell) {
            hidePenHover();
        }
    }

    void hidePenHover() {
        ui.removeCallbacks(hoverShow);
        hoverCell = null;
        if (hoverCard != null) { hoverCard.dismiss(); hoverCard = null; }
    }

    private void showHoverCard() {
        FrameCell c = hoverCell;
        if (c == null || c.photo == null || !c.isAttachedToWindow()) return;
        int side = Math.min(getResources().getDisplayMetrics().widthPixels * 7 / 10, dp(320));
        FrameLayout box = new FrameLayout(this);
        box.setBackground(Ui.round(Ui.SURFACE, dp(16)));
        box.setPadding(dp(6), dp(6), dp(6), dp(6));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        box.addView(iv, new FrameLayout.LayoutParams(side, side * 2 / 3));
        thumbs.preview(c.photo, iv, side);
        hoverCard = new android.widget.PopupWindow(box, Ui.WRAP, Ui.WRAP, false);
        hoverCard.setTouchable(false);
        int[] at = new int[2];
        c.getLocationOnScreen(at);
        int w = getResources().getDisplayMetrics().widthPixels;
        int x = Math.max(dp(8), Math.min(w - side - dp(20), at[0] + c.getWidth() / 2 - side / 2));
        int y = at[1] - side * 2 / 3 - dp(24);
        if (y < dp(60)) y = at[1] + c.getHeight() + dp(8);
        hoverCard.showAtLocation(grid, Gravity.NO_GRAVITY, x, y);
    }

    // ---------------------------------------------------------------- More

    private void showMore() {
        new Pages.More(this).show();
    }

    /** The connection line's details, for the More page. */
    String connectedLine() {
        String t = connectedText();
        return t.startsWith("Connected, ") ? t.substring(11) : t.equals("Connected") ? "Battery and card not reported" : t;
    }

    void connectAgain() {
        attempts = 0;
        connect();
    }

    void getPicks() {
        int n = 0;
        for (Photo p : all) if (thumbs.live(p) && store.flag(p.id) == 1 && !store.isPhotoImported(p)) n += enqueue(p);
        if (n == 0) toast("The picks are already on your phone");
    }

    void deleteRejects() {
        selected.clear();
        for (Photo p : all) if (thumbs.live(p) && store.flag(p.id) == -1) selected.add(p.id);
        confirmDelete();
    }

    void cameraRenamed() {
        if (link.isUp()) setConn(Ui.OK, connectedText());
    }

    void switchTo(String id) {
        link.disconnect();
        store.setStr("camera", id);
        attempts = 0;
        connect();
    }

    void useWifi(String ssid, String pw) {
        store.setCamera(ssid, pw);
        attempts = 0;
        connect();
    }

    void toggleTrack() {
        if (TrackService.running()) {
            TrackService.stop(this);
            toast("Stopped recording location");
            return;
        }
        if (!Geo.allowed(this)) {
            requestPermissions(new String[] { "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION" }, 2);
            toast("Allow location first, then start it again");
            return;
        }
        TrackService.start(this);
        toast("Recording location for 6 hours. Shots you take now get their place when you import them");
    }

    /** Closes AlphaLink on the camera (its Wi-Fi goes off) and lets the phone go back to its own network. */
    void disconnectCamera() {
        userDisconnected = true;
        stopPolling();
        new Thread(new Runnable() {
            public void run() {
                try { link.get("/api/stop", 3000); } catch (Exception ignored) {}
                ui.post(new Runnable() {
                    public void run() {
                        link.disconnect();
                        Hub.liveCam = null;
                        setConn(Ui.SECONDARY, "Not connected");
                        refreshGrid();
                    }
                });
            }
        }, "disconnect").start();
    }

    // ---------------------------------------------------------------- cameras

    void showCameras() {
        new Pages.CamerasPage(this).show();
    }

    void forgetCamera(String id) {
        if (id.equals(Hub.liveCam)) disconnectCamera();
        store.forgetCamera(id);
        Library.forget(id);
        Cameras.remove(store, id);
        all = new ArrayList<Photo>(Library.loadAll(store));
        selected.clear();
        refreshGrid();
        if (store.ssid() == null && all.isEmpty()) showStart();
    }

    // ---------------------------------------------------------------- updates

    private Updates.Release release;

    /** Looks for a newer AlphaLink on GitHub (once a day, or now when asked). */
    void checkForUpdates(final boolean asked) {
        if (!asked && (!store.opt("autoUpdate") || !Updates.due(store))) return;
        if (asked) toast("Checking for updates");
        new Thread(new Runnable() {
            public void run() {
                final Updates.Release r = Updates.latest(MainActivity.this);
                if (r != null && r.cameraUrl != null) {
                    java.io.File have = Updates.cameraApk(MainActivity.this);
                    String keptFor = store.str("update.cameraApk");
                    if (have == null || !r.version.equals(keptFor)) { // keep it here: the camera has no internet
                        try { Updates.download(MainActivity.this, r.cameraUrl, "AlphaLink-camera.apk"); store.setStr("update.cameraApk", r.version); } catch (Exception ignored) {}
                    }
                }
                ui.post(new Runnable() {
                    public void run() {
                        release = r;
                        if (r == null) { if (asked) toast("Couldn't reach GitHub. Check the internet connection"); return; }
                        boolean newer = r.phoneUrl != null && Updates.compare(r.version, Updates.installedVersion(MainActivity.this)) > 0;
                        if (newer) offerPhoneUpdate(r);
                        else if (asked) toast("AlphaLink " + Updates.installedVersion(MainActivity.this) + " is the latest");
                        offerCameraUpdate();
                    }
                });
            }
        }, "updates").start();
    }

    private void offerPhoneUpdate(final Updates.Release r) {
        String notes = r.notes == null ? "" : r.notes.replaceAll("(?s)<[^>]*>", "").replaceAll("[#*`|]", "").trim();
        if (notes.length() > 700) notes = notes.substring(0, 700) + "…";
        Page.ask(this, "AlphaLink " + r.version + " is available", notes, "Update", false,
                new Runnable() { public void run() { installPhone(r); } }, "Later", null);
    }

    private void installPhone(final Updates.Release r) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            toast("Allow AlphaLink to install updates, then tap Update again");
            startActivity(new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES", Uri.parse("package:" + getPackageName())));
            return;
        }
        toast("Downloading AlphaLink " + r.version);
        new Thread(new Runnable() {
            public void run() {
                try {
                    java.io.File apk = Updates.download(MainActivity.this, r.phoneUrl, "AlphaLink-phone.apk");
                    Updates.install(MainActivity.this, apk);
                } catch (final Exception e) {
                    ui.post(new Runnable() { public void run() { toast("Update failed: " + e.getMessage()); } });
                }
            }
        }, "install").start();
    }

    private void installResult(Intent i) {
        int status = i.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -999);
        if (status == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) startActivity(confirm);
        } else if (status != android.content.pm.PackageInstaller.STATUS_SUCCESS) {
            String m = i.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE);
            toast("Update not installed" + (m != null ? ": " + m : ""));
        }
    }

    private boolean cameraOffered;

    /** Once per connection: the camera runs an older AlphaLink than the one kept on the phone. */
    void offerCameraUpdate() {
        if (cameraOffered || !link.isUp() || Hub.liveCam == null) return;
        String kept = store.str("update.cameraApk");
        if (kept == null || Updates.cameraApk(this) == null) return;
        String cam = cameraVersion != null ? cameraVersion : "3.2";
        if (Updates.compare(kept, cam) <= 0) return;
        cameraOffered = true;
        Page.ask(this, "Update AlphaLink on " + cameraLabel() + "?",
                "The camera has " + cam + ", and " + kept + " is ready on this phone. It's sent over the camera's Wi-Fi.",
                "Update camera", false, new Runnable() { public void run() { updateCamera(false); } }, "Later", null);
    }

    void updateCamera(final boolean asked) {
        final java.io.File apk = Updates.cameraApk(this);
        if (apk == null) {
            toast("No camera update on this phone yet. Connect the phone to the internet and check for updates");
            if (asked) checkForUpdates(true);
            return;
        }
        toast("Sending the update to the camera");
        new Thread(new Runnable() {
            public void run() {
                final String m = Updates.pushToCamera(link, apk);
                ui.post(new Runnable() {
                    public void run() {
                        Page.tell(MainActivity.this, "Camera update", m);
                    }
                });
            }
        }, "camera-update").start();
    }

    // ---------------------------------------------------------------- snackbar, dialogs

    private void showSnack(String s) {
        snackText.setText(s);
        snack.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideSnackRunnable);
        ui.postDelayed(hideSnackRunnable, 6000);
    }

    private final Runnable hideSnackRunnable = new Runnable() {
        public void run() { hideSnack(); }
    };

    private void hideSnack() {
        snack.setVisibility(View.GONE);
    }

    interface Picked { void picked(Uri u, String name); }

    private Picked picked;

    /** Lets you choose a file (a look to import). */
    void pickFile(Picked p) {
        picked = p;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try { startActivityForResult(i, 41); } catch (Exception e) { toast("No file picker on this phone"); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != 41 || res != RESULT_OK || data == null || data.getData() == null || picked == null) return;
        Uri u = data.getData();
        String name = null;
        try {
            android.database.Cursor c = getContentResolver().query(u, new String[] { "_display_name" }, null, null, null);
            if (c != null) { if (c.moveToFirst()) name = c.getString(0); c.close(); }
        } catch (Exception ignored) {}
        picked.picked(u, name == null ? u.getLastPathSegment() : name);
    }

    void askCredentials() {
        new Pages.Wifi(this).show();
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    static String mb(long bytes) {
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    // ---------------------------------------------------------------- first-run illustration

    /** Camera body with its N mark and a phone outline held against it, in marker yellow. */
    private static class TapIllustration extends View {
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

        TapIllustration(Context c) {
            super(c);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setColor(Ui.MARKER);
            stroke.setStrokeWidth(Ui.dp(c, 2.5f));
            text.setColor(0xFF8D9298);
            text.setTypeface(Ui.MEDIUM);
            text.setTextSize(Ui.dp(c, 13));
        }

        @Override
        protected void onDraw(Canvas c) {
            float s = Math.min(getWidth() / 300f, getHeight() / 220f);
            c.save();
            c.translate((getWidth() - 300 * s) / 2f, (getHeight() - 220 * s) / 2f);
            c.scale(s, s);
            body.setColor(0xFF26282B);
            c.drawRoundRect(new RectF(40, 70, 210, 174), 10, 10, body);
            c.drawRoundRect(new RectF(60, 56, 100, 72), 3, 3, body);
            body.setColor(0xFF3A3D41);
            c.drawRoundRect(new RectF(58, 88, 162, 156), 3, 3, body);
            c.drawCircle(186, 122, 12, body);
            text.setTextSize(13);
            c.drawText("N", 190, 104, text);
            c.rotate(-14, 225, 80);
            stroke.setStrokeWidth(3);
            c.drawRoundRect(new RectF(190, 10, 266, 160), 14, 14, stroke);
            stroke.setPathEffect(new android.graphics.DashPathEffect(new float[] { 3, 3 }, 0));
            stroke.setStrokeWidth(2);
            c.drawCircle(228, 92, 9, stroke);
            stroke.setPathEffect(null);
            c.restore();
        }
    }
}
