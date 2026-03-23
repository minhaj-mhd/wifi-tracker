# 📡 Daily WiFi Tracker

A **100% Native Android** app that accurately tracks how long you are connected to a specific WiFi network — even when the screen is locked, the app is backgrounded, or the OS tries to kill it.

---

## 🧠 Why This App Exists

Standard Android apps cannot reliably run background timers because:
- The **WebView / JavaScript engine freezes** when the screen locks
- The **OS kills apps** aggressively to save battery (especially on Xiaomi, OPPO, Vivo, Samsung)
- `setInterval` in JavaScript stops firing when the device enters deep sleep

This app solves all of that by running the timer **entirely in Java**, inside a **Foreground Service** with a **WakeLock**, completely independent of any UI layer.

---

## 🏗️ Architecture Overview

```
┌─────────────────────────────────────────────────────────┐
│                     Android OS                          │
│                                                         │
│  ┌──────────────────┐       ┌────────────────────────┐  │
│  │   MainActivity   │       │  TimeTrackerService    │  │
│  │  (UI - Java)     │       │  (Background - Java)   │  │
│  │                  │       │                        │  │
│  │  Polls every     │◄─────►│  Writes elapsed time   │  │
│  │  500ms from      │       │  to SharedPreferences  │  │
│  │  SharedPrefs     │       │  every second          │  │
│  │                  │       │                        │  │
│  └──────────────────┘       │  ┌──────────────────┐  │  │
│                             │  │  Java Handler     │  │  │
│                             │  │  Loop (1s tick)   │  │  │
│                             │  └──────────────────┘  │  │
│                             │                        │  │
│                             │  ┌──────────────────┐  │  │
│                             │  │  NetworkCallback  │  │  │
│                             │  │  (WiFi events)   │  │  │
│                             │  └──────────────────┘  │  │
│                             │                        │  │
│                             │  ┌──────────────────┐  │  │
│                             │  │  WakeLock        │  │  │
│                             │  │  (CPU stays on)  │  │  │
│                             │  └──────────────────┘  │  │
│                             └────────────────────────┘  │
└─────────────────────────────────────────────────────────┘
```

### Key Design Decision: SharedPreferences as the Bridge

`MainActivity` does **not** directly control the timer. Instead:
- **Service** writes state to `SharedPreferences` every second
- **MainActivity** reads from `SharedPreferences` every 500ms and updates the UI

This means the UI and the timer are completely **decoupled**. If the app is killed and reopened, the UI reads the correct state instantly.

---

## 📁 Project Structure

```
wifi-con/
│
├── android/                              ← Native Android project
│   └── app/src/main/
│       ├── java/com/daily/wifitracker/
│       │   ├── MainActivity.java         ← UI: buttons, timer display, session list
│       │   ├── TimeTrackerService.java   ← Core: timer, WiFi detection, wake lock
│       │   ├── TimeTrackerPlugin.java    ← (Legacy Capacitor bridge — unused in V8+)
│       │   └── TimeTrackerService.java   ← (Legacy Capacitor plugin — unused in V8+)
│       │
│       ├── res/
│       │   ├── layout/
│       │   │   └── activity_main.xml     ← Dark-themed native UI layout
│       │   ├── drawable/
│       │   │   └── card_bg.xml           ← Rounded card background shape
│       │   └── values/
│       │       ├── strings.xml
│       │       └── styles.xml
│       │
│       └── AndroidManifest.xml           ← Permissions + Service declarations
│
├── src/                                  ← (Legacy React/Capacitor web layer — not used)
│   └── components/Tracker.jsx
│
├── build_apk.ps1                         ← PowerShell script to build APK
└── wifi-tracker-v9-auto-resume.apk       ← Latest built APK
```

---

## ⚙️ How It Works — Step by Step

### 1. Starting a Session (User taps START)

```
MainActivity.onStartClicked()
    → reads current SSID via WifiManager
    → sends Intent("START", ssid) to TimeTrackerService
    → Service stores session_start_timestamp in SharedPreferences
    → Service calls startForeground() → shows persistent notification
    → Service acquires PARTIAL_WAKE_LOCK → CPU stays ON
    → Service starts Handler loop (fires every 1 second)
```

### 2. Timer Running (Background / Screen Off)

```
Every 1 second (Java Handler loop in TimeTrackerService):
    elapsed = (CurrentTime - SessionStartTime - TotalPausedTime) / 1000
    SharedPreferences.putLong("elapsed", elapsed)

Every 500ms (Handler in MainActivity, only when app is open):
    reads SharedPreferences("elapsed")
    updates tvTimer.setText(formatTime(elapsed))
```

The timer is calculated from **timestamps**, not by counting ticks.  
This means even if the 1-second loop fires late (e.g., OS slows it), the elapsed time is always accurate.

### 3. WiFi Disconnect → Auto Pause

```
ConnectivityManager.NetworkCallback.onLost()
    → checkWifiAndAdjust("disconnect")
    → getCurrentSSID() returns null
    → SharedPreferences: IS_PAUSED=true, IS_AUTO_PAUSED=true, PAUSE_START=now
    → notification updated: "Waiting for: HomeWifi"
    → timer loop detects IS_PAUSED=true, stops updating elapsed
```

### 4. WiFi Reconnect → Auto Resume

```
ConnectivityManager.NetworkCallback.onAvailable()
    → wait 2 seconds  ← CRITICAL: SSID is not readable immediately on reconnect
    → checkWifiAndAdjust("reconnect")
    → getCurrentSSID() returns "HomeWifi"
    → matches KEY_TRACKED_SSID ("HomeWifi")
    → IS_AUTO_PAUSED=true → doResume()
        → pauseDuration = CurrentTime - PAUSE_START
        → TOTAL_PAUSED += pauseDuration
        → IS_PAUSED=false, IS_AUTO_PAUSED=false
    → timer resumes, elapsed calculation now excludes the paused gap
```

