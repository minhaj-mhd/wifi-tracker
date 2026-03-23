package com.daily.wifitracker;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class TimeTrackerService extends Service {

    private static final String TAG = "WiFiTracker";

    // ── Public SharedPreferences keys (read by MainActivity) ─────────────────
    public static final String PREFS_NAME         = "TimeTrackerPrefs";
    public static final String KEY_IS_TRACKING    = "isTracking";
    public static final String KEY_SESSION_START  = "sessionStart";
    public static final String KEY_TOTAL_PAUSED   = "totalPaused";
    public static final String KEY_PAUSE_START    = "pauseStart";
    public static final String KEY_IS_PAUSED      = "isPaused";
    public static final String KEY_IS_AUTO_PAUSED = "isAutoPaused";
    public static final String KEY_TRACKED_SSID   = "trackedSSID";
    public static final String KEY_ELAPSED        = "elapsed";

    // ── Tuning constants ──────────────────────────────────────────────────────
    // WiFi "completely gone" path: checked every 1 second via isWifiConnected().
    // After WIFI_GONE_THRESHOLD consecutive seconds with no WiFi → auto-pause.
    private static final int WIFI_GONE_THRESHOLD = 10;   // 10 continuous seconds

    // "Wrong SSID" path: checked every SSID_CHECK_INTERVAL seconds (heavier call).
    // After WRONG_SSID_THRESHOLD failed checks → auto-pause.
    private static final int SSID_CHECK_INTERVAL  = 5;   // every 5 seconds
    private static final int WRONG_SSID_THRESHOLD = 1;   // 1 × 5s = 5 seconds

    // ── State ────────────────────────────────────────────────────────────────
    private SharedPreferences prefs;
    private Handler           handler;
    private Runnable          timerTick;
    private PowerManager.WakeLock wakeLock;
    private ConnectivityManager   connectivityManager;

    // Counters — both reset whenever we confirm we are on the correct WiFi.
    private int wifiGoneSecs    = 0; // seconds since WiFi disappeared entirely
    private int wrongSsidChecks = 0; // how many periodic SSID checks returned wrong SSID

    // Named Runnables so we can cancel them precisely (fixes bug #2)
    private Runnable pendingAvailableCheck = null;
    private Runnable pendingLostCheck      = null;

    // ── NetworkCallback ────────────────────────────────────────────────────────
    private final ConnectivityManager.NetworkCallback networkCallback =
            new ConnectivityManager.NetworkCallback() {

        @Override
        public void onAvailable(Network network) {
            Log.d(TAG, "onAvailable");
            // Cancel any previously scheduled "onAvailable" check to avoid stacking
            if (pendingAvailableCheck != null) handler.removeCallbacks(pendingAvailableCheck);
            pendingAvailableCheck = () -> {
                pendingAvailableCheck = null;
                wifiGoneSecs    = 0; // reset fast-path counter
                wrongSsidChecks = 0;
                checkWifiState("onAvailable");
            };
            // Delay 3s — SSID is NOT readable the instant this callback fires.
            // Android needs time to associate before WifiManager/NetworkCaps update.
            handler.postDelayed(pendingAvailableCheck, 3000);
        }

        @Override
        public void onLost(Network network) {
            Log.d(TAG, "onLost");
            // Cancel any stale "lost" check before scheduling new one
            if (pendingLostCheck != null) handler.removeCallbacks(pendingLostCheck);
            pendingLostCheck = () -> {
                pendingLostCheck = null;
                checkWifiState("onLost");
            };
            // Delay 2s — router/band-steering reconnects usually happen within 1-2s.
            // If WiFi comes back within 2s, onAvailable fires and cancels this via the
            // wifiGoneSecs reset in the timer loop.
            handler.postDelayed(pendingLostCheck, 2000);
        }

        // onCapabilitiesChanged intentionally NOT overridden.
        // It fires very frequently and queuing many checks causes unpredictable stacking.
        // The timer loop + onAvailable/onLost are sufficient.
    };

    // ── Service Lifecycle ─────────────────────────────────────────────────────

    @Override
    public void onCreate() {
        super.onCreate();
        prefs               = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        handler             = new Handler(Looper.getMainLooper());
        connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DailyWiFiTracker::Lock");
        if (!wakeLock.isHeld()) wakeLock.acquire();

        createNotificationChannel();

        NetworkRequest req = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build();
        try {
            connectivityManager.registerNetworkCallback(req, networkCallback);
        } catch (Exception e) {
            Log.e(TAG, "Failed to register NetworkCallback", e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = (intent != null && intent.getAction() != null) ? intent.getAction() : "";
        Log.d(TAG, "onStartCommand: " + action);

        switch (action) {

            case "START": {
                String ssid = intent.getStringExtra("ssid");
                if (ssid == null) ssid = "";
                resetCounters();
                SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd", Locale.getDefault());
                prefs.edit()
                        .putBoolean(KEY_IS_TRACKING,    true)
                        .putLong(KEY_SESSION_START,     System.currentTimeMillis())
                        .putLong(KEY_TOTAL_PAUSED,      0)
                        .putLong(KEY_PAUSE_START,       0)
                        .putBoolean(KEY_IS_PAUSED,      false)
                        .putBoolean(KEY_IS_AUTO_PAUSED, false)
                        .putString(KEY_TRACKED_SSID,    ssid)
                        .putLong(KEY_ELAPSED,           0)
                        .putString("lastDayTracked",    sdf.format(new Date()))
                        .apply();
                startForeground(1, buildNotification("WiFi Tracker Active", "Tracking: " + ssid));
                startTimer();
                break;
            }

            case "STOP":
                stopTimer();
                resetCounters();
                prefs.edit()
                        .putBoolean(KEY_IS_TRACKING, false)
                        .putBoolean(KEY_IS_PAUSED,   false)
                        .apply();
                stopForeground(true);
                stopSelf();
                break;

            case "PAUSE":
                if (!prefs.getBoolean(KEY_IS_PAUSED, false)) {
                    resetCounters();
                    prefs.edit()
                            .putBoolean(KEY_IS_PAUSED,      true)
                            .putBoolean(KEY_IS_AUTO_PAUSED, false)  // manual pause
                            .putLong(KEY_PAUSE_START,       System.currentTimeMillis())
                            .apply();
                    updateNotification("WiFi Tracker (Paused)", "Paused manually");
                }
                break;

            case "RESUME":
                doResume();
                break;

            default:
                // START_STICKY restart by OS — recover session if it was active
                if (prefs.getBoolean(KEY_IS_TRACKING, false)) {
                    String ssid = prefs.getString(KEY_TRACKED_SSID, "");
                    resetCounters();
                    startForeground(1, buildNotification("WiFi Tracker Resumed", "Tracking: " + ssid));
                    startTimer();
                    handler.postDelayed(() -> checkWifiState("os_restart"), 4000);
                }
                break;
        }

        return START_STICKY;
    }

    // ── Timer Loop ────────────────────────────────────────────────────────────
    // Runs every 1 second. Contains two WiFi check strategies:
    //   1. FAST PATH  — isWifiConnected() every second (cheap, no location needed)
    //                   Detects "no WiFi at all" quickly.
    //   2. FULL CHECK — getSSID() + comparison every SSID_CHECK_INTERVAL seconds
    //                   Detects "wrong SSID" cases.
    private void startTimer() {
        stopTimer();
        timerTick = new Runnable() {
            private int tick = 0;

            @Override
            public void run() {
                if (!prefs.getBoolean(KEY_IS_TRACKING, false)) return;

                boolean isPaused = prefs.getBoolean(KEY_IS_PAUSED, false);

                // ── Update elapsed time ──────────────────────────────────────
                if (!isPaused) {
                    long start   = prefs.getLong(KEY_SESSION_START, System.currentTimeMillis());
                    long paused  = prefs.getLong(KEY_TOTAL_PAUSED, 0);
                    long elapsed = (System.currentTimeMillis() - start - paused) / 1000;
                    prefs.edit().putLong(KEY_ELAPSED, elapsed).apply();

                    if (elapsed % 60 == 0 && elapsed > 0) {
                        String ssid = prefs.getString(KEY_TRACKED_SSID, "");
                        updateNotification("WiFi Tracker Active", ssid + "  ·  " + formatTime(elapsed));
                    }
                }

                // ── Day Rollover Logic ──────────────────────────────────────
                SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd", Locale.getDefault());
                String todayStr = sdf.format(new Date());
                String lastDay = prefs.getString("lastDayTracked", todayStr);

                if (!todayStr.equals(lastDay)) {
                    Log.d(TAG, "Day change detected. Rolling over session.");
                    String trackedSSID = prefs.getString(KEY_TRACKED_SSID, "");
                    
                    long start = prefs.getLong(KEY_SESSION_START, 0);
                    long totalPaused = prefs.getLong(KEY_TOTAL_PAUSED, 0);
                    long elapsed = (System.currentTimeMillis() - start - totalPaused) / 1000;
                    if (elapsed > 0) {
                        saveSessionToHistory(trackedSSID, elapsed, start);
                    }

                    prefs.edit()
                            .putString("lastDayTracked", todayStr)
                            .putLong(KEY_SESSION_START, System.currentTimeMillis())
                            .putLong(KEY_TOTAL_PAUSED, 0)
                            .putLong(KEY_PAUSE_START, isPaused ? System.currentTimeMillis() : 0)
                            .putLong(KEY_ELAPSED, 0)
                            .apply();

                    updateNotification("New Day", "New session started: " + trackedSSID);
                }

                // ── WiFi Checks ──────────────────────────────────────────────
                boolean wifiConnected = isWifiConnected();
                if (!wifiConnected) {
                    wifiGoneSecs++;
                    if (!isPaused && wifiGoneSecs >= WIFI_GONE_THRESHOLD) {
                        doAutoPause(prefs.getString(KEY_TRACKED_SSID, ""));
                        resetCounters();
                    }
                } else {
                    if (wifiGoneSecs > 0) {
                        wifiGoneSecs = 0;
                        handler.postDelayed(() -> checkWifiState("wifi_restored"), 2000);
                    }
                }

                tick++;
                if (tick % SSID_CHECK_INTERVAL == 0) {
                    checkWifiState("periodic_" + tick);
                }

                handler.postDelayed(this, 1000);
            }
        };
        handler.post(timerTick);
    }

    private void saveSessionToHistory(String ssid, long duration, long startTime) {
        try {
            JSONArray arr = new JSONArray(prefs.getString("sessions", "[]"));
            JSONObject s = new JSONObject();
            s.put("ssid", ssid);
            s.put("duration", duration);
            s.put("startTime", startTime);
            arr.put(s);
            prefs.edit().putString("sessions", arr.toString()).apply();
        } catch (Exception e) {
            Log.e(TAG, "Failed to save rollover session", e);
        }
    }

    private void stopTimer() {
        if (timerTick != null) {
            handler.removeCallbacks(timerTick);
            timerTick = null;
        }
    }

    // ── WiFi State Logic ──────────────────────────────────────────────────────
    private void checkWifiState(String reason) {
        if (!prefs.getBoolean(KEY_IS_TRACKING, false)) return;

        String  trackedSSID  = prefs.getString(KEY_TRACKED_SSID, "");
        boolean isPaused     = prefs.getBoolean(KEY_IS_PAUSED, false);
        boolean isAutoPaused = prefs.getBoolean(KEY_IS_AUTO_PAUSED, false);

        boolean wifiConnected = isWifiConnected();
        String  currentSSID   = wifiConnected ? getSSID() : null;

        Log.d(TAG, "checkWifi[" + reason + "] wifi=" + wifiConnected
                + " ssid=" + currentSSID + " tracked=" + trackedSSID
                + " wrongChecks=" + wrongSsidChecks + " paused=" + isPaused);

        if (currentSSID != null && currentSSID.equals(trackedSSID)) {
            // ✅ Correct WiFi confirmed — reset everything and resume if auto-paused
            resetCounters();
            if (isPaused && isAutoPaused) {
                Log.d(TAG, "Auto-resuming");
                doResume();
            }

        } else if (!wifiConnected) {
            // ❌ Not on WiFi at all — fast path (wifiGoneSecs) already handles this,
            // but we still increment here for onLost / periodic double-safety
            wrongSsidChecks = 0; // not "wrong ssid", just gone
            // Don't pause here — the fast path in the timer loop handles it within 10s

        } else if (currentSSID != null) {
            // ❌ WiFi connected but to WRONG network
            wrongSsidChecks++;
            Log.d(TAG, "Wrong SSID ('" + currentSSID + "'), wrongChecks=" + wrongSsidChecks);
            if (!isPaused && wrongSsidChecks >= WRONG_SSID_THRESHOLD) {
                Log.d(TAG, "Auto-pausing: wrong WiFi confirmed");
                doAutoPause(trackedSSID);
                resetCounters();
            }

        } else {
            // ⚠️ WiFi connected but SSID unreadable
            // To be strict ("track ONLY the single wifi"), we pause if we can't confirm.
            Log.d(TAG, "WiFi up but SSID unreadable — auto-pausing for safety");
            if (!isPaused) {
                doAutoPause(trackedSSID);
                resetCounters();
            }
        }
    }

    private void doAutoPause(String trackedSSID) {
        prefs.edit()
                .putBoolean(KEY_IS_PAUSED,      true)
                .putBoolean(KEY_IS_AUTO_PAUSED, true)
                .putLong(KEY_PAUSE_START,       System.currentTimeMillis())
                .apply();
        updateNotification("WiFi Tracker (Paused)", "Waiting for: " + trackedSSID);
    }

    private void doResume() {
        long pauseStart  = prefs.getLong(KEY_PAUSE_START, 0);
        long pauseMs     = (pauseStart > 0) ? System.currentTimeMillis() - pauseStart : 0;
        long totalPaused = prefs.getLong(KEY_TOTAL_PAUSED, 0) + pauseMs;
        String ssid      = prefs.getString(KEY_TRACKED_SSID, "");
        resetCounters();

        prefs.edit()
                .putBoolean(KEY_IS_PAUSED,      false)
                .putBoolean(KEY_IS_AUTO_PAUSED, false)
                .putLong(KEY_TOTAL_PAUSED,      totalPaused)
                .putLong(KEY_PAUSE_START,       0)
                .apply();

        Log.d(TAG, "Resumed. pauseMs=" + pauseMs + " totalPaused=" + totalPaused);
        updateNotification("WiFi Tracker Active", "Tracking: " + ssid);
    }

    private void resetCounters() {
        wifiGoneSecs    = 0;
        wrongSsidChecks = 0;
    }

    // ── WiFi Helpers ──────────────────────────────────────────────────────────

    /** Checks if the active network uses WiFi transport. Fast — no location needed. */
    private boolean isWifiConnected() {
        try {
            Network active = connectivityManager.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = connectivityManager.getNetworkCapabilities(active);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Exception e) { return false; }
    }

    /**
     * Reads WiFi SSID using the best available API:
     *  - Android 12+: NetworkCapabilities.getTransportInfo() — NO location permission needed
     *  - Android 10/11: WifiManager.getConnectionInfo() — needs ACCESS_FINE_LOCATION
     */
    private String getSSID() {
        String ssid = null;

        // Method A: Android 12+ (API 31) — does not require location permission
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                Network active = connectivityManager.getActiveNetwork();
                if (active != null) {
                    NetworkCapabilities caps = connectivityManager.getNetworkCapabilities(active);
                    if (caps != null) {
                        WifiInfo wi = (WifiInfo) caps.getTransportInfo();
                        if (wi != null) ssid = cleanSSID(wi.getSSID());
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "SSID method A failed", e);
            }
        }

        // Method B: WifiManager fallback (Android 10/11 or if method A returned null)
        if (ssid == null) {
            try {
                WifiManager wm = (WifiManager) getApplicationContext()
                        .getSystemService(Context.WIFI_SERVICE);
                WifiInfo info = wm.getConnectionInfo();
                if (info != null) ssid = cleanSSID(info.getSSID());
            } catch (Exception e) {
                Log.w(TAG, "SSID method B failed", e);
            }
        }

        return ssid;
    }

    private String cleanSSID(String raw) {
        if (raw == null) return null;
        if (raw.startsWith("\"") && raw.endsWith("\"")) raw = raw.substring(1, raw.length() - 1);
        if (raw.isEmpty() || "<unknown ssid>".equals(raw) || raw.startsWith("0x")) return null;
        return raw;
    }

    // ── Notification ──────────────────────────────────────────────────────────

    private static final String CHANNEL_ID = "wifi_tracker_channel";

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "WiFi Tracker", NotificationManager.IMPORTANCE_LOW);
            ch.setSound(null, null);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String title, String text) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_recent_history)
                .setContentIntent(pi)
                .setOngoing(true)
                .setSilent(true)
                .build();
    }

    private void updateNotification(String title, String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(1, buildNotification(title, text));
    }

    private String formatTime(long s) {
        return String.format("%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        stopTimer();
        if (pendingAvailableCheck != null) handler.removeCallbacks(pendingAvailableCheck);
        if (pendingLostCheck != null)      handler.removeCallbacks(pendingLostCheck);
        try { connectivityManager.unregisterNetworkCallback(networkCallback); } catch (Exception ignored) {}
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }
}
