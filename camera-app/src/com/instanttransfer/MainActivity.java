package com.instanttransfer;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import com.sony.wifi.direct.DirectConfiguration;
import com.sony.wifi.direct.DirectManager;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Camera side of AlphaLink: a plain status screen (no live view).
 * - Starts the camera's own Wi-Fi network (Wi-Fi Direct group owner, 192.168.122.1),
 *   the same DIRECT-xxxx network Sony's NFC tag points phones to.
 * - Serves photos to the phone app (PhotoServer).
 *
 * Keys: Trash = exit. Must stay Android 2.3 (API 10) compatible: build.sh checks it.
 */
public class MainActivity extends Activity implements PhotoServer.Listener, FastSender.Listener {
    // Sony ScalarInput scan codes (values from OpenMemories-Framework stubs)
    private static final int KEY_DELETE = 595;
    private static final int KEY_SK2 = 513;
    private static final int KEY_UP = 103;
    private static final int KEY_DISP = 608;

    private static final String CAMERA_IP = "192.168.122.1";
    private static final long SCAN_INTERVAL_MS = 2000;

    private StatusScreen screen;

    private WifiManager wifiManager;
    private DirectManager directManager;
    private CardScanner scanner;
    private PhotoServer server;
    private FastSender fast;

    private HandlerThread scanThread;
    private Handler scanHandler;
    private final Handler ui = new Handler();
    /**
     * Every call into the camera's Wi-Fi runs here, never on the screen's thread: when the
     * camera's Wi-Fi system hangs (it can, waiting on an address), the screen and keys still work.
     */
    private static Handler wifi;
    private static volatile long wifiBusySince; // a Wi-Fi call started and hasn't come back

    private static synchronized Handler wifi() {
        if (wifi == null) {
            HandlerThread t = new HandlerThread("wifi");
            t.start();
            wifi = new Handler(t.getLooper());
        }
        return wifi;
    }

    /** Runs r on the Wi-Fi thread, marking it busy meanwhile. */
    private static void onWifi(final Runnable r) {
        wifi().post(new Runnable() {
            public void run() {
                wifiBusySince = System.currentTimeMillis();
                try { r.run(); } catch (Throwable t) { Log.e("wifi task", t); } finally { wifiBusySince = 0; }
            }
        });
    }

    /** Says so on screen when the camera's Wi-Fi stops answering. */
    private final Runnable wifiWatch = new Runnable() {
        public void run() {
            long b = wifiBusySince;
            if (b != 0 && System.currentTimeMillis() - b > 12000) {
                final long secs = (System.currentTimeMillis() - b) / 1000;
                screen.setStatus(StatusScreen.BAD, "The camera's Wi-Fi isn't answering (" + secs + " s). Trash: exit. If it lasts, switch the camera off; take the battery out if it won't");
                wifiStuck = true;
            } else if (wifiStuck && b == 0) {
                wifiStuck = false;
                refresh();
            }
            ui.postDelayed(this, 2000);
        }
    };
    private boolean wifiStuck;

    private String ssid = "";
    private String key = "";
    private String phone = "Not connected";
    private String last = "";
    private String problem = null;      // camera-side issue shown in red
    private boolean phoneConnected;
    private boolean everConnected;
    private int sentThisSession;
    private String sending;             // file being sent right now
    private float sendProgress = -1;
    private long lastSentAt;
    private volatile boolean groupUp = false;
    private volatile boolean background = false;   // switched to the saved network for the background probe
    private volatile String backgroundText;
    private volatile int backgroundColor = StatusScreen.WAIT;
    private int groupAttempts = 0;

    /**
     * Keeps trying until the camera's Wi-Fi is up. Needed because the "enabled" broadcast never
     * comes if Wi-Fi Direct was already on (e.g. when One-touch (NFC) launched this app).
     */
    private final Runnable groupWatchdog = new Runnable() {
        public void run() {
            if (groupUp || background || !phoneMode)
                return;
            wifiBusySince = System.currentTimeMillis();
            try {
                if (directManager.isDirectEnabled()) {
                    DirectConfiguration cur = null;
                    try {
                        cur = directManager.getCurrentConfiguration();
                    } catch (Throwable ignored) {}
                    if (cur != null && cur.getSsid() != null && cur.getPreSharedKey() != null && groupAttempts > 0) {
                        groupReady(cur);
                        return;
                    }
                    groupAttempts++;
                    if (groupAttempts % 4 == 0) {
                        Log.i("Group still not up, resetting");
                        directManager.removeGroup();
                    }
                    startGroup();
                } else {
                    directManager.setDirectEnabled(true);
                }
            } catch (Throwable t) {
                Log.e("watchdog", t);
            }
            wifiBusySince = 0;
            if (phoneMode) wifi().postDelayed(this, 3000);
        }
    };

