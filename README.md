# Trip Dashboard (`com.tablet.tripdashboard`)

Ultra-lightweight (~30 KB), landscape-optimized Android companion app for [GPSLogger](https://github.com/mendhak/gpslogger) designed for low-RAM car dashboard tablets (Android 8.0+ / tested on Lenovo TB-X605FC Android 10).

## Features
- **Zero background services / zero idle CPU:** Runs no background listeners; parses trip `.csv` files only when you tap **Analyze Trips**.
- **Persisted Trip Cache:** Saves analyzed trips locally (`trip_cache.json`) so results survive app/tablet restarts; re-analyzing only parses new or modified `.csv` files.
- **Mileage Prompt & Fuel Cost Estimation:** Prompts for current car mileage (`km/L`) on **Analyze Trips** (pre-populated & auto-selected so tapping **OK** keeps the existing value, or typing immediately replaces it). Historical trips retain their original mileage & diesel rate; new trips use the updated values.
- **Live Delhi Diesel Price Fetch:** Optional on-demand **Fetch Delhi Price** button with local caching and manual override.
- **Per-Trip & Overall Metrics:** Distance (km), total/moving/stopped duration, max/avg/moving speed, stop count & longest stop, elevation gain, GPS accuracy & satellite count.
- **Interactive Route Preview:** Lightweight 2D `Canvas` route plot—tap the preview to open the driven route (with waypoints) directly in Google Maps.

## Build from Source
```bash
chmod +x build.sh
./build.sh
```
Requires OpenJDK 17 and Android SDK `platforms;android-29` + `build-tools;34.0.0`.
