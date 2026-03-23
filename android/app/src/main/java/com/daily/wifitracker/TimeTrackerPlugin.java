package com.daily.wifitracker;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "TimeTracker")
public class TimeTrackerPlugin extends Plugin {

    private SharedPreferences prefs;

    @Override
    public void load() {
        prefs = getContext().getSharedPreferences(TimeTrackerService.PREFS_NAME, Context.MODE_PRIVATE);
    }

    @PluginMethod
    public void startTracking(PluginCall call) {
        String ssid = call.getString("ssid", "");
        Intent intent = new Intent(getContext(), TimeTrackerService.class);
        intent.setAction("START");
        intent.putExtra("ssid", ssid);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getContext().startForegroundService(intent);
        } else {
            getContext().startService(intent);
        }
        call.resolve();
    }

    @PluginMethod
    public void stopTracking(PluginCall call) {
        Intent intent = new Intent(getContext(), TimeTrackerService.class);
        intent.setAction("STOP");
        getContext().startService(intent);
        call.resolve();
    }

    @PluginMethod
    public void pauseTracking(PluginCall call) {
        Intent intent = new Intent(getContext(), TimeTrackerService.class);
        intent.setAction("PAUSE");
        getContext().startService(intent);
        call.resolve();
    }

    @PluginMethod
    public void resumeTracking(PluginCall call) {
        Intent intent = new Intent(getContext(), TimeTrackerService.class);
        intent.setAction("RESUME");
        getContext().startService(intent);
        call.resolve();
    }

    @PluginMethod
    public void addTime(PluginCall call) {
        long secondsToAdd = call.getLong("seconds", 0L);
        if (secondsToAdd == 0) {
            call.resolve();
            return;
        }

        long totalPaused = prefs.getLong(TimeTrackerService.KEY_TOTAL_PAUSED, 0);
        long newTotalPaused = totalPaused - (secondsToAdd * 1000);

        long elapsed = prefs.getLong(TimeTrackerService.KEY_ELAPSED, 0);
        long newElapsed = elapsed + secondsToAdd;

        prefs.edit()
                .putLong(TimeTrackerService.KEY_TOTAL_PAUSED, newTotalPaused)
                .putLong(TimeTrackerService.KEY_ELAPSED, newElapsed)
                .apply();

        call.resolve();
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        boolean isTracking = prefs.getBoolean(TimeTrackerService.KEY_IS_TRACKING, false);
        boolean isPaused = prefs.getBoolean(TimeTrackerService.KEY_IS_PAUSED, false);
        long elapsed = prefs.getLong(TimeTrackerService.KEY_ELAPSED, 0);
        String trackedSSID = prefs.getString(TimeTrackerService.KEY_TRACKED_SSID, "");
        long sessionStart = prefs.getLong(TimeTrackerService.KEY_SESSION_START, 0);
        long totalPaused = prefs.getLong(TimeTrackerService.KEY_TOTAL_PAUSED, 0);

        // If tracking and not paused, calculate live elapsed from timestamps
        if (isTracking && !isPaused && sessionStart > 0) {
            elapsed = (System.currentTimeMillis() - sessionStart - totalPaused) / 1000;
        }

        JSObject result = new JSObject();
        result.put("isTracking", isTracking);
        result.put("isPaused", isPaused);
        result.put("elapsed", elapsed);
        result.put("trackedSSID", trackedSSID);
        call.resolve(result);
    }
}