    private void groupReady(DirectConfiguration c) {
        groupUp = true;
        problem = null;
        ssid = c.getSsid();
        key = c.getPreSharedKey();
        Log.i("Wi-Fi up: " + ssid);
        refresh();
    }

    private final BroadcastReceiver directReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String a = intent.getAction();
            if (background) return;
            if (DirectManager.DIRECT_STATE_CHANGED_ACTION.equals(a)) {
                int state = intent.getIntExtra(DirectManager.EXTRA_DIRECT_STATE, DirectManager.DIRECT_STATE_UNKNOWN);
                if (state == DirectManager.DIRECT_STATE_ENABLED)
                    onWifi(new Runnable() { public void run() { startGroup(); } });
            } else if (DirectManager.GROUP_CREATE_SUCCESS_ACTION.equals(a)) {
                DirectConfiguration c = (DirectConfiguration) intent.getParcelableExtra(DirectManager.EXTRA_DIRECT_CONFIG);
                if (c != null)
                    groupReady(c);
                else
                    groupUp = true;
                refresh();
            } else if (DirectManager.GROUP_CREATE_FAILURE_ACTION.equals(a)) {
                problem = "Wi-Fi didn't start, retrying";
                groupUp = false;
                refresh();
            } else if (DirectManager.STA_CONNECTED_ACTION.equals(a)) {
                phoneConnected = true;
                everConnected = true;
                phone = "Connected";
                refresh();
            } else if (DirectManager.STA_DISCONNECTED_ACTION.equals(a)) {
                phoneConnected = false;
                phone = "Disconnected";
                sending = null;
                refresh();
            }
        }
    };

    /**
     * Finds every shot's thumbnail and preview once, newest first, in the background, so the
     * phone's gallery fills in quickly instead of waiting on header parsing per request.
     */
    private void warmUp() {
        final java.util.List<CardScanner.Shot> shots = new java.util.ArrayList<CardScanner.Shot>(scanner.getShots());
        Thread t = new Thread(new Runnable() {
            public void run() {
                long t0 = System.currentTimeMillis();
                for (CardScanner.Shot s : shots) {
                    if (Thread.interrupted()) return;
                    EmbeddedJpeg.find(s.jpg != null ? s.jpg : s.raw);
                }
                Log.i("Previews indexed for " + shots.size() + " shots in " + (System.currentTimeMillis() - t0) + " ms");
            }
        }, "warm-up");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    /** Battery level for the phone's status line, if the camera reports it to apps at all. */
    private final Runnable batteryTicker = new Runnable() {
        public void run() {
            try {
                Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (b != null) {
                    int level = b.getIntExtra("level", -1), scale = b.getIntExtra("scale", 100);
                    server.battery = level >= 0 && scale > 0 ? level * 100 / scale : -1;
                }
            } catch (Throwable t) {
                server.battery = -1;
            }
            ui.postDelayed(this, 30000);
        }
    };

    /** A random id made once per camera, so the phone can tell two cameras apart. */
    private String cameraId() {
        android.content.SharedPreferences p = getSharedPreferences("alphalink", 0);
        String id = p.getString("cameraId", null);
        if (id == null) {
            byte[] b = new byte[4];
            new java.security.SecureRandom().nextBytes(b);
            id = String.format(Locale.US, "%02x%02x%02x%02x", b[0], b[1], b[2], b[3]);
            p.edit().putString("cameraId", id).commit();
        }
        return id;
    }

    // ---------------------------------------------------------------- battery

    /** Minutes without any request from the phone before AlphaLink closes and Wi-Fi goes off. */
    private static final int IDLE_MINUTES = 10, IDLE_MINUTES_LOW = 3;

    /**
     * Auto power-off is held off while AlphaLink runs, so an idle session closes itself instead:
     * after 10 minutes with no phone request (3 when the battery is under 20%).
     */
    private final Runnable idleCheck = new Runnable() {
        public void run() {
            int b = server.battery;
            long limit = (b >= 0 && b < 20 ? IDLE_MINUTES_LOW : IDLE_MINUTES) * 60000L;
            if (sending == null && System.currentTimeMillis() - server.lastRequestAt > limit) {
                Log.i("Idle for " + limit / 60000 + " min: closing");
                finish();
                return;
            }
            ui.postDelayed(this, 30000);
        }
    };

    private boolean dimmed;

    /** The screen dims while files move (nobody watches it then) and comes back after. */
    private void setDim(boolean on) {
        if (on == dimmed) return;
        dimmed = on;
        try {
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = on ? 0.05f : -1f;
            getWindow().setAttributes(lp);
        } catch (Throwable ignored) {}
    }

    private final Runnable undim = new Runnable() {
        public void run() { setDim(false); }
    };

    /** Reads the card once; retries only if it wasn't readable yet. */
    private final Runnable scanLoop = new Runnable() {
        public void run() {
            try {
                if (scanner.scan()) {
                    refresh();
                    warmUp();
                    return;
                }
            } catch (Throwable t) {
                Log.e("scan failed", t);
            }
            scanHandler.postDelayed(this, SCAN_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        screen = new StatusScreen(this);
        setContentView(screen.view());
        Guard.install(getFilesDir(), true); // also done by App; here in case the system skipped it
        Guard.onScreenError = new Runnable() {
            public void run() {
                problem = null;
                last = "Error caught: " + Guard.last();
                screen.setStatus(StatusScreen.BAD, "AlphaLink hit a problem and kept going. Trash: exit");
                screen.setActivity(last, -1);
            }
        };

        wifiManager = (WifiManager) getSystemService(Context.WIFI_SERVICE);
        directManager = (DirectManager) getSystemService(DirectManager.WIFI_DIRECT_SERVICE);
        scanner = new CardScanner();
        server = new PhotoServer(scanner, this);
        fast = new FastSender(scanner, this);
        server.ctx = getApplicationContext();
        server.cameraId = cameraId();
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            server.appVersion = pi.versionCode;
            server.appVersionName = pi.versionName;
            Updater.checkInstalled(this, pi.versionCode);
        } catch (Exception ignored) {}
        server.onNetwork = new PhotoServer.Network() {
            public boolean use(String ssid, String pass, String ip, String gw, String mask) {
                getSharedPreferences("alphalink", 0).edit().putString("bgSsid", ssid).putString("bgPass", pass)
                        .putString("bgIp", ip).putString("bgGw", gw).putString("bgMask", mask).commit();
                Log.i("Send as you shoot: joining " + ssid);
                ui.postDelayed(new Runnable() { public void run() { goBackground(); } }, 1500); // let the answer reach the phone first
                return true;
            }
        };
        server.launcher = new Updater.Launcher() {
            public void launch(final Intent intent) {
                // a moment for the answer to reach the phone: the installer's screen turns Wi-Fi off
                ui.postDelayed(new Runnable() {
                    public void run() {
                        try {
                            startActivityForResult(intent, REQ_UPDATE);
                        } catch (Throwable t) {
                            Log.e("installer didn't open", t);
                            Updater.finished(MainActivity.this, -100);
                            last = "The camera's installer didn't open";
                            refresh();
                        }
                    }
                }, 1500);
            }
        };
    }

    private static final int REQ_UPDATE = 7;

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQ_UPDATE) return;
        int code = data != null ? data.getIntExtra(Updater.RESULT_EXTRA, 1) : 1;
        Log.i("installer result " + code + " (activity result " + result + ")");
        Updater.finished(this, code);
        if (code != 0) last = code < 0 ? "Update not installed: " + Updater.installerError(code) : "Update cancelled";
    }

    @Override
    protected void onResume() {
        super.onResume();
        notifyAppInfo();
        setAutoPowerOff(false);

        getSharedPreferences("alphalink", 0).edit().putBoolean("background", false).commit(); // parked for now
        if (getSharedPreferences("alphalink", 0).getBoolean("background", false)) {
            // Background mode, the way OpenMemories Tweak does it: plain Wi-Fi on, no direct mode at all.
            background = true;
            groupUp = true;
            joinSaved(false);
            refresh();
            return;
        }
        background = false;
        resumed = true;
        ui.removeCallbacks(wifiWatch);
        ui.post(wifiWatch);
        screen.setStatus(StatusScreen.WAIT, "Starting Wi-Fi");
        // Never wait on the screen's thread: the camera can't even switch off while it's stuck
        new Thread(new Runnable() {
            public void run() {
                if (Background.info() != null) { // phone mode needs the ports: end Send as you shoot first
                    ui.post(new Runnable() { public void run() { screen.setStatus(StatusScreen.WAIT, "Ending Send as you shoot"); } });
                    Background.stopAndWait();
                }
                wifiBusySince = System.currentTimeMillis();
                leaveGivenNetwork();
                wifiBusySince = 0;
                ui.post(new Runnable() {
                    public void run() { if (resumed && !phoneMode) startPhoneMode(); }
                });
            }
        }, "resume").start();
    }

    private volatile boolean resumed;
    private volatile boolean phoneMode; // startPhoneMode ran and onPause has to undo it

    /**
     * A fixed address on the phone's hotspot, so the camera never asks for one: asking (DHCP)
     * can hang the camera's whole Wi-Fi when the hotspot doesn't answer. Null: back to asking.
     * Android 2.3 keeps one such setting for every network.
     */
    private void staticIp(String ip, String gw, String mask) {
        try {
            android.content.ContentResolver cr = getContentResolver();
            boolean on = ip != null && gw != null && mask != null;
            if (on) {
                android.provider.Settings.System.putString(cr, android.provider.Settings.System.WIFI_STATIC_IP, ip);
                android.provider.Settings.System.putString(cr, android.provider.Settings.System.WIFI_STATIC_GATEWAY, gw);
                android.provider.Settings.System.putString(cr, android.provider.Settings.System.WIFI_STATIC_NETMASK, mask);
                android.provider.Settings.System.putString(cr, android.provider.Settings.System.WIFI_STATIC_DNS1, gw);
            }
            int was = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.WIFI_USE_STATIC_IP, 0);
            if (on || was != 0) {
                android.provider.Settings.System.putInt(cr, android.provider.Settings.System.WIFI_USE_STATIC_IP, on ? 1 : 0);
                Log.i(on ? "Fixed address " + ip + " via " + gw : "Fixed address off");
            }
        } catch (Throwable t) {
            Log.e("staticIp", t);
        }
    }

    /** Leaves the network Send as you shoot joined, so the camera's own Wi-Fi can start. */
    private void leaveGivenNetwork() {
        try {
            staticIp(null, null, null);
            String given = getSharedPreferences("alphalink", 0).getString("bgSsid", null);
            if (given == null || wifiManager.getWifiState() != WifiManager.WIFI_STATE_ENABLED) return;
            java.util.List<android.net.wifi.WifiConfiguration> nets = wifiManager.getConfiguredNetworks();
            if (nets != null) for (android.net.wifi.WifiConfiguration n : nets)
                if (("\"" + given + "\"").equals(n.SSID)) wifiManager.disableNetwork(n.networkId);
            wifiManager.disconnect();
        } catch (Throwable t) {
            Log.e("leaveGivenNetwork", t);
        }
    }

    private void startPhoneMode() {
        phoneMode = true;
        IntentFilter f = new IntentFilter();
        f.addAction(DirectManager.DIRECT_STATE_CHANGED_ACTION);
        f.addAction(DirectManager.GROUP_CREATE_SUCCESS_ACTION);
        f.addAction(DirectManager.GROUP_CREATE_FAILURE_ACTION);
        f.addAction(DirectManager.STA_CONNECTED_ACTION);
        f.addAction(DirectManager.STA_DISCONNECTED_ACTION);
        registerReceiver(directReceiver, f);
        groupUp = false;
        groupAttempts = 0;
        onWifi(new Runnable() {
            public void run() {
                wifiManager.setWifiEnabled(true);
                directManager.setDirectEnabled(true);
            }
        });
        wifi().postDelayed(groupWatchdog, 2500);

        try {
            server.start();
            fast.start();
        } catch (IOException e) {
            Log.e("server start failed", e);
            last = "Server error: " + e.getMessage();
        }

        ui.post(batteryTicker);
        server.lastRequestAt = System.currentTimeMillis();
        ui.postDelayed(idleCheck, 60000);

        scanThread = new HandlerThread("card-scan");
        scanThread.start();
        scanHandler = new Handler(scanThread.getLooper());
        scanHandler.post(scanLoop);

        refresh();
    }

    @Override
    protected void onDestroy() {
        Guard.onScreenError = null;
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        if (!phoneMode) { // still ending Send as you shoot, or started in background mode: nothing to undo
            setAutoPowerOff(true);
            return;
        }
        phoneMode = false;
        wifi().removeCallbacks(groupWatchdog);
        ui.removeCallbacks(batteryTicker);
        ui.removeCallbacks(idleCheck);
        ui.removeCallbacks(undim);
        setDim(false);
        if (scanHandler != null) scanHandler.removeCallbacks(scanLoop);
        if (scanThread != null) scanThread.quit();
        Guard.run("server stop", new Runnable() { public void run() { server.stop(); fast.stop(); } });
        try { unregisterReceiver(directReceiver); } catch (Throwable ignored) {} // not registered if phone mode failed half-way
        if (!background) onWifi(new Runnable() {
            public void run() {
                directManager.setDirectEnabled(false);
                wifiManager.setWifiEnabled(false);
            }
        }); // background: Wi-Fi stays on the saved network for alphalinkd
        setAutoPowerOff(true);
    }

    private void startGroup() {
        if (groupUp)
            return;
        List configs = directManager.getConfigurations();
        if (configs == null || configs.isEmpty()) {
            problem = "No Wi-Fi setup yet: run Send to Smartphone once";
            refresh();
            return;
        }
        DirectConfiguration c = (DirectConfiguration) configs.get(configs.size() - 1);
        repairNetworks(c);
        Log.i("Starting group " + c.getSsid());
        directManager.startGo(c.getNetworkId());
    }

    /**
     * The camera's own network is one of the saved networks. Joining another one used to switch
     * all the others off with it, so the camera said Ready while its Wi-Fi never came up. Turns
     * it back on, and turns off the network Send as you shoot added so it isn't chased.
     */
    private void repairNetworks(DirectConfiguration d) {
        try {
            String given = getSharedPreferences("alphalink", 0).getString("bgSsid", null);
            java.util.List<android.net.wifi.WifiConfiguration> nets = wifiManager.getConfiguredNetworks();
            if (nets == null) return;
            boolean changed = false;
            String own = d.getSsid();
            for (android.net.wifi.WifiConfiguration n : nets) {
                String s = n.SSID == null ? "" : n.SSID.replace("\"", "");
                boolean mine = n.networkId == d.getNetworkId() || s.startsWith("DIRECT-") || (own != null && s.equals(own));
                boolean off = n.status == android.net.wifi.WifiConfiguration.Status.DISABLED;
                if (mine && off) {
                    wifiManager.enableNetwork(n.networkId, false);
                    Log.i("Re-enabled the camera's own network " + s + " (" + n.networkId + ")");
                    changed = true;
                } else if (!mine && !off && given != null && s.equals(given)) {
                    wifiManager.disableNetwork(n.networkId);
                    Log.i("Disabled the Send as you shoot network " + s);
                    changed = true;
                }
            }
            if (changed) wifiManager.saveConfiguration();
        } catch (Throwable t) {
            Log.e("repairNetworks", t);
        }
    }

    // ---------------------------------------------------------------- background probe

    private void bg(int color, String text) {
        backgroundColor = color;
        backgroundText = text;
        Log.i("Background: " + text);
        refresh();
    }

    /**
     * Leaves the phone's direct Wi-Fi, joins the camera's saved network (Menu > Wireless >
     * Access Point Settings) and starts alphalinkd, showing each step on screen.
     */
    private void goBackground() {
        getSharedPreferences("alphalink", 0).edit().putBoolean("background", true).commit();
        background = true;
        wifi().removeCallbacks(groupWatchdog);
        server.stop();
        fast.stop();
        joinSaved(true);
    }

    /**
     * Joins the network saved in the camera's Wi-Fi settings and starts alphalinkd. Coming from
     * direct mode it first switches that off; started fresh it only turns Wi-Fi on, like Tweak.
     */
    private void joinSaved(final boolean fromDirect) {
        bg(StatusScreen.WAIT, fromDirect ? "Switching to background mode" : "Background mode: turning Wi-Fi on");
        ui.removeCallbacks(wifiWatch);
        ui.post(wifiWatch);
        new Thread(new Runnable() {
            public void run() {
                try {
                    android.content.SharedPreferences p0 = getSharedPreferences("alphalink", 0);
                    staticIp(p0.getString("bgIp", null), p0.getString("bgGw", null), p0.getString("bgMask", null));
                    wifiBusySince = System.currentTimeMillis();
                    if (fromDirect || directManager.isDirectEnabled()) {
                        try { directManager.removeGroup(); } catch (Throwable ignored) {}
                        directManager.setDirectEnabled(false);
                        for (int i = 0; i < 50 && directManager.isDirectEnabled(); i++) SystemClock.sleep(100);
                        wifiManager.setWifiEnabled(false);
                        for (int i = 0; i < 50 && wifiManager.getWifiState() != WifiManager.WIFI_STATE_DISABLED; i++) SystemClock.sleep(100);
                    }
                    wifiManager.setWifiEnabled(true);
                    for (int i = 0; i < 100 && wifiManager.getWifiState() != WifiManager.WIFI_STATE_ENABLED; i++) SystemClock.sleep(100);
                    if (wifiManager.getWifiState() != WifiManager.WIFI_STATE_ENABLED) {
                        bg(StatusScreen.BAD, "Wi-Fi didn't turn on (state " + wifiManager.getWifiState() + ")");
                        return;
                    }

                    // The network the phone gave (Send as you shoot): save it, replacing an older copy
                    android.content.SharedPreferences prefs = getSharedPreferences("alphalink", 0);
                    String given = prefs.getString("bgSsid", null), givenPass = prefs.getString("bgPass", null);
                    int givenId = -1;
                    if (given != null && givenPass != null) {
                        String q = "\"" + given + "\"";
                        int top = 0;
                        java.util.List<android.net.wifi.WifiConfiguration> old = wifiManager.getConfiguredNetworks();
                        if (old != null) for (android.net.wifi.WifiConfiguration c : old) {
                            if (q.equals(c.SSID)) wifiManager.removeNetwork(c.networkId);
                            else top = Math.max(top, c.priority);
                        }
                        android.net.wifi.WifiConfiguration nc = new android.net.wifi.WifiConfiguration();
                        nc.SSID = q;
                        nc.preSharedKey = "\"" + givenPass + "\"";
                        nc.allowedKeyManagement.set(android.net.wifi.WifiConfiguration.KeyMgmt.WPA_PSK);
                        nc.priority = top + 1;
                        givenId = wifiManager.addNetwork(nc);
                        wifiManager.saveConfiguration();
                        if (givenId >= 0) wifiManager.enableNetwork(givenId, true); // only this one: else the camera may pick another saved network (its own comes back in repairNetworks)
                        Log.i("Saved " + given + " as network " + givenId);
                    }

                    // Direct mode leaves the saved networks disabled: pick one and connect explicitly.
                    java.util.List<android.net.wifi.WifiConfiguration> saved = wifiManager.getConfiguredNetworks();
                    if (saved == null || saved.isEmpty()) {
                        bg(StatusScreen.BAD, "No saved network. Add one in Menu > Wireless > Access Point Settings");
                        return;
                    }
                    android.net.wifi.WifiConfiguration best = null;
                    for (android.net.wifi.WifiConfiguration c : saved) {
                        Log.i("Saved network " + c.SSID + " id " + c.networkId + " priority " + c.priority + " status " + c.status);
                        if (c.networkId == givenId) { best = c; break; }
                        if (best == null || c.priority > best.priority) best = c;
                    }
                    final android.net.wifi.WifiConfiguration chosen = best;
                    String name = best.SSID == null ? "saved network" : best.SSID.replace("\"", "");

                    android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
                    boolean joined = false;
                    String state = "";
                    int completedFor = 0, handshakeFor = 0;
                    for (int s = 0; s < 60 && !joined; s++) {
                        wifiBusySince = System.currentTimeMillis();
                        android.net.wifi.WifiInfo now = wifiManager.getConnectionInfo();
                        wifiBusySince = 0;
                        String on = now == null || now.getSSID() == null ? "" : now.getSSID().replace("\"", "");
                        boolean right = given == null || on.equals(given);
                        joined = now != null && now.getIpAddress() != 0 && right; // on the phone's network, with an address
                        if (now != null && now.getIpAddress() != 0 && !right && s % 5 == 0) { // another saved network: back to the phone's
                            Log.i("On " + on + " instead of " + given + ": switching");
                            wifiManager.enableNetwork(chosen.networkId, true);
                            wifiManager.reconnect();
                        }
                        if (!joined) {
                            state = now == null ? "?" : String.valueOf(now.getSupplicantState());
                            boolean done = "COMPLETED".equals(state);
                            completedFor = done ? completedFor + 1 : 0;
                            bg(StatusScreen.WAIT, "Joining " + name + "  " + s + " s  (" + (done ? "joined, waiting for an address from the phone" : state) + ")");
                            boolean shake = state.endsWith("_HANDSHAKE");
                            handshakeFor = shake ? handshakeFor + 1 : 0;
                            if (handshakeFor == 8 || handshakeFor == 20 || handshakeFor == 35) { // the password exchange stalled: start it over
                                Log.i("Stuck in " + state + " for " + handshakeFor + " s: disconnecting and joining again");
                                wifiManager.disconnect();
                                SystemClock.sleep(500);
                                wifiManager.enableNetwork(chosen.networkId, true);
                                wifiManager.reconnect();
                            }
                            if (completedFor == 12 || completedFor == 30) { // joined but no address: ask again
                                Log.i("No address after " + completedFor + " s: reassociating");
                                wifiManager.reassociate();
                            }
                            if (s == 20) { // not joined by itself: enable the saved networks and push the best one
                                wifiManager.enableNetwork(chosen.networkId, true);
                                wifiManager.reconnect();
                            }
                            SystemClock.sleep(1000);
                        }
                    }
                    if (!joined) {
                        boolean visible = false;
                        java.util.List<android.net.wifi.ScanResult> seen = wifiManager.getScanResults();
                        if (seen != null) for (android.net.wifi.ScanResult r : seen) if (name.equals(r.SSID)) visible = true;
                        bg(StatusScreen.BAD, "Couldn't join " + name + ". Last state " + state + ", " + saved.size()
                                + " saved, " + (visible ? "network in range" : "network not seen")
                                + ". Trash: exit, then connect the phone again");
                        return;
                    }
                    wifiBusySince = 0;
                    android.net.wifi.WifiInfo wi = wifiManager.getConnectionInfo();
                    int ip = wi.getIpAddress();
                    String addr = (ip & 0xFF) + "." + (ip >> 8 & 0xFF) + "." + (ip >> 16 & 0xFF) + "." + (ip >> 24 & 0xFF);
                    int idle = getSharedPreferences("alphalink", 0).getInt("idleMinutes", 10);
                    // the phone, as far as this network says: its router and its DHCP server
                    android.net.DhcpInfo dh = wifiManager.getDhcpInfo();
                    java.util.LinkedHashSet<String> phones = new java.util.LinkedHashSet<String>();
                    if (dh != null) for (int a : new int[] { dh.gateway, dh.serverAddress })
                        if (a != 0) phones.add((a & 0xFF) + "." + (a >> 8 & 0xFF) + "." + (a >> 16 & 0xFF) + "." + (a >> 24 & 0xFF));
                    StringBuilder ps = new StringBuilder();
                    for (String p : phones) ps.append(ps.length() > 0 ? "," : "").append(p);
                    String r = Background.start(MainActivity.this, idle, ps.toString());
                    boolean ok = r.startsWith("started") || r.startsWith("already");
                    if (!ok) {
                        bg(StatusScreen.BAD, "Background " + r);
                        return;
                    }
                    // can the phone hear us? It listens while Send as you shoot waits for the camera
                    String heard = null, why = null;
                    for (String p : phones) {
                        String w = BackgroundMain.helloWhy(p, "test");
                        if (w == null) { heard = p; break; }
                        if (why == null) why = w;
                    }
                    bg(heard != null ? StatusScreen.OK : StatusScreen.BAD, heard != null
                            ? "Send as you shoot on  " + wi.getSSID() + "  " + addr + ". Phone found. Back to shooting: new shots go to the phone"
                            : "On " + wi.getSSID() + " (" + addr + ") but the phone didn't answer" + (phones.isEmpty() ? " (no router address)" : " at " + ps + ": " + why)
                              + ". Is AlphaLink open on the phone? Leaving in 10 s");
                    if (fromDirect) ui.postDelayed(new Runnable() { public void run() { finish(); } }, heard != null ? 3000 : 10000);
                } catch (Throwable t) {
                    Log.e("background switch failed", t);
                    bg(StatusScreen.BAD, "Background failed: " + t.getMessage());
                }
            }
        }, "background").start();
    }

    // ---------------------------------------------------------------- keys

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int sc = event.getScanCode();
        if (sc == KEY_DELETE || sc == KEY_SK2)
            return true;
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int sc = event.getScanCode();
        if (sc == KEY_DELETE || sc == KEY_SK2) {
            finish();
            return true;
        }
        if (sc == KEY_DISP && false) { // background mode parked: pick the network, in the camera's own Wi-Fi settings (as Tweak does)
            wifiManager.setWifiEnabled(true);
            try {
                startActivity(new Intent("com.sony.scalar.app.wifisettings.WifiSettings"));
            } catch (Throwable t) {
                Log.e("wifi settings", t);
            }
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    // ---------------------------------------------------------------- server callbacks

    public void onTransfer(String name, long bytes, long millis, boolean compressed) {
        double mb = bytes / 1048576.0;
        double mbps = millis > 0 ? mb / (millis / 1000.0) : 0;
        last = String.format(Locale.US, "%s, %.1f MB at %.1f MB/s", name, mb, mbps);
        sentThisSession++;
        sending = null;
        sendProgress = -1;
        lastSentAt = System.currentTimeMillis();
        refresh();
        ui.postDelayed(new Runnable() { public void run() { refresh(); } }, 4100);
    }

    public void onStopped(String name) {
        if (name.equals(sending)) {
            sending = null;
            sendProgress = -1;
            refresh();
        }
    }

    public void onSending(String name, long sent, long total) {
        server.lastRequestAt = System.currentTimeMillis();
        ui.removeCallbacks(undim);
        if (!dimmed) ui.post(new Runnable() { public void run() { setDim(true); } });
        ui.postDelayed(undim, 4000);
        sending = name;
        sendProgress = total > 0 ? sent / (float) total : -1;
        refresh();
    }

    public void onClient(String address) {
        if (!phoneConnected) {
            phoneConnected = true;
            everConnected = true;
            phone = "Connected, " + address;
            refresh();
        }
    }

    /** Renders the screen from the current state. Wording matches the design proposal. */
    private void refresh() {
        ui.post(new Runnable() {
            public void run() {
                if (background) {
                    screen.setStatus(backgroundColor, backgroundText);
                    screen.setActivity("Trash: exit and shoot", -1);
                    return;
                }
                if (problem != null && !groupUp)
                    screen.setStatus(StatusScreen.BAD, problem + ". Airplane Mode must be off");
                else if (!groupUp)
                    screen.setStatus(StatusScreen.WAIT, "Starting Wi-Fi");
                else if (phoneConnected)
                    screen.setStatus(StatusScreen.OK, "Phone connected");
                else if (everConnected)
                    screen.setStatus(StatusScreen.WAIT, "Phone disconnected");
                else
                    screen.setStatus(StatusScreen.WAIT, "Ready. Open AlphaLink on the phone");
                screen.setWifi(groupUp ? ssid : "", key);
                if (phoneConnected && sending != null)
                    screen.setActivity("Sending " + sending + "   " + Math.round(Math.max(0, sendProgress) * 100) + "%", sendProgress);
                else if (sentThisSession > 0)
                    screen.setActivity("Sent " + sentThisSession + " this session. Last: " + last, -1);
                else
                    screen.setActivity(null, -1);
                screen.setFooter(scanner.getShots().size());
            }
        });
    }

    // ---------------------------------------------------------------- Sony system plumbing

    private void setAutoPowerOff(boolean enable) {
        Intent intent = new Intent("com.android.server.DAConnectionManagerService.apo");
        intent.putExtra("apo_info", enable ? "APO/NORMAL" : "APO/NO");
        sendBroadcast(intent);
    }

    private void notifyAppInfo() {
        Intent intent = new Intent("com.android.server.DAConnectionManagerService.AppInfoReceive");
        intent.putExtra("package_name", getComponentName().getPackageName());
        intent.putExtra("class_name", getComponentName().getClassName());
        sendBroadcast(intent);
    }
}
