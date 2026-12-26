# 🚗 Trip Dashboard

An **ultra-lightweight (~60 KB)**, landscape-first Android trip logger & car analytics dashboard built for **car dashboard tablets**. It automatically records drives via its built-in GPS logger service (zero MacroDroid or GPSLogger dependency), calculates fuel cost, Eco score, and driving habits, and optionally connects on demand to an **ELM327 Bluetooth OBD-II** adapter.

---

## ✨ Key Features (v1.6)

- **📡 Built-In Standalone Trip Logger (`TripLoggerService`):**
  - Auto-starts silently on `ACTION_POWER_CONNECTED` or `BOOT_COMPLETED` (when plugged in) and writes `2s` / `5m` filtered `.csv` logs to `/sdcard/GPSLogger/td_YYYYMMDDHHmmss.csv`.
  - **2-Minute Traffic-Light Grace Timer:** Waits 2 minutes on power disconnect before closing the trip, and drops to **0 idle RAM** once stopped.
  - **Dynamic Persistent Notification:** Shows live state (`Acquiring GPS…`, `Logging Drive`, `Paused (Stationary)` after 30s idle, `Paused (Manual)`, or `Power Off 2m grace`) with **Pause / Resume** and **Stop** actions.
- **📊 Car Stats Default Home Screen:**
  - Opens directly to **Car Stats** with 4 KPI cards (**Total Distance**, **Car Avg Speed**, **Time Behind Wheel**, **Total Fuel & Cost**), **Driving Habits** (style badge, **Eco Score 0–100**, City/Cruise/Highway `km` split, Morning/Afternoon/Evening/Night bars), and a **2×3 Personal Records** grid (tap any record to inspect that trip).
- **🗺️ Trips Workspace & Drive Replay:**
  - Clean master-detail view with 4 non-wrapping hero tiles, 2×2 metric grid (`Moving/Idle`, `Fuel Used`, `Stops`, `Eco Score` with Harsh Brake / Rapid Accel / Sharp Turn counts), **Start/End/Stop** pins on `RoutePreviewView`, **Play/Pause** replay scrubber, **Trip Card** dialog, and **Open Route in Google Maps**.
- **🔌 On-Demand ELM327 OBD-II Support (Auto-Hidden):**
  - Tap **OBD** in the header to connect to a paired `OBDII` / `ELM` adapter via Bluetooth SPP (`True Fuel km/L & Idle Waste`, `Battery V & Coolant °C`, `RPM & Eco Zone`, `Turbo Boost & Load`). Automatically stays hidden when disconnected.
- **📍 Geocoder Location Names & Refresh:**
  - Resolves Start & End place names via Android `Geocoder` and caches them in `trip_cache.json`. Includes a **Refresh Location** button (`Missing Only` or `Refresh All`) with a live progress bar.
- **🌙 Dark / Light Mode & Collapsible Fuel Drawer:**
  - Switch between night-friendly Dark mode and high-contrast Daylight mode in one tap. Tap `km/L • ₹/L ▾` to edit mileage/diesel price, fetch live New Delhi diesel prices, refresh locations, or export `trip_summary.csv`.
- **🛡️ Noise Filtering & Auto-Split:**
  - Rejects poor fixes (`accuracy > 25 m`, `satellites < 5`, `hdop > 3.0`), trims cold-start warm-up points, ignores stationary drift, filters Doppler speed spikes, and auto-splits trips across parked gaps `> 10 min` (removing `< 200 m` logs).

---

## 📥 Installation

### Option 1: Download APK (Recommended)
1. Grab **`TripDashboard.apk`** from the [Latest Release](https://github.com/anshul-kush/tripDashboard/releases/latest).
2. Install on your Android tablet (Android 8.0+ / API 26+).

### Option 2: Install & Grant Permissions via ADB
```bash
adb install -r TripDashboard.apk
adb shell pm grant com.tablet.tripdashboard android.permission.READ_EXTERNAL_STORAGE
adb shell pm grant com.tablet.tripdashboard android.permission.WRITE_EXTERNAL_STORAGE
adb shell pm grant com.tablet.tripdashboard android.permission.ACCESS_FINE_LOCATION
adb shell pm grant com.tablet.tripdashboard android.permission.ACCESS_COARSE_LOCATION
adb shell pm grant com.tablet.tripdashboard android.permission.ACCESS_BACKGROUND_LOCATION
adb shell dumpsys deviceidle whitelist +com.tablet.tripdashboard
```

---

## 🛠️ Build from Source

Requires **OpenJDK 17** and Android SDK (`platforms;android-29` + `build-tools;34.0.0`):

```bash
chmod +x build.sh
./build.sh
```

Compiles, dexes, aligns, and signs `TripDashboard.apk` in a few seconds with **zero Gradle or third-party dependencies**.

---

## 📁 Project Structure

```text
TripDashboard/
├── AndroidManifest.xml
├── build.sh
├── macros/                          # Optional MacroDroid companion macros
├── res/
│   ├── drawable/ic_launcher.xml
│   └── values/styles.xml
└── src/com/tablet/tripdashboard/
    ├── MainActivity.java            # Car Stats & Trips UI, Dark/Light toggle, Fuel drawer, Maps intent
    ├── TripLoggerService.java       # Standalone 2s/5m GPS logger + live status notification + 2m grace
    ├── BootPowerReceiver.java       # Auto-start/stop on BOOT_COMPLETED and power connect/disconnect
    ├── TripParser.java              # Noise-filtered CSV parser, auto-split, Eco score & event detector
    ├── TripCache.java               # JSON persistence across app/tablet restarts
    ├── LocationResolver.java        # On-demand Geocoder lookup with safe offline fallback
    ├── ObdClient.java               # On-demand ELM327 Bluetooth SPP client
    ├── FuelPriceFetcher.java        # On-demand New Delhi diesel price fetcher
    └── RoutePreviewView.java        # 2D Canvas route plotter with Start/End/Stop pins & replay cursor
```