### 5. App Killed by OS → Service Survives

```
OS kills app process
    ↓
TimeTrackerService has START_STICKY
    ↓
OS restarts TimeTrackerService with null Intent
    ↓
onStartCommand(null intent) → "default" case
    → reads KEY_IS_TRACKING=true from SharedPreferences
    → calls startForeground() + startTimer() again
    → timer continues as if nothing happened
    ↓
User reopens MainActivity
    → reads current elapsed from SharedPreferences
    → displays correct time
```

### 6. Stopping a Session

```
MainActivity.onStopClicked()
    → reads sessionStart, totalPaused from SharedPreferences
    → calculates final elapsed
    → saves session to SharedPreferences as JSON array
    → sends Intent("STOP") to TimeTrackerService
    → Service: stopForeground(), releases WakeLock, stopSelf()
    → MainActivity: refreshes session list
```

---

## 🔑 Key: SharedPreferences State

All state is stored under the name `"TimeTrackerPrefs"`. Keys:

| Key | Type | Description |
|-----|------|-------------|
| `isTracking` | Boolean | Is a session currently active? |
| `isPaused` | Boolean | Is the timer currently paused? |
| `isAutoPaused` | Boolean | Was the pause triggered automatically (WiFi loss)? |
| `sessionStart` | Long | Unix timestamp (ms) when session started |
| `totalPaused` | Long | Total milliseconds spent in pause during this session |
| `pauseStart` | Long | Unix timestamp (ms) when current pause began |
| `trackedSSID` | String | The WiFi name being tracked |
| `elapsed` | Long | Last computed elapsed seconds (cached by service) |
| `sessions` | String | JSON array of all completed sessions |

**Elapsed time formula:**
```
elapsed (seconds) = (CurrentTime - sessionStart - totalPaused) / 1000
```

---

## 📋 Permissions Required

| Permission | Why |
|------------|-----|
| `ACCESS_FINE_LOCATION` | **Required** by Android 10+ to read WiFi SSID |
| `FOREGROUND_SERVICE` | To run the timer service permanently |
| `FOREGROUND_SERVICE_DATA_SYNC` | Specifies service type |
| `WAKE_LOCK` | Keeps CPU active when screen is off |
| `POST_NOTIFICATIONS` | To show the persistent tracking notification |
| `ACCESS_WIFI_STATE` | To read WiFi connection state |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | To ask OS to exempt app from battery restrictions |

---

## 🔋 Battery Optimization (IMPORTANT)

On most Chinese Android phones (Xiaomi, OPPO, Vivo, OnePlus, Realme), the OS has **aggressive battery optimization** that can kill even Foreground Services.

**You must manually disable battery optimization for this app:**

1. Go to **Settings → Apps → Daily WiFi Tracker**
2. Tap **Battery**
3. Select **Unrestricted** (or "No restrictions")

Without this, the service may be killed within minutes of the screen turning off.

---

## 🛠️ Building the APK

### Prerequisites

- **JDK 17** — stored at `build_tools/jdk-17.0.2/`
- **Android SDK** — configured in `local.properties`

### Build Command (PowerShell)

```powershell
$env:JAVA_HOME = "C:\Users\Admin\Desktop\wifi-con\build_tools\jdk-17.0.2"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
cd android
.\gradlew.bat assembleDebug
```

Output APK:
```
android/app/build/outputs/apk/debug/app-debug.apk
```

Or use the build script:
```powershell
.\build_apk.ps1
```

---

## 📱 Installing on Device

```bash
# Via ADB (USB debugging enabled)
adb install wifi-tracker-v9-auto-resume.apk

# Or manually: copy APK to phone, open Files, tap the APK
```

---

## 🐛 Troubleshooting

| Issue | Cause | Fix |
|-------|-------|-----|
| SSID shows "Scanning..." | Location permission denied | Grant location permission |
| Timer stops after screen off | Battery optimization active | Disable battery opt for app |
| App not auto-resuming | SSID not ready at reconnect time | Wait ~5s, or check if SSID matches exactly (case-sensitive) |
| Sessions not saved | Stop button not tapped | Always tap STOP to save session |
| Service killed after swipe | `stopWithTask` override needed | Disable battery optimization |

---

## 📈 Version History

| Version | Key Change |
|---------|-----------|
| V1-V2 | Basic React/Capacitor app with JS timer |
| V3 | Added Foreground Service via Capacitor plugin |
| V4 | Battery optimization prompts |
| V5 | Native Java WakeLock in MainActivity |
| V6 | Event-driven network change detection |
| V7 | Crash recovery via localStorage persistence |
| V8 | **Full Native Java rewrite** — timer in Java Handler, no WebView |
| V9 | **Fixed auto-resume** — ConnectivityManager.NetworkCallback + 2s SSID delay |

---

## 📐 Why Timestamps Instead of Counting Seconds

A naive timer does:
```java
elapsed += 1;  // every second
```

**Problem:** If the OS delays the Handler by 5 seconds (sleep, CPU throttle), you lose 4 seconds.

This app uses:
```java
elapsed = (System.currentTimeMillis() - sessionStart - totalPaused) / 1000;
```

**Result:** Even if the loop fires every 10 seconds, the calculated time is always correct because it's derived from wall-clock timestamps, not tick counts.

---

*Built with Native Java · Android API 26+ · No WebView*
