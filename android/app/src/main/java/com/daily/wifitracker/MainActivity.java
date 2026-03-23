package com.daily.wifitracker;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final int PERM_REQUEST = 100;

    // Views
    private TextView      tvWifiBadge, tvStateLabel, tvWifiName, tvTimer, tvSubStatus;
    private Button        btnStart, btnPause, btnStop;
    private LinearLayout  layoutTrackingButtons, sessionsContainer;

    private SharedPreferences prefs;
    private final Handler     handler = new Handler(Looper.getMainLooper());
    private Runnable          uiUpdater;

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().setStatusBarColor(0xFF09090F);
        }

        prefs = getSharedPreferences(TimeTrackerService.PREFS_NAME, Context.MODE_PRIVATE);

        // Bind views
        tvWifiBadge           = findViewById(R.id.tv_wifi_badge);
        tvStateLabel          = findViewById(R.id.tv_state_label);
        tvWifiName            = findViewById(R.id.tv_wifi_name);
        tvTimer               = findViewById(R.id.tv_timer);
        tvSubStatus           = findViewById(R.id.tv_sub_status);
        btnStart              = findViewById(R.id.btn_start);
        btnPause              = findViewById(R.id.btn_pause);
        btnStop               = findViewById(R.id.btn_stop);
        layoutTrackingButtons = findViewById(R.id.layout_tracking_buttons);
        sessionsContainer     = findViewById(R.id.sessions_container);

        btnStart.setOnClickListener(v -> onStartClicked());
        btnPause.setOnClickListener(v -> onPauseClicked());
        btnStop.setOnClickListener(v -> onStopClicked());

        TextView tvClear = findViewById(R.id.tv_clear);
        if (tvClear != null) {
            tvClear.setOnClickListener(v -> {
                prefs.edit().remove("sessions").apply();
                loadSessions();
            });
        }

        requestNeededPermissions();
        loadSessions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        uiUpdater = new Runnable() {
            @Override
            public void run() {
                updateUI();
                handler.postDelayed(this, 500);
            }
        };
        handler.post(uiUpdater);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (uiUpdater != null) handler.removeCallbacks(uiUpdater);
    }

    // ── Permissions ───────────────────────────────────────────────────────────

    private void requestNeededPermissions() {
        String[] perms = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        boolean needs = false;
        for (String p : perms)
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) { needs = true; break; }
        if (needs) ActivityCompat.requestPermissions(this, perms, PERM_REQUEST);
    }

    // ── UI Update ─────────────────────────────────────────────────────────────

    private void updateUI() {
        boolean isTracking   = prefs.getBoolean(TimeTrackerService.KEY_IS_TRACKING, false);
        boolean isPaused     = prefs.getBoolean(TimeTrackerService.KEY_IS_PAUSED, false);
        boolean isAutoPaused = prefs.getBoolean(TimeTrackerService.KEY_IS_AUTO_PAUSED, false);
        String  trackedSSID  = prefs.getString(TimeTrackerService.KEY_TRACKED_SSID, "");

        // Live elapsed — calculated from timestamps when running, read from prefs when paused
        long elapsed;
        if (isTracking && !isPaused) {
            long start  = prefs.getLong(TimeTrackerService.KEY_SESSION_START, 0);
            long paused = prefs.getLong(TimeTrackerService.KEY_TOTAL_PAUSED, 0);
            elapsed = Math.max(0, (System.currentTimeMillis() - start - paused) / 1000);
        } else {
            elapsed = prefs.getLong(TimeTrackerService.KEY_ELAPSED, 0);
        }

        tvTimer.setText(formatTime(elapsed));

        String currentSSID = getCurrentSSID();

        // Header WiFi badge (always shows current physical connection)
        if (currentSSID != null) {
            tvWifiBadge.setText("● " + currentSSID);
            tvWifiBadge.setTextColor(0xFF10B981); // green
        } else {
            tvWifiBadge.setText("● No WiFi");
            tvWifiBadge.setTextColor(0xFF6B7280); // dim
        }

        if (!isTracking) {
            showIdleState(currentSSID);
        } else if (isPaused && isAutoPaused) {
            showWaitingState(trackedSSID);
        } else if (isPaused) {
            showManualPauseState(trackedSSID);
        } else {
            showTrackingState(trackedSSID);
        }
    }

    /** State: no session running */
    private void showIdleState(String currentSSID) {
        boolean onWifi = (currentSSID != null);

        tvStateLabel.setText("READY");
        tvStateLabel.setTextColor(0xFF6B7280);

        tvWifiName.setText(onWifi ? currentSSID : "—");
        tvWifiName.setTextColor(onWifi ? 0xFFFFFFFF : 0xFF6B7280);

        tvTimer.setTextColor(0xFF3A3A5C); // dim — no session
        setSubStatus("", false);

        btnStart.setVisibility(View.VISIBLE);
        btnStart.setEnabled(onWifi);
        btnStart.setAlpha(onWifi ? 1f : 0.4f);
        btnStart.setText(onWifi ? "▶  START TRACKING" : "Connect to WiFi first");
        layoutTrackingButtons.setVisibility(View.GONE);
    }

    /** State: actively counting */
    private void showTrackingState(String trackedSSID) {
        tvStateLabel.setText("NOW TRACKING");
        tvStateLabel.setTextColor(0xFF10B981); // green

        tvWifiName.setText(trackedSSID);
        tvWifiName.setTextColor(0xFF10B981);

        tvTimer.setTextColor(0xFFFFFFFF);
        setSubStatus("", false);

        btnStart.setVisibility(View.GONE);
        layoutTrackingButtons.setVisibility(View.VISIBLE);
        btnPause.setText("⏸  PAUSE");
        btnPause.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(0xFF7C3AED));
    }

    /** State: user manually tapped PAUSE */
    private void showManualPauseState(String trackedSSID) {
        tvStateLabel.setText("PAUSED");
        tvStateLabel.setTextColor(0xFFF59E0B); // amber

        tvWifiName.setText(trackedSSID);
        tvWifiName.setTextColor(0xFFF59E0B);

        tvTimer.setTextColor(0xFFF59E0B);
        setSubStatus("Tap RESUME to continue", true);

        btnStart.setVisibility(View.GONE);
        layoutTrackingButtons.setVisibility(View.VISIBLE);
        btnPause.setText("▶  RESUME");
        btnPause.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(0xFF059669)); // green
    }

    /** State: auto-paused (WiFi lost / wrong network) */
    private void showWaitingState(String trackedSSID) {
        tvStateLabel.setText("WAITING FOR WIFI");
        tvStateLabel.setTextColor(0xFFF59E0B);

        tvWifiName.setText(trackedSSID);
        tvWifiName.setTextColor(0xFF6B7280); // dimmed — we're not on it

        tvTimer.setTextColor(0xFF6B7280);
        setSubStatus("Will resume automatically when reconnected", true);

        btnStart.setVisibility(View.GONE);
        layoutTrackingButtons.setVisibility(View.VISIBLE);
        btnPause.setText("⏸  PAUSE");  // let user manually pause if they want
        btnPause.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(0xFF3F3F5F));
    }

    private void setSubStatus(String text, boolean visible) {
        tvSubStatus.setText(text);
        tvSubStatus.setVisibility(visible && !text.isEmpty() ? View.VISIBLE : View.INVISIBLE);
    }

    // ── Button Handlers ───────────────────────────────────────────────────────

    private void onStartClicked() {
        String ssid = getCurrentSSID();
        if (ssid == null) {
            Toast.makeText(this, "Please connect to WiFi first", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, TimeTrackerService.class);
        intent.setAction("START");
        intent.putExtra("ssid", ssid);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent);
        else startService(intent);
    }

    private void onPauseClicked() {
        boolean isPaused = prefs.getBoolean(TimeTrackerService.KEY_IS_PAUSED, false);
        Intent intent = new Intent(this, TimeTrackerService.class);
        intent.setAction(isPaused ? "RESUME" : "PAUSE");
        startService(intent);
    }

    private void onStopClicked() {
        if (!prefs.getBoolean(TimeTrackerService.KEY_IS_TRACKING, false)) return;

        long    start          = prefs.getLong(TimeTrackerService.KEY_SESSION_START, 0);
        long    totalPaused    = prefs.getLong(TimeTrackerService.KEY_TOTAL_PAUSED, 0);
        boolean isPaused       = prefs.getBoolean(TimeTrackerService.KEY_IS_PAUSED, false);
        long    pauseStart     = prefs.getLong(TimeTrackerService.KEY_PAUSE_START, 0);
        long    currentPauseMs = (isPaused && pauseStart > 0)
                ? System.currentTimeMillis() - pauseStart : 0;

        long elapsed = Math.max(0,
                (System.currentTimeMillis() - start - totalPaused - currentPauseMs) / 1000);
        String trackedSSID = prefs.getString(TimeTrackerService.KEY_TRACKED_SSID, "Unknown");

        // Stop the service
        Intent intent = new Intent(this, TimeTrackerService.class);
        intent.setAction("STOP");
        startService(intent);

        // Save and refresh
        if (elapsed > 0) {
            saveSession(trackedSSID, elapsed, start);
            loadSessions();
            Toast.makeText(this, "Saved  " + formatTime(elapsed), Toast.LENGTH_LONG).show();
        }
    }

    // ── Sessions ──────────────────────────────────────────────────────────────

    private void saveSession(String ssid, long duration, long startTime) {
        try {
            JSONArray arr = new JSONArray(prefs.getString("sessions", "[]"));
            JSONObject s = new JSONObject();
            s.put("ssid", ssid);
            s.put("duration", duration);
            s.put("startTime", startTime);
            arr.put(s);
            prefs.edit().putString("sessions", arr.toString()).apply();
        } catch (Exception e) { e.printStackTrace(); }
    }

    private void loadSessions() {
        sessionsContainer.removeAllViews();
        try {
            JSONArray arr = new JSONArray(prefs.getString("sessions", "[]"));
            if (arr.length() == 0) { addEmptySessionView(); return; }
            for (int i = arr.length() - 1; i >= 0; i--) {
                JSONObject s = arr.getJSONObject(i);
                addSessionRow(s.getString("ssid"), s.getLong("duration"), s.optLong("startTime", 0));
            }
        } catch (Exception e) { addEmptySessionView(); }
    }

    private void addEmptySessionView() {
        TextView tv = new TextView(this);
        tv.setText("No sessions yet. Tap START to begin.");
        tv.setTextColor(0xFF3A3A5C);
        tv.setTextSize(13);
        tv.setGravity(android.view.Gravity.CENTER);
        tv.setPadding(0, dpToPx(16), 0, dpToPx(16));
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        sessionsContainer.addView(tv);
    }

    private void addSessionRow(String ssid, long duration, long startTime) {
        // Outer row
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundResource(R.drawable.card_bg);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.setMargins(0, 0, 0, dpToPx(6));
        row.setLayoutParams(rp);
        row.setPadding(dpToPx(14), dpToPx(12), dpToPx(14), dpToPx(12));
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);

        // Left: SSID + date stacked
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        TextView tvName = new TextView(this);
        tvName.setText(ssid);
        tvName.setTextColor(0xFFFFFFFF);
        tvName.setTextSize(14);

        TextView tvDate = new TextView(this);
        if (startTime > 0) {
            SimpleDateFormat sdf = new SimpleDateFormat("MMM d  h:mm a", Locale.getDefault());
            tvDate.setText(sdf.format(new Date(startTime)));
        }
        tvDate.setTextColor(0xFF6B7280);
        tvDate.setTextSize(11);
        tvDate.setPadding(0, dpToPx(2), 0, 0);

        left.addView(tvName);
        left.addView(tvDate);

        // Right: duration
        TextView tvDur = new TextView(this);
        tvDur.setText(formatTime(duration));
        tvDur.setTextColor(0xFF7C3AED);
        tvDur.setTextSize(15);
        tvDur.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_END);

        row.addView(left);
        row.addView(tvDur);
        sessionsContainer.addView(row);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private String getCurrentSSID() {
        try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                    != PackageManager.PERMISSION_GRANTED) return null;
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo info = wm.getConnectionInfo();
            String ssid = info.getSSID();
            if (ssid == null) return null;
            if (ssid.startsWith("\"") && ssid.endsWith("\"")) ssid = ssid.substring(1, ssid.length() - 1);
            if ("<unknown ssid>".equals(ssid) || ssid.startsWith("0x") || ssid.isEmpty()) return null;
            return ssid;
        } catch (Exception e) { return null; }
    }

    private String formatTime(long s) {
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
    }

    private int dpToPx(int dp) {
        return (int) (dp * getResources().getDisplayMetrics().density);
    }
}
