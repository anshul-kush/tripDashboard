# 🚗 Trip Dashboard

An **ultra-lightweight (~36 KB)**, landscape-first Android trip analytics dashboard built for **car dashboard tablets**. It turns raw [GPSLogger](https://github.com/mendhak/gpslogger) `.csv` logs into instant trip insights, diesel cost estimates, speed-colored route maps, and Google Maps routes—with **zero background services** and **zero idle RAM usage**.

---

## ✨ Why Trip Dashboard?

Car tablets often run heavy navigation + media apps side-by-side on limited RAM. **Trip Dashboard** stays completely idle until you want to review your drives:

- **⚡ Zero Background Drain:** Runs no background services or location listeners. Everything happens only when you tap **Analyze Trips** (automatically skipping and deleting short `< 200 m` `.csv` logs).
- **💾 Persists Across Restarts:** Saves analyzed trips locally (`trip_cache.json`) so your trip history is still there after a tablet reboot. Re-analyzing only parses new or updated `.csv` files.
- **📅 Date-Range Filters:** Filter totals and trip lists by **All**, **Today**, **7d**, or **30d**.
- **⛽ Smart Mileage & Live Delhi Diesel Cost:**
  - Prompts for your current car mileage (`km/L`) whenever you tap **Analyze Trips**—pre-filled and auto-selected so you can tap **OK** to keep it or type immediately to replace it.
  - Fetches live New Delhi diesel prices on demand (with offline caching and manual editing).
  - Keeps historical mileage & fuel prices on older trips while applying new values to new trips.
- **🎨 Speed-Colored Route Preview & Maps Launch:** Draws a fast 2D `Canvas` preview color-coded by speed (`<5`, `<40`, `<80`, `80+ km/h`). Tap the route anytime to open the exact driven path (with waypoints) in **Google Maps**.
- **🚦 Driving Breakdown, Rename, Delete & CSV Export:** Shows `%` Idle vs City vs Cruising vs Highway time, lets you rename or delete trips, and exports `trip_summary.csv` in one tap.
- **🖥️ Built for Landscape Dashboards:** Locked to `sensorLandscape` with a glanceable 3-column layout (plus automatic fallback for narrow split-screen).
- **🤖 Included MacroDroid Automations (`macros/`):** Ready-to-import `.macro` files for auto-starting/stopping GPSLogger, boot split-screen, and YouTube auto-skip.

---

## 🖥️ Dashboard Layout

```text
+----------------------------------------------------------------------------------+
| Trip Dashboard   |  Trips: 4 • 48.2 km • Moving: 1h 12m • Diesel: 2.19 L (₹208)  | [Analyze Trips] |
+----------------------------------------------------------------------------------+
| Car Mileage (km/L): [ 22.0 ]   Delhi Diesel (₹/L): [ 95.20 ]  [Fetch Delhi Price] |
+----------------------+-----------------------------+-----------------------------+
| TRIPS                | TRIP METRICS                | ROUTE PREVIEW               |
|                      |                             | ● Start  ● End (Tap -> Maps)|
| 14 Dec 09:10 — 3.3km | Distance, Diesel & Cost     |                             |
| 13m • Avg 20 • Max 62| Moving vs Idle/Stopped Time |         ●───────╮           |
|                      | Max, Avg & Moving Speeds    |                 ╰───●       |
| 13 Dec 18:20 — 14km  | Stops (>=15s) & Longest Stop|                             |
| 32m • Avg 26 • Max 74| Min/Max Altitude & Gain     |                             |
|                      | GPS Accuracy & Satellites   |                             |
+----------------------+-----------------------------+-----------------------------+
```

---

## 📥 Installation

### Option 1: Download APK (Recommended)
1. Grab **`TripDashboard.apk`** from the [Latest Release](https://github.com/anshul-kush/tripDashboard/releases/latest).
2. Install on your Android tablet (Android 8.0+ / API 26+) and allow **Storage** permission when prompted.

### Option 2: Install via ADB
```bash
adb install -r TripDashboard.apk
adb shell pm grant com.tablet.tripdashboard android.permission.READ_EXTERNAL_STORAGE
```

---

## 🚀 How to Use

1. **Record Trips:** Configure **GPSLogger** to save `.csv` files to `/sdcard/GPSLogger` (or its default folder `/sdcard/Android/data/com.mendhak.gpslogger/files`).
2. **Analyze on Demand:** Open **Trip Dashboard** and tap **Analyze Trips**.
   - Tap **OK** to keep your saved mileage, or start typing to enter a new `km/L`.
3. **Inspect & Navigate:** Tap any trip on the left to view its metrics, or tap the **Route Preview** on the right to open the route in **Google Maps**.

---

## 📊 Metrics Computed

| Category | Metrics |
|---|---|
| **Summary** | Total trips, total distance (`km`), total drive & moving time, overall avg speed, peak speed, total diesel used (`L`) & cost (`₹`) |
| **Per-Trip Time** | Start/end timestamps, total duration, moving time (`>= 2 km/h`), stopped/idle time, stop count (`>= 15s`), longest stop |
| **Speed & Distance** | Haversine distance (with GPS accuracy filtering `<= 35 m`), max speed, avg moving speed, avg overall speed |
| **Elevation & GPS** | Min/max altitude, total elevation gain, point count, avg GPS accuracy (`m`), avg satellites |

---

## 🛠️ Build from Source

Requires **OpenJDK 17** and Android SDK (`platforms;android-29` + `build-tools;34.0.0`):

```bash
chmod +x build.sh
./build.sh
```

This compiles, dexes, aligns, and signs `TripDashboard.apk` in a few seconds with **zero Gradle or third-party dependencies**.

---

## 📁 Project Structure

```text
TripDashboard/
├── AndroidManifest.xml
├── build.sh
├── res/
│   ├── drawable/ic_launcher.xml
│   └── values/styles.xml
└── src/com/tablet/tripdashboard/
    ├── MainActivity.java        # Landscape UI, mileage dialog, fuel bar, Maps intent
    ├── TripParser.java          # Fast GPSLogger CSV parser & telemetry calculator
    ├── TripCache.java           # JSON persistence across app/tablet restarts
    ├── FuelPriceFetcher.java    # On-demand New Delhi diesel price fetcher
    └── RoutePreviewView.java    # Lightweight 2D Canvas route plotter
```
