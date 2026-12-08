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
import android.provider.MediaStore;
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
    /** The Camera on USB page while it is open. */
    UsbPage usbPage;
    final Handler ui = new Handler();

    // screens
    private FrameLayout host;
    private View joining, error, gallery, firstCard;
    private TextView joiningSub;
    private TextView errorTitle, errorSub;
    private LinearLayout errorChecks;

    // gallery parts
    private TextView title, sub, pillText, selCount, chipAll, chipNew, chipPicks, chipEdited, filterBtn;
    private Ui.Dot connDot;
    private LinearLayout topBar, pill, selRow, dock, selBar, selGet;
    private android.widget.EditText searchBox;
    private LinearLayout head, searchRow;
    private View topBtn;
    private boolean headHidden;
    private String query = "";
    private SheetList grid;
    private TextView formatChip, primaryBtn;
    /** The pill's colour and the full status line behind it (the camera sheet shows it). */
    private int connColor = Ui.SECONDARY;
    private String connFull = "Not connected";
    /** The most common file label on screen; only the others get one. */
    private String commonBadge;
    /** Reading the card after connecting; and "Connect and get" asked to get the new shots once listed. */
    private boolean reading, getAfterConnect;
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

    // collections
    private LinearLayout colChips, colStrip;
    private View colScroll;
    private TextView colStripText;
    private Ui.Switch colSwitch;

    // ---------------------------------------------------------------- lifecycle

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // in the background, or the phone short of memory: the AI models go (they reload when needed)
        if (level >= 10 /* TRIM_MEMORY_RUNNING_LOW */) Ai.releaseLater();
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Hub.init(this);
        store = Hub.store;
        Ai.afterCrash(this);
        Ui.init(Ui.wantsLight(this, store.str("theme")));
        setTheme(Ui.light ? android.R.style.Theme_DeviceDefault_Light_NoActionBar : android.R.style.Theme_DeviceDefault_NoActionBar);
        link = Hub.link;
        thumbs = Hub.thumbs;
        importer = Hub.importer;
        Hub.listen(this);
        BackgroundService.apply(this);
        UpscaleService.library = new java.lang.ref.WeakReference<MainActivity>(this);
        buildUi();
        Ui.bars(getWindow(), Ui.light);
        listenUsb();
        Hub.usbCardChanged = new Runnable() { public void run() { ui.removeCallbacks(usbRereadSoon); ui.postDelayed(usbRereadSoon, 1500); } };
        store.cameraId(); // registers a camera set up before 4.0
        all = Library.loadAll(store);
        everListed = !all.isEmpty();
        new Thread(new Runnable() {
            public void run() {
                if (PhoneShots.fillTypes(MainActivity.this))
                    ui.post(new Runnable() { public void run() { all = new ArrayList<Photo>(Library.loadAll(store)); refreshGrid(); } });
            }
        }, "phone-types").start();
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

        endIfStale();
        if (!handleNfc(getIntent())) {
            showGallery(); // the library is home; connecting is a state of it
            if (link.isLan() || link.isUp()) onLinkUp(); // background mode already found the camera, or a new theme rebuilt the screen
            else if (offline()) setConn(Ui.SECONDARY, "Working offline");
            else if (store.ssid() != null && store.opt("autoConnect") && !store.opt("background")) { quiet = true; connect(); }
            refreshGrid();
        }
        if (reopenSettings) { // the theme changed in Settings: back where you were
            reopenSettings = false;
            SettingsScreen st = new SettingsScreen(this);
            st.show();
            new SettingsScreen.Topic(this, "Gallery", st).show();
        }
    }

    private static boolean reopenSettings;

    /** A new theme: the screen is built again in the new colours, the camera link stays up. */
    void themeChanged() {
        reopenSettings = true;
        recreate();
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
        UpscaleService.resume(this); // copies still to be made larger
        if (store.opt("location")) Geo.start(this, store.opt("batterySaver"));
        NfcAdapter nfc = NfcAdapter.getDefaultAdapter(this);
        if (nfc != null) {
            PendingIntent pi = PendingIntent.getActivity(this, 0,
                    new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    0x02000000 /* FLAG_MUTABLE: NFC fills in the tag */);
            nfc.enableForegroundDispatch(this, pi, null, null);
        }
        endIfStale();
        usbCheck();
        ui.postDelayed(new Runnable() { public void run() { if (visible) { Culling.auto(MainActivity.this, all, stacks.values()); Similar.scan(MainActivity.this, all); } } }, 4000);
        if (store.opt("background")) bgTicker.run();
        // back in the app and not connected: connect by itself, no tap needed
        if (!usbHold() && !userDisconnected && !offline() && !store.opt("background") && store.ssid() != null && store.opt("autoConnect") && !link.isUp() && !link.joining() && !link.isLan()) {
            quiet = true;
            connect();
        }
        refreshGrid();
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        ui.removeCallbacks(bgTicker);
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
        if (android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(intent.getAction())) { usbCheck(); return; }
        handleNfc(intent);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopPolling();
        Hub.unlisten(this);
        try { unregisterReceiver(usbReceiver); } catch (Throwable ignored) {}
        // the importer and a background-mode link live on for the background service
        if (!link.isLan() && !isChangingConfigurations()) link.disconnect();
    }

    @Override
    public void onBackPressed() { // Android 12 and 13-15 without predictive back
        if (!backInApp()) super.onBackPressed();
    }

    /** Back closes what's open here first: the selection, then the transfer panel. */
    private boolean backInApp() {
        if (searchOpen()) {
            closeSearch();
            return true;
        }
        if (!selected.isEmpty()) {
            selected.clear();
            refreshGrid();
            return true;
        }
        if (sheet != null && sheet.isShown()) {
            sheet.userHide();
            return true;
        }
        return false;
    }

    // From Android 16, apps on a new target get predictive back and onBackPressed is no longer
    // called: a back callback takes back while there's something to close. API 33 is reached by
    // reflection (the build compiles against an older android.jar).
    private Object backCallback;

    void syncBack() {
        boolean want = !selected.isEmpty() || (sheet != null && sheet.isShown()) || searchOpen();
        if (android.os.Build.VERSION.SDK_INT < 33 || want == (backCallback != null)) return;
        try {
            Class<?> ci = Class.forName("android.window.OnBackInvokedCallback");
            Class<?> di = Class.forName("android.window.OnBackInvokedDispatcher");
            Object d = Activity.class.getMethod("getOnBackInvokedDispatcher").invoke(this);
            if (want) {
                Object cb = java.lang.reflect.Proxy.newProxyInstance(ci.getClassLoader(), new Class<?>[] { ci },
                        new java.lang.reflect.InvocationHandler() {
                            public Object invoke(Object proxy, java.lang.reflect.Method m, Object[] args) {
                                String n = m.getName();
                                if (n.equals("onBackInvoked")) { backInApp(); syncBack(); return null; }
                                if (n.equals("equals")) return proxy == args[0];
                                if (n.equals("hashCode")) return System.identityHashCode(proxy);
                                if (n.equals("toString")) return "AlphaLink back";
                                return null;
                            }
                        });
                di.getMethod("registerOnBackInvokedCallback", int.class, ci).invoke(d, 0, cb);
                backCallback = cb;
            } else {
                di.getMethod("unregisterOnBackInvokedCallback", ci).invoke(d, backCallback);
                backCallback = null;
            }
        } catch (Throwable t) {
            android.util.Log.w("AlphaLink", "back callback", t);
        }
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
                        if (c != null) store.setCamera(c.ssid, c.password);
                        toast(c != null ? "Read the camera's tag. Joining " + c.ssid : "Tag touched, but its Wi-Fi details didn't read. Trying the saved ones");
                        attempts = 0; // a tap means the camera is right here: start again from the first try
                        if (store.ssid() != null) {
                            userDisconnected = false;
                            joinUntil = System.currentTimeMillis() + JOIN_WINDOW_MS; // the camera needs a few seconds to open its Wi-Fi
                            connect();
                        } else {
                            showGallery();
                            toast("Couldn't read the camera's Wi-Fi from the tag. Enter it instead.");
                        }
                    }
                });
            }
        }).start();
        return true;
    }

    // ---------------------------------------------------------------- connection

    // ---------------------------------------------------------------- working offline

    /** Working on the phone only: AlphaLink doesn't try to connect until you tap Connect. */
    boolean offline() {
        return "1".equals(store.str("offline"));
    }

    /** Stops joining and retrying, and stays that way (also next time the app opens) until Connect. */
    void goOffline() {
        store.setStr("offline", "1");
        userDisconnected = true;
        joinUntil = 0;
        quiet = true;
        stopPolling();
        if (link.isUp() || link.joining()) link.disconnect();
        show(gallery);
        setConn(Ui.SECONDARY, "Working offline");
        refreshGrid();
        toast("Working offline. Tap Connect when you want the camera");
    }

    void connect() {
        if (usbHold()) { // the camera is on the cable: no Wi-Fi to join
            if (Hub.usb != null) setConn(Ui.OK, usbText(Hub.usb));
            if (!quiet) toast("The camera is on the USB cable. Unplug it to use Wi-Fi");
            return;
        }
        if (store.ssid() == null || store.password() == null) {
            askCredentials();
            return;
        }
        if (quiet && offline()) return; // only a tap (or the camera's tag) connects while working offline
        store.setStr("offline", null);
        userDisconnected = false;
        if (store.opt("background")) { // back to the camera's own Wi-Fi: Send as you shoot ends
            store.setOpt("background", false);
            BackgroundService.apply(this);
            boolean hadHotspot = Hotspot.on();
            Hotspot.stop();
            handingOver = false;
            Hub.bgFound = false;
            if (hadHotspot) { // Wi-Fi needs a moment to close the hotspot before it can join the camera
                setConn(Ui.MARKER, "Closing the phone's hotspot, then joining " + cameraLabel());
                ui.postDelayed(new Runnable() { public void run() { if (!userDisconnected && !link.isUp()) connect(); } }, 2000);
                return;
            }
        }
        android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wm != null && !wm.isWifiEnabled()) { // apps can't switch it on: ask, with Android's Wi-Fi panel
            joinUntil = 0;
            setConn(Ui.ALERT, "Wi-Fi is off on this phone. Turn it on: the camera connects over Wi-Fi (your home network doesn't matter)");
            if (!quiet) { // asked for: show the switch; opening the app quietly only says so
                toast("Turn on Wi-Fi, then tap Connect");
                try { startActivity(new Intent("android.settings.panel.action.WIFI")); } catch (Exception ignored) {}
            }
            return;
        }
        boolean prefix = attempts % 2 == 1; // every other try: accept any DIRECT-... network
        attempts++;
        joiningSub.setText(prefix ? "Any DIRECT- camera network" : store.ssid());
        joiningTitle.setText("Joining " + cameraLabel());
        if (!quiet && !link.isUp() && !everListed && error.getVisibility() != View.VISIBLE)
            show(joining);
        long left = (joinUntil - System.currentTimeMillis()) / 1000;
        setConn(Ui.MARKER, "Joining " + cameraLabel() + (attempts > 1 ? ", try " + attempts : "")
                + (left > 0 ? ". Keeps trying for " + left + " s" : "") + (lastLinkError != null ? ". Last try: " + lastLinkError : ""));
        link.connect(store.ssid(), store.password(), prefix, this);
    }

    public void onLinkUp() {
        quiet = false;
        attempts = 0;
        joinUntil = 0;
        lastLinkError = null;
        pollFails = 0;
        importer.linkChanged();
        setConn(Ui.OK, connectedText());
        ui.removeCallbacks(linkTicker);
        ui.postDelayed(linkTicker, 4000);
        if (store.opt("screenOn"))
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        reading = !listedThisLink;
        showGallery();
        refreshGrid();
        startPolling();
    }

    // camera status from /api/info: card space and battery (when the camera reports it)
    private volatile long cardFree = -1;
    private volatile int cameraBattery = -1;

    private volatile String cameraVersion;
    private boolean warnedLow, warnedCritical;

    private volatile long cardGen = -1;

    private void readStatus(String json) {
        try {
            JSONObject o = new JSONObject(json);
            cardFree = o.optLong("cardFree", -1);
            cameraBattery = o.optInt("battery", -1);
            if (o.has("versionName")) cameraVersion = o.optString("versionName");
            String pr = o.optString("problem", null); // an error the camera's AlphaLink caught and survived
            if (pr != null && pr.length() > 0) {
                String at = String.valueOf(o.optLong("problemAt"));
                if (!at.equals(store.str("camProblemAt"))) {
                    store.setStr("camProblemAt", at);
                    store.setStr("camProblem", pr);
                    android.util.Log.w("AlphaLink", "Camera caught an error: " + pr);
                }
            }
            long g = o.optLong("gen", -1); // the card changed (shot taken or deleted on the camera): list it again
            if (g >= 0) { if (cardGen >= 0 && g != cardGen) listedThisLink = false; cardGen = g; }
            reportCameraUpdate(o.optJSONObject("update"));
        } catch (Exception ignored) {}
        batteryNow(cameraBattery);
    }

    /** The camera's battery (Wi-Fi or USB): one file at a time under 20%, a stop under 10%. */
    private void batteryNow(int pct) {
        cameraBattery = pct;
        Hub.cameraBattery = pct;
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
            if (o.has("clock")) { // the clock written into photos (Sony's own, not Android's)
                clockOff = System.currentTimeMillis() - o.optLong("clock");
                clockTz = o.optInt("clockTz", 0);
                clockSettable = o.optBoolean("clockSet", false);
            } else clockOff = Long.MIN_VALUE;
            long offset = camNow > 0 ? System.currentTimeMillis() - camNow : cur.offset;
            cur = Cameras.identify(store, cur, o.optString("id", null), o.optString("model", null),
                    o.has("versionName") ? o.optString("versionName") : null, offset);
            return cur.id;
        } catch (Exception e) {
            return store.cameraId();
        }
    }

    // ---------------------------------------------------------------- camera clock

    /** Phone time minus the camera's clock in ms (Long.MIN_VALUE: unknown), its UTC offset in minutes. */
    private volatile long clockOff = Long.MIN_VALUE;
    private volatile int clockTz;
    private volatile boolean clockSettable, clockAsked;

    /** True when the camera's clock is more than two minutes from the phone's (e.g. reset after the battery came out). */
    boolean clockWrong() {
        return clockOff != Long.MIN_VALUE && Math.abs(clockOff) > 120000;
    }

    private String cameraClockText() {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.getDefault());
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new java.util.Date(System.currentTimeMillis() - clockOff + clockTz * 60000L));
    }

    private static String howFar(long ms) {
        long m = Math.abs(ms) / 60000;
        if (m >= 60L * 24 * 365) return (m / (60L * 24 * 365)) + (m / (60L * 24 * 365) == 1 ? " year" : " years");
        if (m >= 60L * 24 * 2) return (m / (60L * 24)) + " days";
        if (m >= 60) return (m / 60) + " h " + (m % 60) + " min";
        return m + " min";
    }

    /** Once per connection: the camera's clock is off, so ask to set it from the phone. */
    private void checkClock() {
        if (clockAsked || !clockWrong() || !link.isUp()) return;
        clockAsked = true;
        Page.ask(this, "The camera's clock is wrong",
                "It says " + cameraClockText() + ", " + howFar(clockOff) + " off. New photos get that date. Set it to this phone's time?",
                "Set it", false, new Runnable() { public void run() { setCameraClock(); } }, "Not now", null);
    }

    /** Sets the camera's clock (and time zone) to the phone's. */
    void setCameraClock() {
        toast("Setting the camera's clock");
        new Thread(new Runnable() {
            public void run() {
                String msg = null, why = null;
                try {
                    long now = System.currentTimeMillis();
                    java.util.TimeZone zone = java.util.TimeZone.getDefault();
                    int tz = zone.getOffset(now) / 60000, raw = zone.getRawOffset() / 60000; // zone and summer time, as the camera keeps them
                    JSONObject r = new JSONObject(new String(link.get("/api/clock?utc=" + now + "&tz=" + tz + "&raw=" + raw + "&dst=" + (tz - raw), 15000), "UTF-8"));
                    if (r.optBoolean("ok")) {
                        clockOff = System.currentTimeMillis() - r.optLong("clock", now);
                        clockTz = r.optInt("clockTz", tz);
                        msg = "Camera clock set: " + cameraClockText();
                    } else {
                        why = r.optString("why", "The camera didn't take the new time");
                        android.util.Log.w("AlphaLink", "camera clock: " + r);
                        StringBuilder d = new StringBuilder(); // what the camera tried, for a screenshot
                        if (r.has("diag")) d.append(r.optString("diag").trim());
                        if (r.has("methods")) d.append(d.length() > 0 ? "\n" : "").append("TimeUtil: ").append(r.optJSONArray("methods").join(", ").replace("\"", ""));
                        if (d.length() > 0) why += ".\n\nWhat the camera did:\n" + (d.length() > 1200 ? d.substring(0, 1200) + "…" : d);
                    }
                } catch (Exception e) {
                    why = e.getMessage() != null && e.getMessage().contains("404")
                            ? "AlphaLink on the camera is too old for this. Update it from the camera menu first" : "Couldn't reach the camera";
                }
                final String m = msg, w = why;
                ui.post(new Runnable() {
                    public void run() {
                        if (m != null) toast(m);
                        else if (cameraVersion != null && Updates.compare("5.37", cameraVersion) > 0) { // the camera's app can't do it yet
                            Page.ask(MainActivity.this, "Update AlphaLink on the camera first",
                                    "The camera has AlphaLink " + cameraVersion + ". Setting its clock needs 5.37 or later. Update it, then set the clock again.",
                                    "Update camera", false, new Runnable() { public void run() { updateCamera(true); } }, "Later", null);
                        } else {
                            int k = w.indexOf("\n\nWhat the camera did:");
                            String head = k < 0 ? w + "." : w.substring(0, k), tail = k < 0 ? "" : w.substring(k);
                            Page.tell(MainActivity.this, "Camera clock not set", head + "\n\nOn the camera: MENU > Setup (toolbox) > Date/Time Setup." + tail);
                        }
                    }
                });
            }
        }, "clock").start();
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
        reading = false;
        Hub.cameraBattery = -1;
        ui.removeCallbacks(linkTicker);
        refreshGrid();
        stopPolling();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (userDisconnected || store.opt("background"))
            return;
        lastLinkError = reason;
        if (System.currentTimeMillis() < joinUntil && store.ssid() != null) { // just tapped or asked: keep at it
            setConn(Ui.MARKER, "Joining " + cameraLabel() + ", trying again" + (reason != null ? ". Last try: " + reason : ""));
            ui.postDelayed(new Runnable() {
                public void run() {
                    if (!userDisconnected && !link.isUp() && !link.joining()) connect();
                }
            }, 1500);
            return;
        }
        if (attempts >= 6 && (everListed || quiet)) { // not around: keep looking, slowly, while the app is open
            setConn(Ui.SECONDARY, cameraLabel() + " not found. Looking again; open AlphaLink on the camera");
            refreshGrid();
            if (store.opt("autoReconnect") && store.ssid() != null)
                ui.postDelayed(new Runnable() {
                    public void run() {
                        if (visible && !userDisconnected && !link.isUp() && !link.joining()) { quiet = true; connect(); }
                    }
                }, 20000);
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
        cardGen = -1;
        poller = new Thread(new Runnable() {
            public void run() {
                while (polling) {
                    try {
                        if (!listedThisLink) {
                            String info = new String(link.get("/api/info", 8000), "UTF-8");
                            final String cam = identify(info);
                            readStatus(info);
                            byte[] b = link.get("/api/photos", 20000);
                            Library.saveList(cam, b); // keeps shots on the phone that the card no longer has
                            final List<Photo> list = Library.loadList(cam);
                            Hub.liveCam = cam;
                            listedThisLink = true;
                            ui.post(new Runnable() {
                                public void run() {
                                    if (polling) { onPhotos(list); checkClock(); }
                                }
                            });
                        } else if (!visible && importer.queued() == 0 && !importer.busy()) {
                            // out of sight with nothing moving: no heartbeat, so the camera's idle
                            // close and power-off still work; it picks up again when AlphaLink is back
                            Thread.sleep(2000);
                            continue;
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
        merged.addAll(Library.loadList(PhoneShots.CAM));
        all = merged;
        List<Photo> onCard = new ArrayList<Photo>();
        for (Photo p : list) if (!p.gone) onCard.add(p);
        list = onCard;
        Collections.noteShots(store, list);
        Cameras.Cam c = Cameras.get(store, cam);
        if (c != null) { c.shots = list.size(); Cameras.put(store, c); }
        if (c != null && !c.setup && !setupShown) { // first time this camera connects: name it, set the usual things
            setupShown = true;
            new Pages.Setup(this, c.id).show();
        }
        everListed = true;
        reading = false;
        if (getAfterConnect) {
            getAfterConnect = false;
            for (Photo p : list) if (!store.isPhotoImported(p)) enqueue(p);
        } else if (store.auto()) catchUp(list);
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
        int n = 0, shots = 0;
        for (Photo p : later) { int k = enqueue(p); n += k; if (k > 0) shots++; }
        if (n > 0) toast("Getting " + shots + (shots == 1 ? " new shot" : " new shots"));
    }

    // ---------------------------------------------------------------- importing

    /** Files the chosen format asks for. RAW falls back to JPG when there is no ARW, and vice versa. */
    /** Deletes the selected shots (JPG and RAW) from the camera's card, after a confirmation. */
    private void confirmDelete() {
        List<Photo> picked = new ArrayList<Photo>();
        for (Photo p : all) if (selected.contains(p.id)) picked.add(p);
        confirmDelete(picked, null);
    }

    /** Deletes shots (JPG and RAW) from the camera's card after asking; after runs once they're gone. */
    /**
     * Delete: from the camera's card, from this phone, or both, depending on where the shots are.
     * after runs once the shots have left the library (or the camera, for the viewer).
     */
    void confirmDelete(List<Photo> shots, final Runnable after) {
        final List<Photo> onCam = new ArrayList<Photo>(), onPhone = new ArrayList<Photo>();
        int phonePics = 0;
        for (Photo p : shots) {
            if (thumbs.live(p)) onCam.add(p);
            if (store.anyImported(p)) onPhone.add(p);
            if (PhoneShots.is(p)) phonePics++;
        }
        final Sheet s = new Sheet(this);
        int n = shots.size();
        s.title("Delete " + n + (n == 1 ? " shot" : " shots"), null, null);
        if (!onPhone.isEmpty())
            s.action(Icon.PHONE, "From this phone", onPhone.size() + (onPhone.size() == 1 ? " shot" : " shots") + ": the files saved on the phone"
                    + (phonePics > 0 ? ", your phone's own pictures included" : "") + ". Edited copies stay", Ui.ALERT, new Runnable() {
                public void run() { s.dismiss(); askDeleteOnPhone(onPhone, after); }
            });
        if (!onCam.isEmpty())
            s.action(Icon.CAMERA, "From the camera", onCam.size() + (onCam.size() == 1 ? " shot" : " shots") + " on its card", Ui.ALERT, new Runnable() {
                public void run() { s.dismiss(); askDeleteOnCamera(onCam, after); }
            });
        if (!onCam.isEmpty() && !onPhone.isEmpty())
            s.action(Icon.DELETE, "From both", "The camera's card and this phone", Ui.ALERT, new Runnable() {
                public void run() {
                    s.dismiss();
                    Page.ask(MainActivity.this, "Delete from the camera and this phone?", "Gone from both. This can't be undone. Edited copies stay in your gallery.",
                            "Delete", true, new Runnable() { public void run() { deleteOnCamera(onCam); deleteOnPhone(onPhone, after); } }, "Cancel", null);
                }
            });
        // Shots not on the card (or phone pictures): AlphaLink can just forget them, files untouched.
        final List<Photo> off = new ArrayList<Photo>();
        for (Photo p : shots) if (PhoneShots.is(p) || !thumbs.live(p)) off.add(p);
        if (!off.isEmpty()) {
            String what = onPhone.isEmpty() && onCam.isEmpty()
                    ? "Not on the camera's card and not saved on this phone: AlphaLink only remembers " + (off.size() == 1 ? "it" : "them")
                    : (phonePics > 0 ? "Your phone's own pictures stay where they are" : "Saved files stay on this phone");
            s.action(Icon.CLOSE, "Take out of AlphaLink", what, Ui.TEXT, new Runnable() {
                public void run() {
                    s.dismiss();
                    List<Photo> pics = new ArrayList<Photo>();
                    for (Photo p : off) if (PhoneShots.is(p)) pics.add(p);
                    if (!pics.isEmpty()) PhoneShots.remove(MainActivity.this, pics);
                    dropFromLibrary(off);
                    toast(off.size() + (off.size() == 1 ? " shot" : " shots") + " taken out of AlphaLink");
                    if (after != null) after.run();
                }
            });
        }
        s.show();
    }

    private void askDeleteOnCamera(final List<Photo> picked, final Runnable after) {
        int notOnPhone = 0;
        for (Photo p : picked) if (!store.isPhotoImported(p)) notOnPhone++;
        String msg = "The files are removed from the camera's card. This can't be undone.";
        if (notOnPhone > 0)
            msg += "\n\n" + notOnPhone + (notOnPhone == 1 ? " of them isn't" : " of them aren't") + " on this phone yet.";
        Page.ask(this, "Delete " + picked.size() + (picked.size() == 1 ? " shot" : " shots") + " from the camera?", msg,
                "Delete", true, new Runnable() { public void run() { deleteOnCamera(picked); if (after != null) after.run(); } }, "Cancel", null);
    }

    private void askDeleteOnPhone(final List<Photo> picked, final Runnable after) {
        int onCard = 0;
        for (Photo p : picked) if (thumbs.live(p) || (!p.gone && !PhoneShots.is(p) && link.isUp())) onCard++;
        int phonePics = 0;
        for (Photo p : picked) if (PhoneShots.is(p)) phonePics++;
        String msg = (phonePics == picked.size() ? "The pictures are deleted from this phone, not only from AlphaLink. Edited copies stay in your gallery."
                : phonePics > 0 ? "The JPG and RAW files AlphaLink saved, and the phone's own pictures picked, are deleted from this phone. Edited copies stay in your gallery."
                : "The JPG and RAW files AlphaLink saved are deleted from this phone. Edited copies stay in your gallery.")
                + (onCard > 0 ? "\n\nStill on the camera's card, so you can get them again."
                : phonePics == picked.size() ? "\n\nThis can't be undone." : "\n\nNot on the camera's card any more: this can't be undone.");
        Page.ask(this, "Delete " + picked.size() + (picked.size() == 1 ? " shot" : " shots") + " from this phone?", msg,
                "Delete", true, new Runnable() { public void run() { deleteOnPhone(picked, after); } }, "Cancel", null);
    }

    // phone deletes Android asks about (files AlphaLink didn't make, or from before a reinstall)
    private static final int REQ_DELETE = 44;
    private List<Photo> deletePending;
    private Runnable deleteAfter;

    /** Deletes the phone's files of these shots: AlphaLink's own at once, the rest after Android asks. */
    private void deleteOnPhone(final List<Photo> picked, final Runnable after) {
        selected.clear();
        new Thread(new Runnable() {
            public void run() {
                final ArrayList<Uri> ask = new ArrayList<Uri>();
                for (Photo p : picked)
                    for (String ext : new String[] { "JPG", "ARW" }) {
                        Uri u = store.importedUri(p.id + "." + ext);
                        if (u == null) continue;
                        Uri m = u;
                        if (PhoneShots.is(p)) try { // a picked document: its MediaStore entry, which can be deleted
                            if (android.provider.DocumentsContract.isDocumentUri(MainActivity.this, u)) m = MediaStore.getMediaUri(MainActivity.this, u);
                        } catch (Exception ignored) {}
                        if (m == null) { ask.add(u); continue; }
                        try {
                            if (getContentResolver().delete(m, null, null) > 0 || !thumbs.exists(u)) store.forgetImported(p.id + "." + ext);
                            else ask.add(m);
                        } catch (SecurityException e) {
                            ask.add(m);
                        } catch (Exception e) {
                            if (!thumbs.exists(u)) store.forgetImported(p.id + "." + ext); // already gone
                        }
                    }
                ui.post(new Runnable() {
                    public void run() {
                        if (!ask.isEmpty()) {
                            try { // Android's own "Allow AlphaLink to delete?" for files it doesn't own
                                android.app.PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(), ask);
                                deletePending = picked;
                                deleteAfter = after;
                                startIntentSenderForResult(pi.getIntentSender(), REQ_DELETE, null, 0, 0, 0);
                                return;
                            } catch (Exception e) {
                                toast("Couldn't delete " + ask.size() + (ask.size() == 1 ? " file" : " files") + ": " + e.getMessage());
                            }
                        }
                        phoneDeleted(picked, after);
                    }
                });
            }
        }, "delete-phone").start();
    }

    /** After deleting on the phone: forget what's gone, take shots that are nowhere now out of the library. */
    private void phoneDeleted(List<Photo> picked, Runnable after) {
        List<Photo> nowhere = new ArrayList<Photo>();
        int files = 0;
        for (Photo p : picked) {
            for (String ext : new String[] { "JPG", "ARW" }) {
                Uri u = store.importedUri(p.id + "." + ext);
                if (u != null && !thumbs.exists(u)) store.forgetImported(p.id + "." + ext);
                if (u != null && !store.isImported(p.id + "." + ext)) files++;
            }
            if (!store.anyImported(p) && (p.gone || PhoneShots.is(p))) nowhere.add(p); // still on the card: stays, to get again
        }
        List<Photo> pics = new ArrayList<Photo>();
        for (Photo p : nowhere) if (PhoneShots.is(p)) pics.add(p);
        if (!pics.isEmpty()) PhoneShots.remove(this, pics);
        dropFromLibrary(nowhere);
        toast(files == 0 ? "Nothing deleted" : files + (files == 1 ? " file" : " files") + " deleted from this phone");
        if (viewer != null) viewer.refresh();
        if (after != null && !nowhere.isEmpty()) after.run();
    }

    /** Takes shots out of the library (and the camera's remembered list), now. */
    private void dropFromLibrary(List<Photo> gone) {
        if (gone.isEmpty()) { refreshGrid(); return; }
        Set<String> ids = new HashSet<String>();
        for (Photo p : gone) ids.add(p.id);
        List<Photo> left = new ArrayList<Photo>();
        for (Photo p : all) if (!ids.contains(p.id)) left.add(p);
        all = left;
        for (Photo p : gone) if (!PhoneShots.is(p)) Library.forgetShot(p);
        selected.clear();
        refreshGrid();
    }

    private void deleteOnCamera(final List<Photo> picked) {
        selected.clear();
        refreshGrid();
        final boolean firstTime = store.str("deletedOnce") == null;
        new Thread(new Runnable() {
            public void run() {
                int done = 0;
                String how = null, dbError = null;
                final UsbCamera usb = Hub.usb;
                boolean overUsb = false;
                for (Photo p : picked) {
                    if (usb != null && p.cam.equals(usb.cam)) { // on the cable: the camera's own MTP deletes it, its database too
                        overUsb = true;
                        final Photo fp = p;
                        try {
                            boolean ok = UsbCamera.io.submit(new java.util.concurrent.Callable<Boolean>() {
                                public Boolean call() { return usb.deleteSpec("shot=" + fp.path()); }
                            }).get();
                            if (ok) done++;
                        } catch (Exception ignored) {}
                        how = "usb";
                        continue;
                    }
                    if (!p.cam.equals(Hub.liveCam)) continue; // over Wi-Fi only on the camera connected: another can have the same name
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
                if (overUsb) ui.post(new Runnable() { public void run() { usbReread(); } });
                ui.post(new Runnable() {
                    public void run() {
                        toast(n == picked.size() ? "Deleted " + n + (n == 1 ? " shot" : " shots") + " from the camera"
                                : "Deleted " + n + " of " + picked.size() + ". The others are still on the camera");
                        if (firstTime && n > 0 && !"usb".equals(via)) {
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
        if (p.gone) return 0;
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
            int n = 0, away = 0, coming = 0;
            for (Photo p : all)
                if (selected.contains(p.id)) {
                    if (thumbs.live(p)) {
                        int k = enqueue(p);
                        n += k;
                        if (k == 0 && !store.isPhotoImported(p)) coming++;
                    } else if (!store.isPhotoImported(p)) away++;
                }
            selected.clear();
            if (away > 0) toast(away + (away == 1 ? " shot is" : " shots are") + " on a camera that isn't connected");
            else if (n == 0 && coming > 0) toast("Already getting " + (coming == 1 ? "it" : "them"));
            else if (n == 0) toast("Those shots are already on your phone");
        } else if (importer.queued() > 0) {
            sheet.show();
        } else if (!link.isUp() && Hub.usb == null) {
            if (store.ssid() == null) { askCredentials(); return; }
            Cameras.Cam c = Cameras.current(store);
            int waiting = 0;
            if (c != null) for (Photo p : all) if (c.id.equals(p.cam) && !store.isPhotoImported(p)) waiting++;
            if (store.opt("background")) { turnOffSendAsYouShoot(); return; }
            getAfterConnect = waiting > 0;
            quiet = false;
            attempts = 0;
            joinUntil = System.currentTimeMillis() + JOIN_WINDOW_MS;
            connect();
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
            share(uri, lastSavedMime, job.fileName(), store.rotation(job.id));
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
        lastFailure = job.fileName() + ": " + reason; // the panel counts failures; the end of the batch says why
        refreshGrid();
    }

    private String lastFailure;

    public void onIdle() {
        Culling.auto(this, all, stacks.values()); // new shots get their score
        Similar.scan(this, all); // and a fingerprint, to stack the ones that look alike
        int shots = sheet.batchShots(), failed = sheet.batchFailed();
        sheet.reset();
        sheet.hide();
        updateDock();
        double mbps = importer.lastBatchMbps();
        if (shots > 0)
            showSnack(shots + (shots == 1 ? " shot" : " shots") + " saved to " + Importer.FOLDER.replaceAll("/$", "")
                    + (failed > 0 ? ", " + failed + " failed" : "")
                    + (mbps > 0 ? String.format(Locale.US, " · %.1f MB/s over %s", mbps, importer.lastBatchVia()) : ""));
        else if (failed > 0 && lastFailure != null)
            showSnack("Couldn't get " + (failed == 1 ? lastFailure : failed + " files. Last: " + lastFailure), null, null);
        lastFailure = null;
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
        final Uri edit = EditView.latest(store, p.id);
        if (edit != null) { // an edited copy exists: offer it first
            final java.util.List<String> kinds = new java.util.ArrayList<String>();
            java.util.List<String> labels = new java.util.ArrayList<String>(), subs = new java.util.ArrayList<String>();
            kinds.add("EDIT"); labels.add("Edited copy"); subs.add("The last edit you saved");
            if (p.hasJpg()) { kinds.add("JPG"); labels.add("Original " + p.pictureType()); subs.add(mb(p.jpg) + (PhoneShots.is(p) ? ", as it is on this phone" : ", as the camera made it")); }
            if (p.hasRaw()) { kinds.add("ARW"); labels.add("RAW"); subs.add(mb(p.raw) + ", sent as a file"); }
            Page.choose(this, "Share " + p.base, labels.toArray(new String[0]), subs.toArray(new String[0]), new Page.Pick() {
                public void picked(int which) {
                    String k = kinds.get(which);
                    if (!k.equals("EDIT")) { shareFile(p, k); return; }
                    String m = null;
                    try { m = getContentResolver().getType(edit); } catch (Exception ignored) {}
                    if (m == null) m = "image/jpeg";
                    share(edit, m, p.base + "-edit" + (m.contains("hei") ? ".HEIC" : ".JPG"), 0);
                }
            });
            return;
        }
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
        if (u != null && PhoneShots.is(p)) {
            String m = null;
            try { m = getContentResolver().getType(u); } catch (Exception ignored) {}
            if (m == null) m = "image/jpeg";
            share(u, m, p.base + "." + p.pictureType(), store.rotation(p.id));
            return;
        }
        if (u != null && thumbs.exists(u)) {
            share(u, ext.equals("ARW") ? "image/x-sony-arw" : "image/jpeg", p.base + "." + ext, store.rotation(p.id));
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
    void share(final Uri uri, final String mime, final String name, int turn) {
        if (mime.equals("image/jpeg") && pickSize(java.util.Collections.singletonList(uri), java.util.Collections.singletonList(name),
                java.util.Collections.singletonList(turn), new Runnable() { public void run() { share(uri, mime, name); } })) return;
        share(uri, mime, name);
    }

    void share(final Uri uri, final String mime, final String name) {
        if (!mime.equals("image/jpeg") || !store.opt("stripLocation")) { shareNow(uri, mime, name); return; }
        new Thread(new Runnable() {
            public void run() {
                final Uri u = sharable(uri, mime, name);
                ui.post(new Runnable() { public void run() { shareNow(u, mime, name); } });
            }
        }, "share").start();
    }

    /** The file to share: a JPG with a location goes as a copy without it when that setting is on. Blocks. */
    private Uri sharable(Uri uri, String mime, String name) {
        if (!mime.equals("image/jpeg") || !store.opt("stripLocation")) return uri;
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
            return ShareProvider.uriFor(f);
        } catch (Exception e) {
            android.util.Log.w("AlphaLink", "share copy failed: " + e);
            return uri;
        }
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

        joining = buildJoining();
        error = buildError();
        gallery = buildGallery();
        for (View v : new View[] { joining, error, gallery }) {
            v.setVisibility(View.GONE);
            host.addView(v, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        }

        sheet = new TransferSheet(this);
        root.addView(sheet.view(), new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM));

        snack = Ui.row(this);
        snack.setBackground(Ui.round(Ui.INVERSE, dp(14)));
        snack.setPadding(dp(18), dp(4), dp(8), dp(4));
        snackText = Ui.text(this, 14, Ui.ON_INVERSE, false);
        snack.addView(snackText, Ui.weight(1));
        snackAction = Ui.link(this, "Open", Ui.INVERSE_ACCENT);
        snackAction.setPadding(dp(12), 0, dp(12), 0);
        snackAction.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Runnable r = snackRun;
                hideSnack();
                if (r != null) r.run();
            }
        });
        snack.addView(snackAction);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM);
        slp.setMargins(dp(14), 0, dp(14), dp(72));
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

    /** Connecting quietly: no joining or error screens, just the camera pill. */
    private boolean quiet, setupShown;
    private TextView joiningTitle;

    /** Before any camera: how to connect, as a card at the top of the library. */
    private View buildFirstRun() {
        LinearLayout card = Ui.column(this);
        card.setBackground(Ui.round(Ui.FLOAT, dp(24)));
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        TextView h = Ui.text(this, 20, Ui.TEXT, true);
        h.setText("Tap your phone on the camera");
        card.addView(h);
        TextView s = Ui.text(this, 14, Ui.SECONDARY, false);
        s.setText("With the camera on, hold the middle of this phone's back against its N mark: AlphaLink starts on both. If AlphaLink is already open on the camera, its N mark is off: just open AlphaLink here and it connects by itself.");
        s.setLineSpacing(0, 1.3f);
        s.setPadding(0, dp(8), 0, 0);
        card.addView(s);
        card.addView(new TapIllustration(this), Ui.lp(Ui.MATCH, dp(150)));
        TextView enter = Ui.ghost(this, "Enter Wi-Fi details instead");
        enter.setBackground(Ui.round(Ui.SURFACE_2, dp(26)));
        enter.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { askCredentials(); }
        });
        card.addView(enter, Ui.lp(Ui.MATCH, Ui.WRAP));
        TextView hint = Ui.text(this, 12.5f, Ui.SECONDARY, false);
        hint.setText("AlphaLink shows its Wi-Fi name and password on the camera if you'd rather type them.");
        hint.setLineSpacing(0, 1.3f);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(10), 0, 0);
        card.addView(hint);
        return card;
    }

    /** The library is home; with no camera yet, it shows how to connect at the top. */
    void showStart() {
        showGallery();
        refreshGrid();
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
                show(gallery);
                setConn(Ui.SECONDARY, "Not connected");
            }
        });
        act.addView(cancel, Ui.lp(Ui.MATCH, Ui.WRAP));
        TextView off = Ui.link(this, "Work offline: stop trying to connect", Ui.SECONDARY);
        off.setGravity(Gravity.CENTER);
        off.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { goOffline(); } });
        act.addView(off, Ui.lp(Ui.MATCH, Ui.WRAP));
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
                quiet = false;
                link.disconnect();
                show(joining); // so the tap shows: joining, with Cancel
                connect();
                if (!link.joining() && !link.isUp()) show(error); // Wi-Fi off, details missing: connect said why
            }
        });
        act.addView(retry, Ui.lp(Ui.MATCH, Ui.WRAP));
        TextView lib = Ui.link(this, "Back to the library", Ui.TEXT);
        lib.setGravity(Gravity.CENTER);
        lib.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                userDisconnected = true;
                link.disconnect();
                show(gallery);
                setConn(Ui.SECONDARY, "Not connected");
            }
        });
        LinearLayout.LayoutParams llp = Ui.lp(Ui.MATCH, Ui.WRAP);
        llp.topMargin = dp(6);
        act.addView(lib, llp);
        TextView off = Ui.link(this, "Work offline: stop trying to connect", Ui.SECONDARY);
        off.setGravity(Gravity.CENTER);
        off.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { goOffline(); } });
        act.addView(off, Ui.lp(Ui.MATCH, Ui.WRAP));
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
        if (getPackageManager().hasSystemFeature("android.hardware.usb.host"))
            addCheck("Or use a USB cable", "Plug the camera into this phone: shots come over the cable, no Wi-Fi needed.", null, null);
        show(error);
    }

    private View buildGallery() {
        FrameLayout frame = new FrameLayout(this);
        LinearLayout col = Ui.column(this);
        frame.addView(col, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));

        // top bar: the camera pill (opens the camera sheet), search and settings
        topBar = Ui.row(this);
        topBar.setPadding(dp(12), dp(2), dp(4), 0);
        pill = Ui.row(this);
        pill.setPadding(dp(12), 0, dp(12), 0);
        pill.setMinimumHeight(dp(40));
        pill.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Ui.RIPPLE),
                Ui.round(Ui.SURFACE, dp(20)), null));
        connDot = new Ui.Dot(this, Ui.SECONDARY);
        pill.addView(connDot, Ui.lp(dp(8), dp(8)));
        pillText = Ui.text(this, 14, Ui.TEXT, true);
        pillText.setSingleLine(true);
        pillText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pillText.setPadding(dp(8), 0, dp(6), 0);
        pill.addView(pillText, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP, 1));
        View chev = new View(this);
        chev.setBackground(new Icon(Icon.DOWN, Ui.SECONDARY, 2));
        pill.addView(chev, Ui.lp(dp(14), dp(14)));
        pill.setContentDescription("Camera");
        pill.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showCameraSheet(); } });
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP, 0);
        topBar.addView(pill, pl);
        topBar.addView(new View(this), Ui.weight(1));
        // back to the newest shots: only once the sheet is well down, and up here, away from the photos
        topBtn = Ui.iconButton(this, Icon.UP, Ui.TEXT, "Back to the top");
        topBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { goToTop(); } });
        topBtn.setVisibility(View.GONE);
        topBar.addView(topBtn, Ui.lp(dp(48), dp(48)));
        View add = Ui.iconButton(this, Icon.PLUS, Ui.TEXT, "Add: a collection, or photos from this phone");
        add.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showAdd(); } });
        topBar.addView(add, Ui.lp(dp(48), dp(48)));
        View search = Ui.iconButton(this, Icon.SEARCH, Ui.TEXT, "Search");
        search.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toggleSearch(); } });
        topBar.addView(search, Ui.lp(dp(48), dp(48)));
        View gear = Ui.iconButton(this, Icon.GEAR, Ui.TEXT, "Settings");
        gear.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { new SettingsScreen(MainActivity.this).show(); } });
        topBar.addView(gear, Ui.lp(dp(48), dp(48)));
        // the bar, selecting row and search float over the sheet: they slide away as it scrolls down
        // and come back with the first move up
        head = Ui.column(this);
        head.setBackgroundColor(Ui.BLACK);
        head.setClickable(true); // taps on its gaps don't reach the photos under it
        head.addView(topBar, Ui.lp(Ui.MATCH, dp(52)));

        // selecting: the same place holds Stop selecting, the count and All
        selRow = Ui.row(this);
        selRow.setPadding(dp(4), dp(2), dp(8), 0);
        View stop = Ui.iconButton(this, Icon.CLOSE, Ui.TEXT, "Stop selecting");
        stop.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { selected.clear(); refreshGrid(); } });
        selRow.addView(stop, Ui.lp(dp(48), dp(48)));
        selCount = Ui.text(this, 20, Ui.TEXT, true);
        selCount.setPadding(dp(6), 0, 0, 0);
        selRow.addView(selCount, Ui.weight(1));
        TextView selAll = Ui.link(this, "All", Ui.MARKER);
        selAll.setPadding(dp(12), 0, dp(12), 0);
        selAll.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                for (int k = 0; k < shown.size(); k++) selected.addAll(idsAt(k));
                refreshGrid();
            }
        });
        selRow.addView(selAll);
        selRow.setVisibility(View.GONE);
        head.addView(selRow, Ui.lp(Ui.MATCH, dp(52)));

        // everything below scrolls away with the sheet, like the big gallery apps: only the bar above stays
        LinearLayout listHead = Ui.column(this);

        // title and count on one line
        LinearLayout titleRow = Ui.row(this);
        titleRow.setGravity(Gravity.BOTTOM);
        titleRow.setPadding(dp(16), dp(2), dp(16), 0);
        title = Ui.text(this, 24, Ui.TEXT, true);
        title.setText("Library");
        titleRow.addView(title);
        sub = Ui.text(this, 14, Ui.SECONDARY, false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setPadding(dp(10), 0, 0, dp(4));
        titleRow.addView(sub, Ui.weight(1));
        listHead.addView(titleRow, Ui.lp(Ui.MATCH, Ui.WRAP));

        // search, when asked for: a box with its own close button
        searchRow = Ui.row(this);
        searchRow.setBackground(Ui.round(Ui.SURFACE, dp(22)));
        searchRow.setPadding(dp(14), 0, dp(2), 0);
        View sIcon = new View(this);
        sIcon.setBackground(new Icon(Icon.SEARCH, Ui.SECONDARY, 2));
        searchRow.addView(sIcon, Ui.lp(dp(18), dp(18)));
        searchBox = new android.widget.EditText(this);
        searchBox.setSingleLine(true);
        searchBox.setHint("File name, day or place");
        searchBox.setHintTextColor(Ui.HINT);
        searchBox.setTextColor(Ui.TEXT);
        searchBox.setTextSize(15);
        searchBox.setBackground(null);
        searchBox.setPadding(dp(10), 0, dp(4), 0);
        searchBox.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchBox.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a1, int b, int c) {}
            public void onTextChanged(CharSequence s, int a1, int b, int c) {}
            public void afterTextChanged(android.text.Editable s) { query = s.toString().trim().toLowerCase(Locale.ROOT); refreshGrid(); }
        });
        searchBox.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                hideKeyboard(); // keep the results, put the keyboard away
                return true;
            }
        });
        searchRow.addView(searchBox, new LinearLayout.LayoutParams(0, Ui.MATCH, 1));
        View sClose = Ui.iconButton(this, Icon.CLOSE, Ui.SECONDARY, "Close search");
        sClose.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { closeSearch(); } });
        searchRow.addView(sClose, Ui.lp(dp(48), dp(48)));
        searchRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams sbl = Ui.lp(Ui.MATCH, dp(46));
        sbl.setMargins(dp(16), dp(2), dp(16), dp(8));
        head.addView(searchRow, sbl);

        // quick views as chips, then filter and sort
        android.widget.HorizontalScrollView chipScroll = new android.widget.HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = Ui.row(this);
        chips.setPadding(dp(16), dp(8), dp(16), dp(8));
        chipAll = quickChip(chips, "All", null);
        chipNew = quickChip(chips, "New", "New");
        chipPicks = quickChip(chips, "Picks", "Picks");
        chipEdited = quickChip(chips, "Edited", "Edited");
        filterBtn = Ui.toggleChip(this, "", false);
        filterBtn.setCompoundDrawablePadding(dp(6));
        filterBtn.setContentDescription("Filter and sort");
        filterBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showFilters(); } });
        chips.addView(filterBtn, Ui.lp(Ui.WRAP, Ui.WRAP));
        chipScroll.addView(chips);
        listHead.addView(chipScroll, Ui.lp(Ui.MATCH, Ui.WRAP));

        // collections: the one shots go into now, then a row of them
        colStrip = Ui.row(this);
        colStrip.setPadding(dp(14), 0, dp(12), 0);
        colStrip.setMinimumHeight(dp(48));
        colStrip.setBackground(Ui.round(Ui.SURFACE, dp(16)));
        View cdot = new Ui.Dot(this, Ui.MARKER);
        colStrip.addView(cdot, Ui.lp(dp(8), dp(8)));
        colStripText = Ui.text(this, 14, Ui.TEXT, false);
        colStripText.setSingleLine(true);
        colStripText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        colStripText.setPadding(dp(10), 0, dp(10), 0);
        colStrip.addView(colStripText, Ui.weight(1));
        colSwitch = new Ui.Switch(this, true);
        colStrip.addView(colSwitch);
        colStrip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final Collections.Col c = Collections.active(store);
                if (c != null) {
                    Collections.setOn(store, c.id, false);
                    showSnack("Stopped collecting into " + c.name, "Undo", new Runnable() {
                        public void run() { Collections.setOn(store, c.id, true); refreshGrid(); }
                    });
                }
                refreshGrid();
            }
        });
        Ui.haptic(colStrip);
        Ui.switchRow(colStrip, colSwitch);
        LinearLayout.LayoutParams csl = Ui.lp(Ui.MATCH, Ui.WRAP);
        csl.setMargins(dp(16), 0, dp(16), dp(8));
        listHead.addView(colStrip, csl);
        android.widget.HorizontalScrollView colScroll = new android.widget.HorizontalScrollView(this);
        colScroll.setHorizontalScrollBarEnabled(false);
        colChips = Ui.row(this);
        colChips.setPadding(dp(16), 0, dp(16), dp(10));
        colScroll.addView(colChips);
        listHead.addView(colScroll, Ui.lp(Ui.MATCH, Ui.WRAP));
        this.colScroll = colScroll;

        // first run: how to connect, in the library itself
        firstCard = buildFirstRun();
        LinearLayout.LayoutParams fcl = Ui.lp(Ui.MATCH, Ui.WRAP);
        fcl.setMargins(dp(16), dp(8), dp(16), 0);
        listHead.addView(firstCard, fcl);

        grid = new SheetList(this);
        grid.setDivider(null);
        grid.setDividerHeight(0);
        grid.setPadding(0, dp(52), 0, dp(84));
        grid.setClipToPadding(false);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.addHeaderView(listHead, null, false);
        grid.setAdapter(adapter);
        col.addView(grid, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        frame.addView(head, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP));
        head.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                int h = b - t;
                if (h != ob - ot && h > 0 && grid.getPaddingTop() != h) {
                    boolean atTop = grid.getFirstVisiblePosition() == 0 && (grid.getChildCount() == 0 || grid.getChildAt(0).getTop() >= grid.getPaddingTop() - 1);
                    grid.setPadding(0, h, 0, grid.getPaddingBottom());
                    if (atTop) grid.setSelectionFromTop(0, h);
                }
            }
        });

        // dock: what to get and the one main action, in the thumb zone
        dock = Ui.row(this);
        dock.setPadding(dp(12), dp(18), dp(12), dp(10));
        dock.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[] { Ui.BLACK & 0x00FFFFFF, Ui.BLACK, Ui.BLACK }));
        formatChip = Ui.text(this, 14, Ui.TEXT, true);
        formatChip.setGravity(Gravity.CENTER);
        formatChip.setMinHeight(dp(48));
        formatChip.setPadding(dp(16), 0, dp(14), 0);
        formatChip.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Ui.RIPPLE),
                Ui.round(Ui.SURFACE, dp(28)), null));
        Icon fdown = new Icon(Icon.DOWN, Ui.SECONDARY, 2);
        fdown.setBounds(0, 0, dp(14), dp(14));
        formatChip.setCompoundDrawables(null, null, fdown, null);
        formatChip.setCompoundDrawablePadding(dp(6));
        formatChip.setContentDescription("What to get");
        formatChip.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { chooseFormat(); } });
        dock.addView(formatChip);
        primaryBtn = Ui.primary(this, "Get");
        primaryBtn.setTextSize(16);
        primaryBtn.setSingleLine(true); // sets one line as the minimum height: set the real minimum after it
        primaryBtn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        primaryBtn.setMinHeight(dp(48));
        primaryBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { primaryClicked(); }
        });
        LinearLayout.LayoutParams plp = Ui.weight(1);
        plp.leftMargin = dp(10);
        dock.addView(primaryBtn, plp);
        frame.addView(dock, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM));

        // selection bar: replaces the dock while selecting
        selBar = Ui.row(this);
        selBar.setPadding(dp(8), dp(8), dp(8), dp(12));
        selBar.setBackground(Ui.round(Ui.FLOAT, dp(28)));
        selGet = selAction(Icon.GET, "Get", Ui.MARKER, new Runnable() { public void run() { primaryClicked(); } });
        selAction(Icon.STAR, "Pick", Ui.TEXT, new Runnable() {
            public void run() {
                boolean allPicked = true;
                for (String id : selected) allPicked &= store.flag(id) == 1;
                for (String id : selected) store.setFlag(id, allPicked ? 0 : 1);
                toast(allPicked ? "Picks cleared" : selected.size() + (selected.size() == 1 ? " shot" : " shots") + " picked");
                selected.clear();
                refreshGrid();
            }
        });
        selAction(Icon.EDIT, "Edit", Ui.TEXT, new Runnable() {
            public void run() {
                List<Photo> list = new ArrayList<Photo>();
                for (Photo p : all) if (selected.contains(p.id)) list.add(p);
                editMany(list);
            }
        });
        selAction(Icon.SHARE, "Share", Ui.TEXT, new Runnable() { public void run() { shareSelected(); } });
        selAction(Icon.DELETE, "Delete", Ui.ALERT, new Runnable() { public void run() { confirmDelete(); } });
        selAction(Icon.MORE, "More", Ui.TEXT, new Runnable() { public void run() { selectionMore(); } });
        selBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams sbp = new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM);
        sbp.setMargins(dp(10), 0, dp(10), dp(10));
        frame.addView(selBar, sbp);
        return frame;
    }

    /** The selection's less frequent actions, so the bar fits narrow phones and big fonts. */
    private void selectionMore() {
        final Sheet s = new Sheet(this);
        int n = selected.size();
        s.title(n + (n == 1 ? " shot" : " shots"), null, null);
        s.action(Icon.AUTO, "Check", "Sharpness, closed eyes and a score for each", Ui.TEXT, new Runnable() {
            public void run() {
                s.dismiss();
                List<Photo> list = new ArrayList<Photo>();
                for (Photo p : all) if (selected.contains(p.id)) {
                    List<Photo> st = stacks.get(p.id);
                    if (st != null) list.addAll(st); else list.add(p);
                }
                checkShots(list);
            }
        });
        s.action(Icon.FOLDER, "Move to a collection", null, Ui.TEXT, new Runnable() { public void run() { s.dismiss(); moveSelected(); } });
        s.show();
    }

    private LinearLayout selAction(String icon, String label, int color, final Runnable r) {
        LinearLayout a = Ui.barAction(this, icon, label, color);
        a.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        selBar.addView(a, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        return a;
    }

    // ---------------------------------------------------------------- collections

    private Collections.Col openCollection(Set<String> f) {
        for (String k : f) if (k.startsWith("coll:")) return Collections.get(store, k.substring(5));
        return null;
    }

    private void refreshCollections(Set<String> f) {
        Collections.Col on = Collections.active(store);
        colStrip.setVisibility(on != null && selected.isEmpty() ? View.VISIBLE : View.GONE);
        if (on != null) {
            colStripText.setText("Collecting into " + on.name);
            colSwitch.setOn(true);
        }
        colChips.removeAllViews();
        List<Collections.Col> cols = Collections.all(store);
        Map<String, Integer> counts = new HashMap<String, Integer>();
        if (!cols.isEmpty())
            for (Photo p : all) {
                String id = Collections.of(store, p);
                if (id != null) { Integer n = counts.get(id); counts.put(id, n == null ? 1 : n + 1); }
            }
        colScroll.setVisibility(cols.isEmpty() || !selected.isEmpty() ? View.GONE : View.VISIBLE);
        for (final Collections.Col c : cols) {
            Integer n = counts.get(c.id);
            final String key = "coll:" + c.id;
            TextView t = Ui.toggleChip(this, (c.on() ? "● " : "") + c.name + (n == null ? "" : " · " + n), f.contains(key));
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Set<String> g = filters();
                    boolean was = g.contains(key);
                    for (java.util.Iterator<String> it = g.iterator(); it.hasNext(); ) if (it.next().startsWith("coll:")) it.remove();
                    if (!was) g.add(key);
                    saveFilters(g);
                }
            });
            t.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) { manageCollection(c.id); return true; }
            });
            colChips.addView(t, Ui.lp(Ui.WRAP, Ui.WRAP));
            ((LinearLayout.LayoutParams) t.getLayoutParams()).rightMargin = dp(8);
            if (f.contains(key)) { // the one shown: its options in reach, not only on a long press
                TextView more = Ui.toggleChip(this, "", false);
                Icon mi = new Icon(Icon.MORE, Ui.TEXT);
                mi.setBounds(0, 0, dp(18), dp(18));
                more.setCompoundDrawables(mi, null, null, null);
                more.setPadding(dp(10), 0, dp(10), 0);
                more.setContentDescription(c.name + " options");
                more.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { manageCollection(c.id); } });
                LinearLayout.LayoutParams ml = Ui.lp(Ui.WRAP, Ui.WRAP);
                ml.rightMargin = dp(8);
                colChips.addView(more, ml);
            }
        }
    }

    // ---------------------------------------------------------------- checking shots

    private volatile boolean checking;

    /**
     * Looks at each shot for blur and closed eyes, on the phone (the face model downloads once).
     * Blur is judged against the other frames of the same burst, or the rest of the shots.
     */
    void checkShots(final List<Photo> list) {
        if (list.isEmpty() || checking) return;
        checking = true;
        selected.clear();
        refreshGrid();
        toast("Checking " + list.size() + (list.size() == 1 ? " shot" : " shots") + " for blur and closed eyes");
        final List<Photo> everyone = new ArrayList<Photo>(all);
        final List<List<Photo>> bs = new ArrayList<List<Photo>>(stacks.values());
        new Thread(new Runnable() {
            public void run() {
                while (Culling.busy()) try { Thread.sleep(300); } catch (InterruptedException e) { return; } // the background check finishes its shot
                Culling.setBusy(true);
                faceError = Ai.fetch(MainActivity.this, Ai.FACES);
                boolean faces = faceError == null;
                int seen = 0;
                try {
                    for (Photo p : list) if (Culling.measure(MainActivity.this, p, faces)) seen++; // the JPG, the RAW's preview, or the RAW
                    Culling.judge(store, everyone, bs);
                } finally {
                    Culling.setBusy(false);
                }
                final java.util.Map<String, Float> sharp = new HashMap<String, Float>();
                final Set<String> blur = new HashSet<String>(), eyes = new HashSet<String>();
                final List<List<Photo>> bursts = new ArrayList<List<Photo>>();
                Set<String> ids = new HashSet<String>();
                for (Photo p : list) {
                    float v = Culling.sharp(store, p.id);
                    if (v < 0) continue;
                    ids.add(p.id);
                    sharp.put(p.id, v);
                    if (Culling.blurry(store, p.id)) blur.add(p.id);
                    if (Culling.eyes(store, p.id)) eyes.add(p.id);
                }
                for (List<Photo> st : bs) {
                    List<Photo> mine = new ArrayList<Photo>();
                    for (Photo p : st) if (ids.contains(p.id)) mine.add(p);
                    if (mine.size() >= 2) bursts.add(mine);
                }
                final int n = seen;
                final boolean facesOk = faces;
                ui.post(new Runnable() {
                    public void run() {
                        checking = false;
                        refreshGrid();
                        checkResult(n, blur, eyes, bursts, sharp, facesOk);
                    }
                });
            }
        }, "check").start();
    }

    private void checkResult(int n, final Set<String> blur, final Set<String> eyes, final List<List<Photo>> bursts,
                             final java.util.Map<String, Float> sharp, boolean facesOk) {
        final Set<String> bad = new HashSet<String>(blur);
        bad.addAll(eyes);
        final Sheet s = new Sheet(this);
        s.title(n == 0 ? "Nothing to check" : bad.isEmpty() ? (facesOk ? "All " + n + " look good" : "None of " + n + " blurry") : bad.size() + " of " + n + " need a look", null, null);
        if (n == 0) { s.note("Nothing to look at: get the shots (JPG or RAW), or connect to the camera, then check again."); s.show(); return; }
        s.note(blur.size() + " blurry" + (facesOk ? ", " + eyes.size() + " with eyes closed" : ". Eyes weren't checked: the face model (4 MB, once) didn't download. " + faceError));
        if (!bad.isEmpty()) {
            s.action(Icon.FILTER, "Show them", "Filter: Needs a look", Ui.TEXT, new Runnable() {
                public void run() { s.dismiss(); Set<String> f = filters(); f.add("Needs a look"); saveFilters(f); }
            });
            s.action(Icon.REJECT, "Reject them", "Marked, not deleted. Hide rejects hides them", Ui.TEXT, new Runnable() {
                public void run() { s.dismiss(); for (String id : bad) store.setFlag(id, -1); toast(bad.size() + " rejected"); refreshGrid(); }
            });
        }
        if (!bursts.isEmpty())
            s.action(Icon.STAR, "Keep the best of each burst", "Picks the sharpest frame with eyes open, rejects the rest", Ui.MARKER, new Runnable() {
                public void run() {
                    s.dismiss();
                    for (List<Photo> b : bursts) {
                        Photo best = null;
                        float top = -1;
                        for (Photo p : b) {
                            float sc = sharp.get(p.id) * (eyes.contains(p.id) ? 0.3f : 1f);
                            if (sc > top) { top = sc; best = p; }
                        }
                        for (Photo p : b) store.setFlag(p.id, p == best ? 1 : -1);
                    }
                    toast(bursts.size() + (bursts.size() == 1 ? " burst" : " bursts") + " sorted");
                    refreshGrid();
                }
            });
        s.show();
    }

    /** A shoot becomes a collection: its shots join it and their files move to its folder. */
    void collectionFromShoot(Shoot sh) {
        final List<Photo> list = shootPhotos(sh);
        String name = store.str("shoot:" + sh.key);
        askName("Make a collection", name != null ? name : shootLabel(sh), "Make", new Page.Text() {
            public void done(String v) { moveTo(list, Collections.create(store, v)); }
        });
    }

    /** Asks for a name, then starts a collection (the one that was on turns off). */
    void newCollection(final List<Photo> moveIn) {
        askName(moveIn == null ? "New collection" : "Move to a new collection", Collections.suggest(), "Start", new Page.Text() {
            public void done(String name) {
                Collections.Col c = Collections.start(store, name);
                if (moveIn != null) moveTo(moveIn, c);
                else toast("New shots go into " + c.name);
                refreshGrid();
            }
        });
    }

    private void askName(String heading, String value, String ok, final Page.Text done) {
        askText(heading, value, ok, "Shots go into Pictures/AlphaLink/ and this name.", done);
    }

    /** A short line of text to type, in a bottom card. */
    void askText(String heading, String value, String ok, String note, final Page.Text done) {
        final Sheet s = new Sheet(this);
        s.title(heading, null, null);
        final android.widget.EditText e = new android.widget.EditText(this);
        e.setSingleLine(true);
        e.setText(value);
        e.setSelectAllOnFocus(true);
        e.setTextColor(Ui.TEXT);
        e.setTextSize(16);
        e.setBackground(Ui.round(Ui.SURFACE, dp(14)));
        e.setPadding(dp(16), 0, dp(16), 0);
        e.setMinHeight(dp(52));
        s.add(e);
        if (note != null) s.note(note);
        s.primary(ok, new Runnable() {
            public void run() {
                String v = e.getText().toString().trim();
                if (v.length() == 0) return;
                s.dismiss();
                done.done(v);
            }
        });
        s.show();
        e.requestFocus();
    }

    /** The library's + button: a new collection, or photos already on this phone. */
    private void showAdd() {
        final Sheet s = new Sheet(this);
        s.title("Add", null, null);
        s.action(Icon.FOLDER, "New collection", "A folder for a trip or a day: new shots go in while it's on", Ui.TEXT, new Runnable() {
            public void run() { s.dismiss(); newCollection(null); }
        });
        s.action(Icon.PHONE, "Photos from this phone", "Edit them here like the camera's", Ui.TEXT, new Runnable() {
            public void run() { s.dismiss(); PhoneShots.pick(MainActivity.this); }
        });
        s.show();
    }

    private void manageCollection(final String id) {
        final Collections.Col c = Collections.get(store, id);
        if (c == null) return;
        final Sheet s = new Sheet(this);
        s.title(c.name, null, null);
        s.toggle("Collect into it", "New shots and downloads go here. Turns off after " + Collections.hours(store) + " h with nothing new",
                c.on(), new Page.Flip() {
                    public void set(boolean on) { Collections.setOn(store, id, on); refreshGrid(); }
                });
        s.action(Icon.EDIT, "Rename", "Its folder too", Ui.TEXT, new Runnable() {
            public void run() {
                s.dismiss();
                askName("Rename", c.name, "Rename", new Page.Text() {
                    public void done(String v) {
                        Collections.rename(store, id, v);
                        final Collections.Col now = Collections.get(store, id);
                        final List<Photo> in = new ArrayList<Photo>();
                        for (Photo p : all) if (id.equals(Collections.of(store, p))) in.add(p);
                        new Thread(new Runnable() { // the folder follows the name
                            public void run() { for (Photo p : in) Collections.moveFiles(MainActivity.this, store, p, now.folder(), now.folder()); }
                        }).start();
                        refreshGrid();
                    }
                });
            }
        });
        s.action(Icon.SHARE, "Share", null, Ui.TEXT, new Runnable() {
            public void run() {
                s.dismiss();
                selected.clear();
                for (Photo p : all) if (id.equals(Collections.of(store, p))) selected.add(p.id);
                shareSelected();
            }
        });
        s.action(Icon.DELETE, "Remove collection", "Shots and files stay on the phone", Ui.ALERT, new Runnable() {
            public void run() {
                s.dismiss();
                Page.ask(MainActivity.this, "Remove " + c.name + "?", "The shots leave the collection. They and their files stay on the phone.",
                        "Remove", true, new Runnable() {
                            public void run() {
                                for (Photo p : all) if (id.equals(store.str("col:" + p.id))) Collections.assign(store, p.id, null);
                                Collections.remove(store, id);
                                Set<String> g = filters();
                                g.remove("coll:" + id);
                                saveFilters(g);
                            }
                        }, "Cancel", null);
            }
        });
        s.show();
    }

    private void moveSelected() {
        final List<Photo> picked = new ArrayList<Photo>();
        for (Photo p : all) if (selected.contains(p.id) && !PhoneShots.is(p)) picked.add(p); // the phone's own pictures stay where they are
        if (picked.isEmpty()) { toast("Pictures from this phone stay in their own folders"); return; }
        final Sheet s = new Sheet(this);
        s.title("Move " + picked.size() + (picked.size() == 1 ? " shot" : " shots") + " to", null, null);
        s.action(Icon.PLUS, "New collection", null, Ui.MARKER, new Runnable() {
            public void run() { s.dismiss(); newCollection(picked); }
        });
        for (final Collections.Col c : Collections.all(store))
            s.action(Icon.FOLDER, c.name, null, Ui.TEXT, new Runnable() { public void run() { s.dismiss(); moveTo(picked, c); } });
        s.action(Icon.CLOSE, "No collection", "Back to the usual folders", Ui.TEXT, new Runnable() {
            public void run() { s.dismiss(); moveTo(picked, null); }
        });
        s.show();
    }

    /** Puts shots in a collection; files already on the phone move to its folder. */
    private void moveTo(final List<Photo> shots, final Collections.Col c) {
        for (Photo p : shots) Collections.assign(store, p.id, c == null ? null : c.id);
        selected.clear();
        refreshGrid();
        toast(shots.size() + (shots.size() == 1 ? " shot" : " shots") + " moved to " + (c == null ? "the usual folders" : c.name));
        new Thread(new Runnable() {
            public void run() {
                for (Photo p : shots)
                    Collections.moveFiles(MainActivity.this, store, p,
                            c != null ? c.folder() : Importer.folderFor(store, p.cam, p.time, false),
                            c != null ? c.folder() : Importer.folderFor(store, p.cam, p.time, true));
            }
        }).start();
    }

    /** A quick view: All clears the others; the rest show only picks, new or edited shots. */
    private TextView quickChip(LinearLayout row, String label, final String key) {
        TextView t = Ui.toggleChip(this, label, false);
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Set<String> f = filters();
                boolean was = key != null && f.contains(key);
                f.remove("New"); f.remove("Picks"); f.remove("Edited");
                if (key != null && !was) f.add(key);
                saveFilters(f);
            }
        });
        LinearLayout.LayoutParams lp = Ui.lp(Ui.WRAP, Ui.WRAP);
        lp.rightMargin = dp(8);
        row.addView(t, lp);
        return t;
    }

    private boolean searchOpen() { return searchRow != null && searchRow.getVisibility() == View.VISIBLE; }

    /** The magnifier opens search; with it open, it closes it (as does its X and Back). */
    private void toggleSearch() {
        if (searchOpen()) { closeSearch(); return; }
        searchRow.setVisibility(View.VISIBLE);
        showHead(true);
        searchBox.requestFocus();
        android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        im.showSoftInput(searchBox, 0);
        syncBack();
    }

    private void closeSearch() {
        if (!searchOpen()) return;
        hideKeyboard();
        searchBox.setText("");
        searchRow.setVisibility(View.GONE);
        syncBack();
    }

    private void hideKeyboard() {
        android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        im.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
        searchBox.clearFocus();
    }

    private void goToTop() {
        if (grid.getFirstVisiblePosition() > 40) grid.setSelection(0); // a long way down: jump, then settle
        else grid.smoothScrollToPositionFromTop(0, 0, 250);
        grid.post(new Runnable() { public void run() { grid.smoothScrollToPositionFromTop(0, 0, 200); } });
        showHead(true);
        grid.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
    }

    /** What the Get button fetches: a small sheet instead of cycling through a chip. */
    Sheet chooseFormat() {
        final Sheet s = new Sheet(this);
        s.title("Get which files", null, null);
        final String[] f = { Store.FORMAT_JPG, Store.FORMAT_RAW, Store.FORMAT_BOTH };
        String[] subs = { "Ready to share. About 5 to 8 MB each", "For editing. About 24 MB each. JPG when a shot has no RAW", "Both files of each shot" };
        for (int i = 0; i < f.length; i++) {
            final int k = i;
            s.action(f[i].equals(store.format()) ? Icon.CHECK : null, f[i], subs[i], f[i].equals(store.format()) ? Ui.MARKER : Ui.TEXT,
                    new Runnable() { public void run() { store.setFormat(f[k]); s.dismiss(); refreshGrid(); } });
        }
        s.show();
        return s;
    }

    /** Shares the selected shots that are on the phone, as JPG where there is one. */
    private void shareSelected() {
        int withEdits = 0;
        for (Photo p : all) if (selected.contains(p.id) && EditView.latest(store, p.id) != null) withEdits++;
        if (withEdits == 0) { shareSelected(false); return; }
        Page.choose(this, "Share " + selected.size() + " shots", new String[] { "Edited copies", "Originals" },
                new String[] { withEdits + " of them have a saved edit; the rest go as they are", "As the camera made them" }, new Page.Pick() {
                    public void picked(int which) { shareSelected(which == 0); }
                });
    }

    private void shareSelected(boolean edits) {
        final List<Uri> found = new ArrayList<Uri>();
        final List<String> mimes = new ArrayList<String>(), names = new ArrayList<String>();
        final List<Integer> turns = new ArrayList<Integer>();
        int missing = 0;
        boolean raw = false;
        for (Photo p : all) {
            if (!selected.contains(p.id)) continue;
            Uri e = edits ? EditView.latest(store, p.id) : null;
            if (e != null) {
                String m = null;
                try { m = getContentResolver().getType(e); } catch (Exception ignored) {}
                if (m != null) { // null: the copy is gone, fall back to the original
                    found.add(e);
                    mimes.add(m);
                    names.add(p.base + "-edit" + (m.contains("hei") ? ".HEIC" : ".JPG"));
                    turns.add(0);
                    continue;
                }
            }
            String ext = "JPG";
            Uri u = p.hasJpg() ? store.importedUri(p.id + ".JPG") : null;
            if (u == null && p.hasRaw()) { ext = "ARW"; u = store.importedUri(p.id + ".ARW"); raw |= u != null; }
            if (u != null && thumbs.exists(u)) {
                found.add(u);
                String m = ext.equals("JPG") ? "image/jpeg" : "image/x-sony-arw";
                if (PhoneShots.is(p)) { // the phone's own picture, of its own kind (HEIC, DNG...)
                    try { String t = getContentResolver().getType(u); if (t != null) m = t; } catch (Exception ignored) {}
                    ext = p.pictureType();
                    raw |= p.isDng();
                }
                mimes.add(m);
                names.add(p.base + "." + ext);
                turns.add(ext.equals("JPG") ? store.rotation(p.id) : 0);
            } else missing++;
        }
        if (found.isEmpty()) { toast("Get the shots first, then share them"); return; }
        if (!edits && found.size() == 1 && selected.size() == 1) {
            for (Photo p : all) if (selected.contains(p.id)) { shareShot(p); return; }
        }
        final boolean anyRaw = raw;
        final int left = missing;
        if (!anyRaw && pickSize(found, names, turns, new Runnable() { public void run() { shareFull(found, mimes, names, false, left); } })) return;
        shareFull(found, mimes, names, anyRaw, left);
    }

    /**
     * With "Share at the size each app keeps" on and one of those apps installed: asks where to,
     * then sends copies at that app's size straight to it. False when it doesn't apply.
     */
    private boolean pickSize(final List<Uri> uris, final List<String> names, final List<Integer> turns, final Runnable full) {
        if (!store.opt("shareSized")) return false;
        List<String[]> apps = ShareSize.installed(this);
        if (apps.isEmpty()) return false;
        final Sheet s = new Sheet(this);
        s.title(uris.size() == 1 ? "Share to" : "Share " + uris.size() + " shots to", null, null);
        for (final String[] app : apps)
            s.action(Icon.SHARE, app[1], app[4], Ui.TEXT, new Runnable() {
                public void run() {
                    s.dismiss();
                    toast("Making " + app[1] + "-sized " + (uris.size() == 1 ? "copy" : "copies"));
                    final boolean keep = !store.opt("stripLocation");
                    new Thread(new Runnable() {
                        public void run() {
                            final ArrayList<Uri> out = new ArrayList<Uri>();
                            for (int k = 0; k < uris.size(); k++)
                                try {
                                    out.add(ShareProvider.uriFor(ShareSize.resized(MainActivity.this, uris.get(k), names.get(k),
                                            Integer.parseInt(app[2]), Integer.parseInt(app[3]), turns.get(k), keep)));
                                } catch (Throwable t) { /* left out */ }
                            ui.post(new Runnable() {
                                public void run() {
                                    if (out.isEmpty()) { toast("Couldn't make the copies"); return; }
                                    try { startActivity(ShareSize.intent(MainActivity.this, out, app[0])); }
                                    catch (Exception e) { startActivity(Intent.createChooser(ShareSize.intent(MainActivity.this, out, null), "Share")); }
                                }
                            });
                        }
                    }, "share-sized").start();
                }
            });
        s.action(Icon.SHARE, "Other apps", "Full size, as it came from the camera", Ui.TEXT, new Runnable() {
            public void run() { s.dismiss(); full.run(); }
        });
        s.show();
        return true;
    }

    private void shareFull(final List<Uri> found, final List<String> mimes, final List<String> names, final boolean anyRaw, final int left) {
        new Thread(new Runnable() {
            public void run() {
                final ArrayList<Uri> uris = new ArrayList<Uri>();
                for (int k = 0; k < found.size(); k++) uris.add(sharable(found.get(k), mimes.get(k), names.get(k)));
                ui.post(new Runnable() {
                    public void run() {
                        Intent i = new Intent(Intent.ACTION_SEND_MULTIPLE);
                        boolean allJpg = true;
                        for (String m : mimes) allJpg &= m.equals("image/jpeg");
                        i.setType(anyRaw ? "*/*" : allJpg ? "image/jpeg" : "image/*");
                        i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "Share " + uris.size() + " shots"));
                        if (left > 0) toast(left + (left == 1 ? " shot isn't" : " shots aren't") + " on the phone yet, so " + (left == 1 ? "it's" : "they're") + " left out");
                    }
                });
            }
        }, "share").start();
    }

    void scrollToTop() {
        if (grid != null) grid.setSelection(0);
        showHead(false);
    }

    /** Orders the gallery by the chosen sort. The camera sends newest first. */
    private void sortShown() {
        final String s = store.sort();
        java.util.Collections.sort(shown, new java.util.Comparator<Photo>() {
            public int compare(Photo x, Photo y) {
                if (s.equals("Oldest first")) return x.time != y.time ? (x.time < y.time ? -1 : 1) : x.id.compareTo(y.id);
                if (s.equals("File name")) return x.base.compareTo(y.base) != 0 ? x.base.compareTo(y.base) : x.folder.compareTo(y.folder);
                if (s.equals("Best first")) {
                    int a = Culling.score(store, x.id), b = Culling.score(store, y.id);
                    if (a != b) return a > b ? -1 : 1;
                    return x.time != y.time ? (x.time > y.time ? -1 : 1) : y.id.compareTo(x.id);
                }
                if (s.equals("Largest first")) {
                    long a = x.jpg + x.raw, b = y.jpg + y.raw;
                    return a != b ? (a > b ? -1 : 1) : y.id.compareTo(x.id);
                }
                return x.time != y.time ? (x.time > y.time ? -1 : 1) : y.id.compareTo(x.id);
            }
        });
    }

    // ---------------------------------------------------------------- UI: state

    private void show(View screen) {
        for (View v : new View[] { joining, error, gallery })
            v.setVisibility(v == screen ? View.VISIBLE : View.GONE);
    }

    private void showGallery() {
        show(gallery);
    }

    private void setConn(int color, String text) {
        connColor = color;
        connFull = text;
        connDot.setColor(color);
        pillText.setText(pillLabel());
        updateDock();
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
        else if (stack != null) new Viewer(MainActivity.this, stack, Math.max(0, stack.indexOf(p))).show(); // swipe through the stack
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

    private boolean dockHidden;

    /** The sheet moved by dy (down is positive): the dock slides away going down, back going up or at the top. */
    void sheetScrolled(int dy, boolean atTop) {
        moveHead(dy, atTop);
        if (dock == null || dock.getVisibility() != View.VISIBLE) return;
        boolean hide = dy > dp(6) && !atTop;
        boolean show = dy < -dp(6) || atTop;
        if (hide && !dockHidden) { dockHidden = true; dock.animate().translationY(dock.getHeight()).setDuration(180).start(); }
        else if (show && dockHidden) { dockHidden = false; dock.animate().translationY(0).setDuration(180).start(); }
    }

    /**
     * The bar over the sheet follows it away going down, and comes back whole with the first move
     * up (a few pixels), like the big gallery apps. It stays while selecting or searching.
     */
    private void moveHead(int dy, boolean atTop) {
        if (head == null) return;
        boolean far = grid.getFirstVisiblePosition() > grid.getHeaderViewsCount() + 6;
        if (topBtn != null && (topBtn.getVisibility() == View.VISIBLE) != far) topBtn.setVisibility(far ? View.VISIBLE : View.GONE);
        if (atTop || !selected.isEmpty() || searchOpen()) { showHead(true); return; }
        if (dy < -dp(3)) { showHead(true); return; }
        if (dy > 0 && head.animate() != null) {
            head.animate().cancel();
            float t = Math.max(-head.getHeight(), head.getTranslationY() - dy);
            head.setTranslationY(t);
            headHidden = t <= -head.getHeight();
        }
    }

    private void showHead(boolean animate) {
        if (head == null || (head.getTranslationY() == 0 && !headHidden)) return;
        headHidden = false;
        if (animate) head.animate().translationY(0).setDuration(160).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        else head.setTranslationY(0);
    }

    /** The sheet stopped: a half-hidden bar settles all the way in or out. */
    void sheetIdle() {
        if (head == null) return;
        float t = head.getTranslationY();
        if (t == 0 || t <= -head.getHeight()) return;
        if (t > -head.getHeight() / 2f) showHead(true);
        else { headHidden = true; head.animate().translationY(-head.getHeight()).setDuration(140).start(); }
    }

    /** Pinch on the sheet: -1 bigger frames, +1 smaller. Keeps the first frame on screen in view. */
    void changeColumns(int delta) {
        int n = Math.max(2, Math.min(7, store.columns() + delta));
        if (n == store.columns()) return;
        int first = -1;
        int row = Math.max(0, grid.getFirstVisiblePosition() - grid.getHeaderViewsCount());
        for (int i = row; i < rows.size() && first < 0; i++) if (rows.get(i).head == null) first = rows.get(i).from;
        store.setColumns(n);
        refreshGrid();
        grid.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        if (first >= 0)
            for (int i = 0; i < rows.size(); i++) {
                Row r = rows.get(i);
                if (r.head == null && first >= r.from && first < r.to) { grid.setSelection(grid.getHeaderViewsCount() + (i > 0 && rows.get(i - 1).head != null ? i - 1 : i)); break; }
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
     * Shots that belong together collapse into one stack, like Google Photos:
     * - a burst: consecutive file numbers in one folder, at most 2 s apart (the camera's clock
     *   steps in 2 s), three or more;
     * - similar shots: taken within a few seconds of each other and looking alike (Similar),
     *   two or more.
     * Only in date order, where neighbours are moments apart. The stack shows its top pick.
     */
    private void groupBursts() {
        stacks.clear();
        if (!store.opt("bursts") || !dateSort()) return;
        List<Photo> out = new ArrayList<Photo>();
        List<Photo> run = new ArrayList<Photo>();
        boolean alike = false;
        for (Photo p : shown) {
            if (!run.isEmpty()) {
                Photo last = run.get(run.size() - 1);
                int a = number(last), b = number(p);
                boolean burst = a >= 0 && b >= 0 && Math.abs(a - b) == 1 && last.folder.equals(p.folder)
                        && last.cam.equals(p.cam) && Math.abs(last.time - p.time) <= 2000;
                boolean similar = !burst && last.cam.equals(p.cam) && Math.abs(last.time - p.time) <= Similar.GAP_MS
                        && Similar.alike(store, last, p);
                if (!burst && !similar) { flushRun(run, out, alike); run = new ArrayList<Photo>(); alike = false; }
                alike |= similar;
            }
            run.add(p);
        }
        flushRun(run, out, alike);
        shown.clear();
        shown.addAll(out);
    }

    private void flushRun(List<Photo> run, List<Photo> out, boolean alike) {
        if (run.isEmpty()) return;
        if (run.size() >= 3 || (alike && run.size() >= 2)) { // two shots in a row is usually just two shots, unless they look alike
            Photo top = topPick(run);
            List<Photo> st = new ArrayList<Photo>(run); // in the order taken; the stack opens on its top pick
            out.add(top);
            stacks.put(top.id, st);
        } else {
            out.addAll(run);
        }
    }

    /** The shot a stack shows: the one you made top pick, else a pick, else the best score, else the first. */
    Photo topPick(List<Photo> run) {
        for (Photo q : run) if ("1".equals(store.str("top:" + q.id))) return q;
        for (Photo q : run) if (store.flag(q.id) == 1) return q;
        Photo best = null;
        int bs = -1;
        for (Photo q : run) { int sc = Culling.score(store, q.id); if (sc > bs) { bs = sc; best = q; } }
        return best != null && bs >= 0 ? best : run.get(0);
    }

    /** Makes p the shot its stack shows. */
    void setTopPick(List<Photo> stack, Photo p) {
        for (Photo q : stack) store.setStr("top:" + q.id, q == p || q.id.equals(p.id) ? "1" : null);
        refreshGrid();
    }

    // ---------------------------------------------------------------- filters

    static final String[] FILTERS = { "Picks", "Hide rejects", "RAW+JPG", "JPG only", "RAW only", "Turned by you", "Bursts", "With a place", "Edited", "On phone", "Needs a look", "Blurry", "Eyes closed", "Best (score 75+)", "Not checked yet", "From this phone" };

    Set<String> filters() {
        Set<String> f = new HashSet<String>();
        String v = store.str("filters");
        if (v != null) for (String k : v.split("\\|")) if (k.length() > 0) f.add(k);
        if (store.onlyNew()) { // before 5.6 "Not on phone" was its own switch
            store.setOnlyNew(false);
            f.add("New");
            saveFilters(f);
        }
        return f;
    }

    void saveFilters(Set<String> f) {
        StringBuilder b = new StringBuilder();
        for (String k : f) b.append(k).append('|');
        store.setStr("filters", b.toString());
        refreshGrid();
        grid.setSelection(0);
    }

    private boolean passes(Photo p, Set<String> f) {
        if (query.length() > 0 && !matches(p)) return false;
        if (f.isEmpty()) return true;
        if (f.contains("New") && store.isPhotoImported(p) && !selected.contains(p.id)) return false;
        if (f.contains("On phone") && !store.isPhotoImported(p)) return false;
        if (f.contains("From this phone") && !PhoneShots.is(p)) return false;
        if (f.contains("Blurry") && !Culling.blurry(store, p.id)) return false;
        if (f.contains("Eyes closed") && !Culling.eyes(store, p.id)) return false;
        if (f.contains("Best (score 75+)") && Culling.score(store, p.id) < 75) return false;
        if (f.contains("Not checked yet") && Culling.score(store, p.id) >= 0) return false;
        if (f.contains("Needs a look")) { String c = store.str("cull:" + p.id); if (c == null || c.length() == 0) return false; }
        int flag = store.flag(p.id);
        if (f.contains("Picks") && flag != 1) return false;
        if (f.contains("Hide rejects") && flag == -1) return false;
        boolean anyType = f.contains("RAW+JPG") || f.contains("JPG only") || f.contains("RAW only");
        if (anyType) {
            boolean both = p.hasJpg() && p.hasRaw();
            boolean rawOnly = (p.hasRaw() && !p.hasJpg()) || p.isDng(), jpgOnly = p.hasJpg() && !p.hasRaw() && !p.isDng();
            if (!((f.contains("RAW+JPG") && both) || (f.contains("JPG only") && jpgOnly)
                    || (f.contains("RAW only") && rawOnly))) return false;
        }
        if (f.contains("Turned by you") && store.rotation(p.id) == 0) return false;
        if (f.contains("With a place") && store.gps(p.id) == null) return false;
        if (f.contains("Edited") && store.str("edit:" + p.id) == null && store.str("edited:" + p.id) == null) return false;
        for (String k : f)
            if (k.startsWith("coll:") && !k.substring(5).equals(Collections.of(store, p))) return false;
        boolean anyCam = false, camOk = false;
        for (String k : f) if (k.startsWith("cam:")) { anyCam = true; camOk |= k.substring(4).equals(p.cam); }
        return !anyCam || camOk;
    }

    /** Search: the file name, the day or the place. */
    private boolean matches(Photo p) {
        if (p.base.toLowerCase(Locale.ROOT).contains(query)) return true;
        for (Map.Entry<String, String> e : places.entrySet()) {
            double[] g = store.gps(p.id);
            if (g != null && e.getValue().toLowerCase(Locale.ROOT).contains(query)
                    && e.getKey().equals(String.format(Locale.US, "%.2f,%.2f", g[0], g[1]))) return true;
        }
        String day = new java.text.SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault()).format(new java.util.Date(p.time)).toLowerCase(Locale.ROOT);
        return day.contains(query);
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
        if (list.size() >= 3 && isInstalled("com.whatsapp")) {
            labels.add("Make WhatsApp stickers"); subs.add("The subject of each shot cut out, with a white edge. 3 to 30 shots");
            acts.add(new Runnable() { public void run() { makeStickers(list); } });
        }
        if (ed > 0) {
            labels.add("Save copies of " + ed + " edited"); subs.add("New JPGs in Pictures/AlphaLink/Edited");
            acts.add(new Runnable() { public void run() { saveMany(list); } });
            labels.add("Clear edits"); subs.add("Back to the originals in AlphaLink. Saved copies stay");
            acts.add(new Runnable() {
                public void run() {
                    Page.ask(MainActivity.this, "Clear the edits of " + list.size() + (list.size() == 1 ? " shot?" : " shots?"),
                            "They go back to the originals in AlphaLink. Copies you saved stay in your gallery.", "Clear", true, new Runnable() {
                                public void run() { BatchEdit.clear(MainActivity.this, list); toast("Edits cleared"); refreshGrid(); }
                            }, "Cancel", null);
                }
            });
        }
        Page.choose(this, "Edit " + list.size() + (list.size() == 1 ? " shot" : " shots"), labels.toArray(new String[0]), subs.toArray(new String[0]), new Page.Pick() {
            public void picked(int w) { acts.get(w).run(); }
        });
    }

    private boolean isInstalled(String pkg) {
        try { getPackageManager().getPackageInfo(pkg, 0); return true; } catch (Exception e) { return false; }
    }

    private void makeStickers(final List<Photo> list) {
        toast("Making stickers from " + Math.min(30, list.size()) + " shots");
        new Thread(new Runnable() {
            public void run() {
                Stickers.make(MainActivity.this, list, new Stickers.Done() {
                    public void done(final String id, final String name, final int made, final String error) {
                        ui.post(new Runnable() {
                            public void run() {
                                if (error != null) { Page.ask(MainActivity.this, "No sticker pack", error, "OK", false, new Runnable() { public void run() {} }, null, null); return; }
                                try { startActivityForResult(Stickers.addIntent(id, name).setPackage("com.whatsapp"), 200); } // WhatsApp checks who asked
                                catch (Exception e) { toast("WhatsApp didn't open: " + e.getMessage()); }
                            }
                        });
                    }
                });
            }
        }, "stickers").start();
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
        Set<String> f = filters();
        for (Photo p : all)
            if (passes(p, f)) shown.add(p);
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
        // labels mark the exception: if most shots are RAW+JPG, only the others say what they are
        Map<String, Integer> kinds = new HashMap<String, Integer>();
        int most = 0;
        commonBadge = null;
        for (Photo p : shown) {
            String b = p.badge();
            Integer n = kinds.get(b);
            n = n == null ? 1 : n + 1;
            kinds.put(b, n);
            if (n > most) { most = n; commonBadge = b; }
        }
        buildRows();
        buildSections();
        adapter.notifyDataSetChanged();

        int newCount = 0, onPhone = 0;
        for (Photo p : all) {
            if (!store.isPhotoImported(p)) newCount++;
            if (store.anyImported(p)) onPhone++;
        }
        Ui.setChipOn(chipAll, !f.contains("New") && !f.contains("Picks") && !f.contains("Edited"));
        Ui.setChipOn(chipNew, f.contains("New"));
        chipNew.setText(newCount > 0 ? "New · " + newCount : "New");
        Ui.setChipOn(chipPicks, f.contains("Picks"));
        Ui.setChipOn(chipEdited, f.contains("Edited"));
        int more = 0;
        for (String k : f) if (!k.equals("New") && !k.equals("Picks") && !k.equals("Edited") && !k.startsWith("coll:")) more++;
        if (!store.sort().equals(Store.SORTS[0])) more++;
        Ui.setChipOn(filterBtn, false);
        Icon fi = new Icon(Icon.FILTER, more > 0 ? Ui.MARKER : Ui.TEXT);
        fi.setBounds(0, 0, dp(18), dp(18));
        filterBtn.setCompoundDrawables(fi, null, null, null);
        filterBtn.setText(more > 0 ? String.valueOf(more) : "");
        filterBtn.setTextColor(Ui.MARKER);
        filterBtn.setPadding(dp(12), 0, dp(more > 0 ? 14 : 12), 0);
        firstCard.setVisibility(store.ssid() == null && all.isEmpty() ? View.VISIBLE : View.GONE);
        int quick = all.isEmpty() && f.isEmpty() ? View.GONE : View.VISIBLE; // nothing to sort yet
        ((View) chipAll.getParent().getParent()).setVisibility(quick); // the whole row of chips
        refreshCollections(f);

        boolean selecting = !selected.isEmpty();
        topBar.setVisibility(selecting ? View.GONE : View.VISIBLE);
        if (selecting) showHead(true);
        selRow.setVisibility(selecting ? View.VISIBLE : View.GONE);
        title.setVisibility(selecting ? View.GONE : View.VISIBLE);
        if (selecting) {
            selCount.setText(selected.size() + " selected");
            long bytes = 0;
            int toGet = 0;
            for (Photo p : all)
                if (selected.contains(p.id)) {
                    for (Importer.Job j : jobsFor(p, store.format())) bytes += j.size;
                    if (!store.isPhotoImported(p)) toGet++;
                }
            sub.setPadding(0, 0, 0, dp(4));
            sub.setText(mb(bytes) + " as " + store.format() + (toGet == 0 ? " · all on this phone" : " · " + toGet + " not on this phone yet"));
            ((TextView) selGet.getChildAt(1)).setText(toGet > 0 ? "Get " + toGet : "Get");
        } else {
            sub.setPadding(dp(10), 0, 0, dp(4));
            Collections.Col open = openCollection(f);
            title.setText(open != null ? open.name : "Library");
            if (reading) sub.setText("Reading the card");
            else if (all.isEmpty()) sub.setText(store.ssid() == null ? "" : "Connect to see the card");
            else sub.setText(all.size() + (all.size() == 1 ? " shot" : " shots") + " · " + onPhone + " on phone");
        }
        if (!link.isUp() && Hub.usb == null && !usbOpening && pollFails == 0 && userDisconnected) setConn(Ui.SECONDARY, "Not connected");
        else pillText.setText(pillLabel());
        updateDock();
    }

    private void updateDock() {
        if (primaryBtn == null) return;
        syncBack();
        boolean selecting = !selected.isEmpty();
        dock.setVisibility(selecting ? View.GONE : View.VISIBLE);
        if (selecting && dockHidden) { dockHidden = false; dock.setTranslationY(0); }
        selBar.setVisibility(selecting ? View.VISIBLE : View.GONE);
        formatChip.setText(store.format());
        int queued = importer.queued();
        if (queued > 0) {
            primaryBtn.setText(sheet.dockLabel());
            Ui.setPrimaryEnabled(primaryBtn, true);
        } else if (!link.isUp() && Hub.usb == null && usbOpening) {
            primaryBtn.setText("Reading the card over USB");
            Ui.setPrimaryEnabled(primaryBtn, false);
        } else if (!link.isUp() && Hub.usb == null && store.opt("background")) {
            primaryBtn.setText("Turn off Send as you shoot");
            Ui.setPrimaryEnabled(primaryBtn, true);
        } else if (!link.isUp() && Hub.usb == null) {
            int waiting = 0;
            Cameras.Cam c = Cameras.current(store);
            if (c != null) for (Photo p : all) if (c.id.equals(p.cam) && !store.isPhotoImported(p)) waiting++;
            primaryBtn.setText(store.ssid() == null ? "Set up a camera" : linkBusy() ? "Connecting to " + cameraLabel()
                    : waiting > 0 ? "Connect and get " + waiting + " new" : "Connect to " + cameraLabel());
            Ui.setPrimaryEnabled(primaryBtn, !linkBusy());
        } else {
            int n = newOnCamera();
            primaryBtn.setText(n > 0 ? "Get " + n + " new" : everListed ? "All on your phone" : "Get");
            Ui.setPrimaryEnabled(primaryBtn, n > 0);
        }
    }

    /** The camera pill's few words: which camera and how it is. */
    private String pillLabel() {
        UsbCamera u = Hub.usb;
        if (u != null) {
            Cameras.Cam uc = Cameras.get(store, u.cam);
            return (uc != null ? uc.label() : u.label()) + " · USB" + (u.battery >= 0 ? " · " + u.battery + "%" : "");
        }
        if (usbOpening) return "Camera on USB · reading";
        if (store.ssid() == null && Cameras.all(store).isEmpty()) return "No camera yet";
        String cam = cameraLabel();
        if (offline() && !link.isUp()) return cam + " · offline";
        if (store.opt("background") && !(link.isUp() && !link.isLan()))
            return cam + (Hub.bgFound ? " · sending as you shoot" + (Hub.bgSaved > 0 ? " · " + Hub.bgSaved + " saved" : "")
                    : " · Send as you shoot, waiting");
        if (link.isUp() && connColor == Ui.OK) return cam + (cameraBattery >= 0 ? " · " + cameraBattery + "%" : " · connected");
        if (connColor == Ui.MARKER) {
            int colon = connFull.indexOf(':');
            return connFull.startsWith("Saving") && colon > 0 ? connFull.substring(0, colon) : cam + " · connecting";
        }
        if (connColor == Ui.ALERT) return cam + " · not reached";
        return cam + " · not connected";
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
        View circle;
        if (v == null) {
            v = Ui.row(this);
            v.setTag("head");
            v.setPadding(dp(16), dp(14), dp(4), dp(4));
            LinearLayout texts = Ui.column(this);
            t1 = Ui.text(this, 15, Ui.TEXT, true);
            t2 = Ui.text(this, 12.5f, Ui.SECONDARY, false);
            t2.setPadding(0, dp(3), 0, 0);
            texts.addView(t1);
            texts.addView(t2);
            v.addView(texts, Ui.weight(1));
            circle = new View(this);
            circle.setContentDescription("Select this shoot");
            v.addView(circle, Ui.lp(dp(48), dp(48)));
        } else {
            LinearLayout texts = (LinearLayout) v.getChildAt(0);
            t1 = (TextView) texts.getChildAt(0);
            t2 = (TextView) texts.getChildAt(1);
            circle = v.getChildAt(1);
        }
        String title = shootTitle(sh);
        String pl = place(sh);
        java.text.SimpleDateFormat day = new java.text.SimpleDateFormat("EEE d MMM", Locale.getDefault());
        java.text.SimpleDateFormat hm = new java.text.SimpleDateFormat("HH:mm", Locale.getDefault());
        String when = relativeDay(sh.start, day) + " · " + partOfDay(sh.start);
        t1.setText(title != null ? title : pl != null ? pl : when);
        StringBuilder b = new StringBuilder();
        if (title != null || pl != null) b.append(when).append(" · ");
        b.append(sh.count).append(sh.count == 1 ? " shot · " : " shots · ");
        String from = hm.format(new java.util.Date(sh.start)), to = hm.format(new java.util.Date(sh.end));
        b.append(from.equals(to) ? from : from + "–" + to);
        int here = 0;
        boolean allIn = true;
        for (Photo p : shootPhotos(sh)) {
            if (store.anyImported(p)) here++;
            allIn &= selected.contains(p.id);
        }
        if (here > 0) b.append(" · ").append(here == sh.count ? "all" : String.valueOf(here)).append(" on phone");
        if (title != null && pl != null) b.append(" · ").append(pl);
        if (Cameras.all(store).size() > 1) {
            Cameras.Cam c = Cameras.get(store, sh.cam);
            if (c != null) b.append(" · ").append(c.label());
        }
        t2.setText(b.toString());
        circle.setBackground(new SelectRing(allIn));
        circle.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { toggleShoot(sh); } });
        v.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { shootMenu(sh); } });
        v.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View x) { toggleShoot(sh); return true; } });
        return v;
    }

    /** Today, Yesterday, or the date (with the year when it isn't this year). */
    private static String relativeDay(long t, java.text.SimpleDateFormat day) {
        java.util.Calendar now = java.util.Calendar.getInstance(), c = java.util.Calendar.getInstance();
        c.setTimeInMillis(t);
        if (now.get(java.util.Calendar.YEAR) == c.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == c.get(java.util.Calendar.DAY_OF_YEAR)) return "Today";
        if (isYesterday(now, c)) return "Yesterday";
        String d = day.format(new java.util.Date(t));
        return c.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR) ? d : d + " " + c.get(java.util.Calendar.YEAR);
    }

    private static boolean isYesterday(java.util.Calendar now, java.util.Calendar c) {
        java.util.Calendar y = (java.util.Calendar) now.clone();
        y.add(java.util.Calendar.DAY_OF_YEAR, -1);
        return y.get(java.util.Calendar.YEAR) == c.get(java.util.Calendar.YEAR) && y.get(java.util.Calendar.DAY_OF_YEAR) == c.get(java.util.Calendar.DAY_OF_YEAR);
    }

    private static String partOfDay(long t) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(t);
        int h = c.get(java.util.Calendar.HOUR_OF_DAY);
        return h < 5 ? "night" : h < 11 ? "morning" : h < 14 ? "midday" : h < 18 ? "afternoon" : h < 22 ? "evening" : "night";
    }

    /** The select circle on a shoot heading: an outline, or filled with a tick when all of it is selected. */
    private final class SelectRing extends android.graphics.drawable.Drawable {
        private final boolean on;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        SelectRing(boolean on) { this.on = on; }

        @Override
        public void draw(Canvas c) {
            float cx = getBounds().exactCenterX(), cy = getBounds().exactCenterY(), r = dp(10);
            if (on) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(Ui.MARKER_FILL);
                c.drawCircle(cx, cy, r, p);
                Icon t = new Icon(Icon.CHECK, Ui.ON_MARKER, 3);
                t.setBounds((int) (cx - r * 0.7f), (int) (cy - r * 0.7f), (int) (cx + r * 0.7f), (int) (cy + r * 0.7f));
                t.draw(c);
            } else {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(1.5f));
                p.setColor(Ui.dl(0xFF6B7076, 0xFF9AA0A6));
                c.drawCircle(cx, cy, r, p);
            }
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(android.graphics.ColorFilter f) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private View frames(Row r, View convert) {
        int cols = Math.max(1, store.columns());
        LinearLayout row = convert instanceof LinearLayout && "row".equals(convert.getTag()) && ((LinearLayout) convert).getChildCount() == cols
                ? (LinearLayout) convert : null;
        if (row == null) {
            row = Ui.row(this);
            row.setTag("row");
            row.setPadding(0, 0, 0, dp(2));
            for (int k = 0; k < cols; k++) {
                FrameCell c = new FrameCell(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
                if (k > 0) lp.leftMargin = dp(2);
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
            for (Photo q : stack) if (q != p) thumbs.prefetchThumb(q); // the rest of the stack, not only its top pick
            for (Photo q : stack) {
                sel &= selected.contains(q.id);
                onPhone &= store.isPhotoImported(q);
                queued |= importer.isPending(q.id + ".JPG") || importer.isPending(q.id + ".ARW");
            }
        }
        boolean away = !onPhone && !live && !store.anyImported(p);
        boolean label = stack != null || (store.opt("badges") && !p.badge().equals(commonBadge));
        if (stack != null && !store.opt("badges")) badge = stack.size() + " shots";
        c.setSelectMode(!selected.isEmpty());
        c.setStack(stack != null ? stack.size() : 0);
        if (stack != null) { badge = p.badge(); label = store.opt("badges") && !p.badge().equals(commonBadge); }
        c.bind(p.id, badge, label, sel, onPhone, queued, store.flag(p.id), away);
        c.setEdited(store.str("edit:" + p.id) != null || store.str("versions:" + p.id) != null);
        c.setHdr(store.str("versions:" + p.id) != null && Edits.latestHdr(store, p.id));
        c.setLarger(store.str("versions:" + p.id) != null ? Edits.latestLarger(store, p.id) : null);
        c.setCull(Culling.blurry(store, p.id) ? "Blurry" : Culling.eyes(store, p.id) ? "Eyes closed" : null);
        c.setGone(p.gone);
        int flag = store.flag(p.id);
        c.setContentDescription(new java.text.SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(new java.util.Date(p.time))
                + ", " + p.base + (stack != null ? ", burst of " + stack.size() : "")
                + (flag == 1 ? ", pick" : flag == -1 ? ", reject" : "")
                + (onPhone ? ", on phone" : queued ? ", getting it" : away ? ", camera not connected" : ", new")
                + (sel ? ", selected" : ""));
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

    // ---------------------------------------------------------------- camera sheet

    /** The camera pill opens this: connect or disconnect, Wi-Fi, updates, all cameras, picks and rejects. */
    Sheet showCameraSheet() {
        if (usbHold()) { openUsb(); return null; } // on the cable: its own page
        final Sheet s = new Sheet(this);
        final boolean live = link.isUp() && Hub.liveCam != null;
        final boolean known = store.ssid() != null;
        LinearLayout head = Ui.row(this);
        head.setPadding(0, dp(6), 0, dp(10));
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(Ui.round(Ui.SURFACE, dp(16)));
        View cam = new View(this);
        cam.setBackground(new Icon(Icon.CAMERA, Ui.TEXT, 1.6f));
        tile.addView(cam, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        head.addView(tile, Ui.lp(dp(52), dp(52)));
        LinearLayout texts = Ui.column(this);
        texts.setPadding(dp(14), 0, 0, 0);
        TextView name = Ui.text(this, 19, Ui.TEXT, true);
        name.setText(known ? cameraLabel() : "No camera yet");
        texts.addView(name);
        LinearLayout st = Ui.row(this);
        st.setPadding(0, dp(4), 0, 0);
        Ui.Dot dot = new Ui.Dot(this, connColor);
        st.addView(dot, Ui.lp(dp(7), dp(7)));
        TextView stText = Ui.text(this, 13, Ui.SECONDARY, false);
        stText.setText(known ? connFull : "Tap this phone on the camera's N mark");
        stText.setPadding(dp(6), 0, 0, 0);
        st.addView(stText, Ui.weight(1));
        texts.addView(st);
        head.addView(texts, Ui.weight(1));
        final Cameras.Cam cur = Cameras.current(store);
        if (cur != null) {
            View more = Ui.iconButton(this, Icon.RIGHT, Ui.SECONDARY, "Camera details");
            more.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { s.dismiss(); new Pages.CameraPage(MainActivity.this, cur.id, null).show(); }
            });
            head.addView(more, Ui.lp(dp(48), dp(48)));
        }
        s.add(head);

        if (!live) {
            LinearLayout how = Ui.row(this);
            how.setBackground(Ui.round(Ui.SURFACE, dp(20)));
            how.setPadding(dp(16), dp(16), dp(16), dp(16));
            how.addView(new TapIllustration(this), Ui.lp(dp(60), dp(60)));
            TextView t = Ui.text(this, 14, Ui.dl(0xFFC9CDD2, 0xFF3C4043), false);
            t.setText("With AlphaLink closed on the camera, hold this phone's back on its N mark. Already open there? Its N mark is off: tap Connect instead.");
            t.setLineSpacing(0, 1.3f);
            t.setPadding(dp(14), 0, 0, 0);
            how.addView(t, Ui.weight(1));
            s.add(how);
        } else {
            Ui.Flow facts = s.chips();
            facts.setPadding(0, dp(2), 0, dp(4));
            if (cameraBattery >= 0) facts.addView(fact("Battery " + cameraBattery + "%"));
            if (cardFree >= 0) facts.addView(fact(String.format(Locale.US, "Card %.1f GB free", cardFree / 1e9)));
            int mbps = link.linkSpeedMbps();
            if (mbps > 0) facts.addView(fact("Wi-Fi " + mbps + " Mbps"));
            int picks = 0, rejects = 0;
            for (Photo p : all) {
                if (!thumbs.live(p)) continue;
                int f = store.flag(p.id);
                if (f == 1 && !store.isPhotoImported(p)) picks++;
                if (f == -1) rejects++;
            }
            if (picks > 0) s.action(Icon.STAR, "Get " + picks + (picks == 1 ? " pick" : " picks"), "The picks that aren't on the phone yet", Ui.TEXT,
                    new Runnable() { public void run() { s.dismiss(); getPicks(); } });
            if (rejects > 0) s.action(Icon.DELETE, "Delete " + rejects + (rejects == 1 ? " reject" : " rejects"), "From the camera's card. Asks first", Ui.ALERT,
                    new Runnable() { public void run() { s.dismiss(); deleteRejects(); } });
        }
        if (live && clockWrong())
            s.action(Icon.CLOCK, "Set the camera's clock", "It says " + cameraClockText() + ", " + howFar(clockOff) + " off. Sets it to this phone's time", Ui.MARKER,
                    new Runnable() { public void run() { s.dismiss(); setCameraClock(); } });
        // started by hand each time, never by itself; on only while it runs
        final boolean sending = store.opt("background");
        s.toggle("Send as you shoot", sending ? "On: new shots come to this phone. Off ends it, on the camera too"
                        : live ? "The camera goes back to shooting and sends each new shot to this phone"
                        : "Connect first, then switch this on", sending, new Page.Flip() {
                    public void set(boolean on) {
                        s.dismiss();
                        if (!on) { if (store.opt("background")) turnOffSendAsYouShoot(); return; }
                        if (link.isUp() && !link.isLan()) startSendAsYouShoot();
                        else toast(Hub.usb != null ? "Send as you shoot works over Wi-Fi: unplug the camera first" : "Connect to the camera first, then switch Send as you shoot on");
                    }
                });
        if (store.opt("location"))
            s.toggle("Record location", "For shots taken while AlphaLink is closed. Stops after 6 hours", TrackService.running(), new Page.Flip() {
                public void set(boolean on) { if (on != TrackService.running()) toggleTrack(); }
            });

        LinearLayout tiles = Ui.row(this);
        tiles.setPadding(0, dp(12), 0, dp(4));
        tiles.addView(tile(Icon.WIFI, "Wi-Fi details", new Runnable() { public void run() { s.dismiss(); askCredentials(); } }), tileLp(false));
        tiles.addView(tile(Icon.UPDATE, "Update app", new Runnable() {
            public void run() {
                s.dismiss();
                if (live) updateCamera(true);
                else Page.tell(MainActivity.this, "Connect first", "The camera app updates over the camera's Wi-Fi. Connect, then tap Update app again.");
            }
        }), tileLp(true));
        tiles.addView(tile(Icon.CAMERAS, "All cameras", new Runnable() { public void run() { s.dismiss(); showCameras(); } }), tileLp(true));
        s.add(tiles);

        if (live) {
            s.secondary("Disconnect", new Runnable() { public void run() { s.dismiss(); disconnectCamera(); } });
            s.secondary("Disconnect and work offline", new Runnable() { public void run() { s.dismiss(); disconnectCamera(); goOffline(); } });
        }
        else if (known) {
            s.primary(linkBusy() ? "Connecting…" : "Connect", new Runnable() { public void run() { s.dismiss(); quiet = false; attempts = 0; joinUntil = System.currentTimeMillis() + JOIN_WINDOW_MS; connect(); } });
            if (!offline()) s.secondary("Work offline", new Runnable() { public void run() { s.dismiss(); goOffline(); } });
        }
        else s.primary("Enter Wi-Fi details", new Runnable() { public void run() { s.dismiss(); askCredentials(); } });
        s.show();
        return s;
    }

    private boolean linkBusy() {
        return connColor == Ui.MARKER && !link.isUp();
    }

    private TextView fact(String t) {
        TextView v = Ui.text(this, 13.5f, Ui.TEXT, false);
        v.setText(t);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(34));
        v.setPadding(dp(12), 0, dp(12), 0);
        v.setBackground(Ui.round(Ui.SURFACE, dp(17)));
        return v;
    }

    private LinearLayout tile(String icon, String label, final Runnable r) {
        LinearLayout t = Ui.barAction(this, icon, label, Ui.TEXT);
        t.setMinimumHeight(dp(76));
        t.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Ui.RIPPLE),
                Ui.round(Ui.SURFACE, dp(18)), null));
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return t;
    }

    private LinearLayout.LayoutParams tileLp(boolean gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
        if (gap) lp.leftMargin = dp(8);
        return lp;
    }

    // ---------------------------------------------------------------- filter and sort sheet

    private static final String[] FILE_KEYS = { null, "RAW+JPG", "JPG only", "RAW only" };
    private static final String[][] SHOW_ONLY = { { "Picks", "Picks" }, { "On phone", "On phone" }, { "New", "New" }, { "Edited", "Edited" },
            { "Bursts", "Bursts" }, { "With a place", "With a place" }, { "Turned by you", "Turned" } };

    Sheet showFilters() {
        Sheet s = new Sheet(this);
        fillFilters(s);
        s.show();
        return s;
    }

    private void fillFilters(final Sheet s) {
        final Set<String> f = filters();
        final TextView[] show = new TextView[1];
        final Runnable apply = new Runnable() {
            public void run() {
                saveFilters(f);
                int n = 0;
                for (int k = 0; k < shown.size(); k++) n += idsAt(k).size();
                show[0].setText(n == 0 ? "No shots match" : "Show " + n + (n == 1 ? " shot" : " shots"));
            }
        };
        s.title("Filter and sort", "Reset", new Runnable() {
            public void run() { f.clear(); store.setSort(Store.SORTS[0]); saveFilters(f); s.clear(); fillFilters(s); }
        });
        s.heading("Sort");
        int sorted = java.util.Arrays.asList(Store.SORTS).indexOf(store.sort());
        s.add(Ui.segments(this, new String[] { "Newest", "Oldest", "Name", "Size" }, Math.max(0, sorted), new Ui.Picked() {
            public void picked(int w) { store.setSort(Store.SORTS[w]); apply.run(); scrollToTop(); }
        }));
        s.heading("Files");
        int files = 0;
        for (int i = 1; i < FILE_KEYS.length; i++) if (f.contains(FILE_KEYS[i])) files = i;
        s.add(Ui.segments(this, new String[] { "Any", "Both", "JPG", "RAW" }, files, new Ui.Picked() {
            public void picked(int w) {
                for (int i = 1; i < FILE_KEYS.length; i++) f.remove(FILE_KEYS[i]);
                if (FILE_KEYS[w] != null) f.add(FILE_KEYS[w]);
                apply.run();
            }
        }));
        s.heading("Show only");
        Ui.Flow only = s.chips();
        final java.util.Map<String, TextView> onlyChips = new java.util.HashMap<String, TextView>();
        for (final String[] o : SHOW_ONLY) {
            final TextView c = Ui.toggleChip(this, o[1], f.contains(o[0]));
            onlyChips.put(o[0], c);
            c.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    boolean on = !f.contains(o[0]);
                    if (on) f.add(o[0]); else f.remove(o[0]);
                    Ui.setChipOn(c, on);
                    String other = o[0].equals("New") ? "On phone" : o[0].equals("On phone") ? "New" : null;
                    if (on && other != null && f.remove(other)) Ui.setChipOn(onlyChips.get(other), false); // one or the other
                    apply.run();
                }
            });
            only.addView(c);
        }
        List<Cameras.Cam> cams = Cameras.all(store);
        if (cams.size() > 1) {
            s.heading("Cameras");
            Ui.Flow cf = s.chips();
            for (final Cameras.Cam cam : cams) {
                final String k = "cam:" + cam.id;
                final TextView c = Ui.toggleChip(this, cam.label(), f.contains(k));
                c.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        boolean on = !f.contains(k);
                        if (on) f.add(k); else f.remove(k);
                        Ui.setChipOn(c, on);
                        apply.run();
                    }
                });
                cf.addView(c);
            }
        }
        int rejects = 0;
        for (Photo p : all) if (store.flag(p.id) == -1) rejects++;
        View gap = new View(this);
        s.add(gap);
        gap.getLayoutParams().height = dp(8);
        s.toggle("Hide rejects", rejects == 0 ? "None marked yet" : rejects + (rejects == 1 ? " marked as a reject" : " marked as rejects"), f.contains("Hide rejects"), new Page.Flip() {
            public void set(boolean on) { if (on) f.add("Hide rejects"); else f.remove("Hide rejects"); apply.run(); }
        });
        show[0] = s.primary("Show", new Runnable() { public void run() { s.dismiss(); } });
        apply.run();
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
        toast("Recording location for 6 hours, for the shots you take now");
    }

    /** Closes AlphaLink on the camera (its Wi-Fi goes off) and lets the phone go back to its own network. */
    // ---------------------------------------------------------------- send as you shoot

    private boolean handingOver;
    private static final long JOIN_WINDOW_MS = 45000;
    private long joinUntil;
    private String lastLinkError;
    private long bgListSeen;

    /** While Send as you shoot is on: the pill follows the background service, and new shots appear. */
    private final Runnable bgTicker = new Runnable() {
        public void run() {
            ui.removeCallbacks(this);
            if (!store.opt("background")) {
                if (connFull != null && connFull.startsWith("Send as you shoot")) { // the service ended it: back to normal
                    setConn(Ui.SECONDARY, Hub.bgState.startsWith("Send as you shoot ended") ? Hub.bgState : "Send as you shoot ended");
                    refreshGrid();
                    backToNormal();
                }
                return;
            }
            if (!BackgroundService.alive) { // the receiving part isn't running: start it again
                BackgroundService.apply(MainActivity.this);
                if (!store.opt("background")) { ui.post(this); return; }
            }
            String text = "Send as you shoot: " + Hub.bgState + (Hub.bgSaved > 0 ? ". " + Hub.bgSaved + (Hub.bgSaved == 1 ? " file" : " files") + " saved" : "");
            setConn(Hub.bgFound ? Ui.OK : Ui.MARKER, text);
            if (Hub.bgListAt != bgListSeen) {
                bgListSeen = Hub.bgListAt;
                all = Library.loadAll(store);
                refreshGrid();
            }
            if (visible) ui.postDelayed(this, 2000);
        }
    };

    /** After Send as you shoot: connect the usual way, once the phone's hotspot has closed. */
    private void backToNormal() {
        if (!visible || usbHold() || offline() || store.ssid() == null || !store.opt("autoConnect") || link.isUp() || link.joining()) return;
        ui.postDelayed(new Runnable() {
            public void run() {
                if (!visible || link.isUp() || link.joining() || store.opt("background")) return;
                userDisconnected = false;
                attempts = 0;
                joinUntil = System.currentTimeMillis() + JOIN_WINDOW_MS;
                connect();
            }
        }, 2000);
    }

    /** Send as you shoot left on, but the camera's been silent for minutes (switched off, or phone restarted): end it. */
    private boolean endIfStale() {
        if (!BackgroundService.stale(store)) return false;
        store.setOpt("background", false);
        BackgroundService.apply(this);
        Hotspot.stop();
        Hub.bgFound = false;
        setConn(Ui.SECONDARY, "Send as you shoot ended: nothing from the camera for a while");
        return true;
    }

    private void turnOffSendAsYouShoot() {
        final String cam = link.isLan() ? link.host() : null;
        store.setOpt("background", false);
        if (cam != null) new Thread(new Runnable() { // the camera's AlphaLink stops and turns its Wi-Fi off
            public void run() {
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("http://" + cam + ":8080/api/stop").openConnection();
                    c.setConnectTimeout(2000);
                    c.setReadTimeout(3000);
                    c.getInputStream().close();
                } catch (Exception ignored) {}
            }
        }, "stop-camera").start();
        BackgroundService.apply(this);
        Hotspot.stop();
        handingOver = false;
        userDisconnected = true;
        Hub.bgFound = false;
        setConn(Ui.SECONDARY, "Not connected");
        toast("Send as you shoot is off");
        refreshGrid();
    }

    /**
     * Send as you shoot: gives the camera a network to join (the phone's own hotspot, made on the
     * spot, or the home Wi-Fi), then lets the camera go. The camera keeps AlphaLink running in the
     * background while you shoot, and the phone's background service gets each new shot.
     */
    /** Starts Send as you shoot now if the camera is connected the normal way. */
    void startSendAsYouShoot() {
        android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && !nm.areNotificationsEnabled()) { // works without, but shows nothing: ask, and say where
            requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" }, 5);
            toast("Allow AlphaLink notifications to see each new shot");
        }
        if (link.isUp() && !link.isLan() && !store.opt("background")) handOver();
    }

    private void handOver() {
        if (handingOver || !link.isUp() || link.isLan()) return;
        if (android.os.Build.VERSION.SDK_INT >= 36
                && checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { "android.permission.ACCESS_LOCAL_NETWORK", "android.permission.NEARBY_WIFI_DEVICES" }, 4);
            handOverFailed("Allow AlphaLink to find devices on the local network (Android asks now, or Settings > Apps > AlphaLink > Permissions), then switch Send as you shoot on again. Without it the camera can't reach the phone");
            return;
        }
        handingOver = true;
        setConn(Ui.MARKER, "Setting up Send as you shoot");
        if ("home".equals(store.str("bgNet"))) {
            String ss = store.str("homeSsid"), pw = store.str("homePass");
            if (ss == null || pw == null) { handOverFailed("Set your home Wi-Fi in Settings > Getting shots"); return; }
            sendNetwork(ss, pw, false);
            return;
        }
        if (android.os.Build.VERSION.SDK_INT < 33
                && checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { "android.permission.ACCESS_FINE_LOCATION" }, 3);
            handOverFailed("Allow location, then connect again: Android 12 asks for it to make a hotspot");
            return;
        }
        Hotspot.start(this, new Hotspot.Done() {
            public void done(String ss, String pw, String err) {
                if (err != null) handOverFailed(err);
                else sendNetwork(ss, pw, true);
            }
        });
    }

    private void handOverFailed(String why) {
        handingOver = false;
        if (link.isUp()) setConn(Ui.OK, connectedText());
        Page.ask(this, "Send as you shoot didn't start", why, "OK", false, new Runnable() { public void run() {} }, null, null);
    }

    private void sendNetwork(final String ss, final String pw, final boolean hotspot) {
        new Thread(new Runnable() {
            public void run() {
                String r = null;
                // on the phone's hotspot: a fixed address for the camera, so it doesn't have to ask for one
                String cam = hotspot ? Hotspot.cameraAddress() : null;
                if (cam != null) store.setStr("bgHost", cam); // where to look first
                try {
                    r = new String(link.get("/api/network?ssid=" + java.net.URLEncoder.encode(ss, "UTF-8")
                            + "&pass=" + java.net.URLEncoder.encode(pw, "UTF-8")
                            + (cam != null ? "&ip=" + cam + "&gw=" + Hotspot.ip + "&mask=" + Hotspot.mask() : ""), 8000), "UTF-8");
                } catch (Exception ignored) {}
                final boolean ok = r != null && r.contains("\"ok\":true");
                ui.post(new Runnable() {
                    public void run() {
                        if (!ok) {
                            if (hotspot) Hotspot.stop();
                            handOverFailed("The camera's AlphaLink can't do this yet. Update it from Settings > Updates");
                            return;
                        }
                        userDisconnected = true;
                        stopPolling();
                        link.disconnect();
                        Hub.liveCam = null;
                        store.setOpt("background", true);
                        store.setStr("bgSince", String.valueOf(System.currentTimeMillis()));
                        store.setStr("bgSeen", null);
                        BackgroundService.apply(MainActivity.this);
                        Hub.bgState = "Waiting for the camera to join " + (hotspot ? "this phone's hotspot" : ss);
                        Hub.bgFound = false;
                        bgTicker.run();
                        toast(cameraLabel() + " is joining " + (hotspot ? "this phone" : ss) + ". Shoot away");
                        refreshGrid();
                    }
                });
            }
        }, "hand-over").start();
    }

    private volatile String faceError;

    /** The errors the camera's AlphaLink caught (and survived), to read or copy for a bug report. */
    void showCameraLog() {
        final String known = store.str("camProblem");
        new Thread(new Runnable() {
            public void run() {
                String log = null;
                if (link.isUp() && !link.isLan()) try { log = new String(link.get("/api/crashlog", 5000), "UTF-8"); } catch (Exception ignored) {}
                if (log == null || log.trim().length() == 0) log = known != null ? known : "No errors.";
                if (log.length() > 4000) log = "…" + log.substring(log.length() - 4000);
                final String text = log;
                ui.post(new Runnable() {
                    public void run() {
                        Page.ask(MainActivity.this, "Errors on the camera", text, "Copy", false, new Runnable() {
                            public void run() {
                                android.content.ClipboardManager cb = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                                if (cb != null) cb.setPrimaryClip(android.content.ClipData.newPlainText("AlphaLink camera errors", text));
                                toast("Copied");
                            }
                        }, "Close", null);
                    }
                });
            }
        }, "camera-log").start();
    }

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

    // ---------------------------------------------------------------- camera on a USB cable

    private android.hardware.usb.UsbManager usbManager() {
        return (android.hardware.usb.UsbManager) getSystemService(USB_SERVICE);
    }

    /** Opens the Camera on USB page (or brings it up to date). */
    void openUsb() {
        if (usbPage != null) { usbPage.refresh(); usbCheck(); return; }
        usbPage = new UsbPage(this);
        usbPage.show();
        usbCheck();
    }

    private volatile boolean usbOpening;
    /** The device AlphaLink last asked permission for, so it asks once per plug-in. */
    private String usbAsked;
    private android.content.BroadcastReceiver usbReceiver;

    boolean usbOpening() { return usbOpening; }

    /** The camera is on the cable (or being installed to over it): Wi-Fi stays off. */
    boolean usbHold() { return Hub.usb != null || usbOpening || (usbPage != null && usbPage.holding()); }

    /** Listens for the camera being plugged in, pulled out, and for Android's answer about using it. */
    private void listenUsb() {
        usbReceiver = new android.content.BroadcastReceiver() {
            public void onReceive(android.content.Context c, Intent i) {
                String act = i.getAction();
                android.hardware.usb.UsbDevice dev = i.getParcelableExtra(android.hardware.usb.UsbManager.EXTRA_DEVICE);
                if (android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED.equals(act)) {
                    UsbCamera u = Hub.usb;
                    if (u != null && dev != null && dev.getDeviceName().equals(u.device.getDeviceName())) usbGone(u);
                    if (usbPage != null) usbPage.detached(dev);
                    usbAsked = null;
                } else if (android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(act)) {
                    usbCheck();
                } else if (UsbCamera.PERMISSION.equals(act)) {
                    boolean ok = i.getBooleanExtra(android.hardware.usb.UsbManager.EXTRA_PERMISSION_GRANTED, false);
                    if (usbPage != null) usbPage.permission(ok);
                    if (ok) usbCheck();
                }
            }
        };
        android.content.IntentFilter f = new android.content.IntentFilter(UsbCamera.PERMISSION);
        f.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED);
        f.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED);
        registerReceiver(usbReceiver, f, 4 /* RECEIVER_NOT_EXPORTED */);
    }

    /**
     * A camera on the cable: ask to use it, open it, and in MTP mode read its card into the
     * library and use the cable instead of Wi-Fi until it's unplugged. Other modes (mass storage,
     * app install) go to the Camera on USB page.
     */
    void usbCheck() {
        try {
            final android.hardware.usb.UsbManager um = usbManager();
            final android.hardware.usb.UsbDevice dev = UsbCamera.find(um);
            UsbCamera cur = Hub.usb;
            if (dev == null) { if (cur != null) usbGone(cur); return; }
            if (cur != null || usbOpening || (usbPage != null && usbPage.ownsDevice())) return;
            if (!um.hasPermission(dev)) {
                if (dev.getDeviceName().equals(usbAsked)) return;
                usbAsked = dev.getDeviceName();
                Intent i = new Intent(UsbCamera.PERMISSION).setPackage(getPackageName());
                um.requestPermission(dev, PendingIntent.getBroadcast(this, 7, i, PendingIntent.FLAG_UPDATE_CURRENT | 0x02000000 /* FLAG_MUTABLE */));
                return;
            }
            usbOpening = true;
            if (usbPage != null) usbPage.refresh();
            UsbCamera.io.execute(new Runnable() {
                public void run() {
                    UsbCamera c = null;
                    try {
                        c = UsbCamera.open(um, dev);
                        if (c.mode != UsbCamera.Mode.MTP) {
                            final UsbCamera other = c;
                            usbOpening = false;
                            ui.post(new Runnable() { public void run() { usbOther(other); } });
                            return;
                        }
                        ui.post(new Runnable() { public void run() { usbStarting(); } });
                        c.readCard(MainActivity.this, store, new UsbCamera.Progress() {
                            public void at(final String w) { ui.post(new Runnable() { public void run() { setConn(Ui.MARKER, w + " (USB)"); } }); }
                        });
                        Hub.usb = c;
                        usbOpening = false;
                        final UsbCamera fc = c;
                        ui.post(new Runnable() { public void run() { usbStarted(fc); } });
                        usbThumbs(c);
                    } catch (final Throwable e) {
                        usbOpening = false;
                        if (c != null && Hub.usb != c) c.close();
                        ui.post(new Runnable() {
                            public void run() {
                                setConn(Ui.ALERT, "Camera on USB: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
                                if (usbPage != null) usbPage.failed(e);
                            }
                        });
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    /** Mass storage or app install mode: the page deals with it. */
    private void usbOther(UsbCamera c) {
        if (usbPage == null) {
            usbPage = new UsbPage(this);
            usbPage.show();
        }
        usbPage.adopt(c);
    }

    /** The cable takes over: Wi-Fi lets go of the camera. */
    private void usbStarting() {
        stopPolling();
        if (link.isUp() || link.joining()) link.disconnect();
        Hub.liveCam = null;
        joinUntil = 0;
        if (store.opt("background")) {
            turnOffSendAsYouShoot();
            toast("Send as you shoot is off while the camera is on the cable");
        }
        reading = true;
        show(gallery);
        setConn(Ui.MARKER, "Reading the card over USB");
        refreshGrid();
    }

    private void usbStarted(UsbCamera c) {
        reading = false;
        libraryChanged();
        setConn(Ui.OK, usbText(c));
        toast(c.label() + " on USB: " + c.photos.size() + (c.photos.size() == 1 ? " shot" : " shots") + ", no Wi-Fi needed");
        if (usbPage != null) usbPage.refresh();
        if (store.auto()) catchUp(c.photos);
        warnedLow = warnedCritical = false;
        Hub.ignoreLowBattery = false;
        batteryNow(c.battery);
        usbBatteryTicker.run();
        if (c.clockWrong()) usbClockAsk(c);
    }

    /** Reads the battery on the cable every minute while it's plugged in. */
    private final Runnable usbBatteryTicker = new Runnable() {
        public void run() {
            ui.removeCallbacks(this);
            final UsbCamera c = Hub.usb;
            if (c == null) return;
            UsbCamera.io.execute(new Runnable() {
                public void run() {
                    c.refreshBattery();
                    ui.post(new Runnable() { public void run() { if (Hub.usb == c) { batteryNow(c.battery); pillText.setText(pillLabel()); } } });
                }
            });
            ui.postDelayed(this, 60000);
        }
    };

    /** Once per plug-in: the camera's clock is off, so offer to set it from the phone over the cable. */
    private void usbClockAsk(final UsbCamera c) {
        String off = howFar(c.clockOff);
        if (!c.clockSettable) {
            Page.tell(this, "The camera's clock is wrong", "It says " + c.clockText + ", " + off + " off. New photos get that date. The camera doesn't take a new time over the cable: on the camera, MENU > Setup (toolbox) > Date/Time Setup.");
            return;
        }
        Page.ask(this, "The camera's clock is wrong",
                "It says " + c.clockText + ", " + off + " off. New photos get that date. Set it to this phone's time?",
                "Set it", false, new Runnable() { public void run() { usbSetClock(c); } }, "Not now", null);
    }

    void usbSetClock(final UsbCamera c) {
        toast("Setting the camera's clock");
        UsbCamera.io.execute(new Runnable() {
            public void run() {
                final boolean ok = c.setClock();
                ui.post(new Runnable() {
                    public void run() {
                        if (ok) toast("Camera clock set: " + c.clockText);
                        else Page.tell(MainActivity.this, "Camera clock not set", "The camera didn't take the new time over the cable. On the camera: MENU > Setup (toolbox) > Date/Time Setup.");
                        if (usbPage != null) usbPage.refresh();
                    }
                });
            }
        });
    }

    private String usbText(UsbCamera c) {
        StringBuilder t = new StringBuilder("On USB");
        if (c.battery >= 0) t.append(", battery ").append(c.battery).append("%");
        if (c.free >= 0) t.append(String.format(Locale.US, ", card %.1f GB free", c.free / 1e9));
        return t.toString();
    }

    /** Unplugged (or turned off): back to Wi-Fi as usual. */
    void usbGone(UsbCamera c) {
        if (Hub.usb == c) Hub.usb = null;
        ui.removeCallbacks(usbBatteryTicker);
        Hub.cameraBattery = -1;
        cameraBattery = -1;
        final UsbCamera old = c;
        UsbCamera.io.execute(new Runnable() { public void run() { old.close(); } });
        reading = false;
        setConn(Ui.SECONDARY, "Not connected");
        refreshGrid();
        if (viewer != null) viewer.refresh();
        if (usbPage != null) usbPage.refresh();
        backToNormal();
    }

    /** Fills in missing small pictures beside the USB queue, so deletes, battery and installs don't wait. */
    private void usbThumbs(final UsbCamera c) {
        new Thread(new Runnable() {
            public void run() {
                c.thumbs(null);
                ui.post(new Runnable() { public void run() { refreshGrid(); } });
            }
        }, "usb-thumbs").start();
    }

    /** After deletes on the cable: read the card again once they've stopped coming. */
    private final Runnable usbRereadSoon = new Runnable() { public void run() { usbReread(); } };

    /** Reads the card on the cable again (after deleting, or when asked). */
    void usbReread() {
        final UsbCamera c = Hub.usb;
        if (c == null) return;
        setConn(Ui.MARKER, "Reading the card over USB");
        UsbCamera.io.execute(new Runnable() {
            public void run() {
                try {
                    c.readCard(MainActivity.this, store, null);
                } catch (Throwable ignored) {}
                usbThumbs(c);
                ui.post(new Runnable() {
                    public void run() {
                        libraryChanged();
                        if (Hub.usb == c) setConn(Ui.OK, usbText(c));
                        if (usbPage != null) usbPage.refresh();
                    }
                });
            }
        });
    }

    /** The kept lists changed (a card read over USB): show them. */
    void libraryChanged() {
        all = new ArrayList<Photo>(Library.loadAll(store));
        everListed = everListed || !all.isEmpty();
        refreshGrid();
        if (viewer != null) viewer.refresh();
        Culling.auto(this, all, stacks.values());
        Similar.scan(this, all);
    }

    void forgetCamera(String id) {
        if (id.equals(Hub.liveCam)) disconnectCamera();
        store.forgetCamera(id);
        Library.forget(id);
        Cameras.remove(store, id);
        all = new ArrayList<Photo>(Library.loadAll(store));
        selected.clear();
        refreshGrid();
        if (store.ssid() == null && all.isEmpty()) showGallery();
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
            toast("No camera update yet. Go online and check for updates");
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

    private TextView snackAction;
    private Runnable snackRun;

    /** The saved-shots note, with Open for the last one saved. */
    private void showSnack(String s) {
        showSnack(s, "Open", new Runnable() {
            public void run() { if (lastSaved != null) openInGallery(lastSaved, lastSavedMime); }
        });
    }

    /** A note over the dock with one action (none when action is null). */
    void showSnack(String s, String action, Runnable r) {
        snackRun = r;
        snackAction.setText(action == null ? "" : action);
        snackAction.setVisibility(action == null ? View.GONE : View.VISIBLE);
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
        if (req == REQ_DELETE) {
            List<Photo> picked = deletePending;
            Runnable after = deleteAfter;
            deletePending = null;
            deleteAfter = null;
            if (picked != null) {
                if (res == RESULT_OK) for (Photo p : picked) // Android deleted them
                    for (String ext : new String[] { "JPG", "ARW" }) {
                        Uri u = store.importedUri(p.id + "." + ext);
                        if (u != null && (PhoneShots.is(p) || !thumbs.exists(u))) store.forgetImported(p.id + "." + ext);
                    }
                phoneDeleted(picked, after);
            }
            return;
        }
        if (req == PhoneShots.REQ) {
            if (res != RESULT_OK || data == null) return;
            final Intent d = data;
            new Thread(new Runnable() {
                public void run() {
                    final int n = PhoneShots.add(MainActivity.this, d);
                    ui.post(new Runnable() {
                        public void run() {
                            all = new ArrayList<Photo>(Library.loadAll(store));
                            refreshGrid();
                            toast(n == 0 ? "Already in the library" : n + (n == 1 ? " photo" : " photos") + " from this phone added. Filter: From this phone");
                        }
                    });
                }
            }, "phone-shots").start();
            return;
        }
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
