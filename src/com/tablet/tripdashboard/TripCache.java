package com.tablet.tripdashboard;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Persists analyzed trip summaries to internal storage so results survive tablet restarts.
 */
public final class TripCache {

    private static final String CACHE_FILE = "trip_cache.json";
    public static final int PARSER_VERSION = 3;

    private TripCache() {
    }

    public static void save(Context context, TripParser.DashboardSummary summary) {
        if (summary == null) return;
        try {
            JSONObject root = new JSONObject();
            root.put("parserVersion", PARSER_VERSION);
            root.put("sourceFolder", summary.sourceFolder != null ? summary.sourceFolder : "");
            root.put("totalDistanceKm", summary.totalDistanceKm);
            root.put("totalDurationMs", summary.totalDurationMs);
            root.put("totalMovingTimeMs", summary.totalMovingTimeMs);
            root.put("overallAvgSpeedKmh", summary.overallAvgSpeedKmh);
            root.put("peakSpeedKmh", summary.peakSpeedKmh);

            JSONArray arr = new JSONArray();
            for (TripParser.TripStats t : summary.trips) {
                JSONObject o = new JSONObject();
                o.put("fileName", t.fileName);
                o.put("filePath", t.filePath != null ? t.filePath : "");
                o.put("customName", t.customName != null ? t.customName : "");
                o.put("fileLength", t.fileLength);
                o.put("fileLastModified", t.fileLastModified);
                o.put("pointCount", t.pointCount);
                o.put("startEpochMs", t.startEpochMs);
                o.put("endEpochMs", t.endEpochMs);
                o.put("distanceKm", t.distanceKm);
                o.put("cityKm", t.cityKm);
                o.put("cruisingKm", t.cruisingKm);
                o.put("fastKm", t.fastKm);
                o.put("durationMs", t.durationMs);
                o.put("movingTimeMs", t.movingTimeMs);
                o.put("stoppedTimeMs", t.stoppedTimeMs);
                o.put("cityTimeMs", t.cityTimeMs);
                o.put("cruisingTimeMs", t.cruisingTimeMs);
                o.put("fastTimeMs", t.fastTimeMs);
                o.put("maxSpeedKmh", t.maxSpeedKmh);
                o.put("avgSpeedKmh", t.avgSpeedKmh);
                o.put("avgMovingSpeedKmh", t.avgMovingSpeedKmh);
                o.put("stopCount", t.stopCount);
                o.put("longestStopMs", t.longestStopMs);
                o.put("harshBrakeCount", t.harshBrakeCount);
                o.put("rapidAccelCount", t.rapidAccelCount);
                o.put("sharpTurnCount", t.sharpTurnCount);
                o.put("ecoScore", t.ecoScore);
                o.put("minAltitudeM", t.minAltitudeM);
                o.put("maxAltitudeM", t.maxAltitudeM);
                o.put("elevationGainM", t.elevationGainM);
                o.put("hasAltitude", t.hasAltitude);
                o.put("avgAccuracyM", t.avgAccuracyM);
                o.put("avgSatellites", t.avgSatellites);
                o.put("startLat", t.startLat);
                o.put("startLon", t.startLon);
                o.put("endLat", t.endLat);
                o.put("endLon", t.endLon);
                o.put("startPlace", t.startPlace != null ? t.startPlace : "");
                o.put("endPlace", t.endPlace != null ? t.endPlace : "");
                o.put("mileageKmpl", t.mileageKmpl);
                o.put("dieselPriceInr", t.dieselPriceInr);

                JSONArray pts = new JSONArray();
                if (t.routeLatLon != null) {
                    for (float v : t.routeLatLon) {
                        pts.put((double) v);
                    }
                }
                o.put("routeLatLon", pts);

                JSONArray spds = new JSONArray();
                if (t.routeSpeedsKmh != null) {
                    for (float v : t.routeSpeedsKmh) {
                        spds.put((double) v);
                    }
                }
                o.put("routeSpeedsKmh", spds);
                arr.put(o);
            }
            root.put("trips", arr);

            File out = new File(context.getFilesDir(), CACHE_FILE);
            try (FileOutputStream fos = new FileOutputStream(out, false)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    public static TripParser.DashboardSummary load(Context context) {
        File in = new File(context.getFilesDir(), CACHE_FILE);
        if (!in.exists()) {
            return null;
        }
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(in), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
            JSONObject root = new JSONObject(sb.toString());
            TripParser.DashboardSummary summary = new TripParser.DashboardSummary();
            summary.parserVersion = root.optInt("parserVersion", 1);
            summary.sourceFolder = root.optString("sourceFolder", "");
            summary.totalDistanceKm = root.optDouble("totalDistanceKm", 0.0);
            summary.totalDurationMs = root.optLong("totalDurationMs", 0L);
            summary.totalMovingTimeMs = root.optLong("totalMovingTimeMs", 0L);
            summary.overallAvgSpeedKmh = root.optDouble("overallAvgSpeedKmh", 0.0);
            summary.peakSpeedKmh = root.optDouble("peakSpeedKmh", 0.0);

            JSONArray arr = root.optJSONArray("trips");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    TripParser.TripStats t = new TripParser.TripStats();
                    t.fileName = o.optString("fileName", "");
                    t.filePath = o.optString("filePath", "");
                    t.customName = o.optString("customName", "");
                    t.fileLength = o.optLong("fileLength", 0L);
                    t.fileLastModified = o.optLong("fileLastModified", 0L);
                    t.pointCount = o.optInt("pointCount", 0);
                    t.startEpochMs = o.optLong("startEpochMs", 0L);
                    t.endEpochMs = o.optLong("endEpochMs", 0L);
                    t.distanceKm = o.optDouble("distanceKm", 0.0);
                    t.cityKm = o.optDouble("cityKm", 0.0);
                    t.cruisingKm = o.optDouble("cruisingKm", 0.0);
                    t.fastKm = o.optDouble("fastKm", 0.0);
                    t.durationMs = o.optLong("durationMs", 0L);
                    t.movingTimeMs = o.optLong("movingTimeMs", 0L);
                    t.stoppedTimeMs = o.optLong("stoppedTimeMs", 0L);
                    t.cityTimeMs = o.optLong("cityTimeMs", 0L);
                    t.cruisingTimeMs = o.optLong("cruisingTimeMs", 0L);
                    t.fastTimeMs = o.optLong("fastTimeMs", 0L);
                    t.maxSpeedKmh = o.optDouble("maxSpeedKmh", 0.0);
                    t.avgSpeedKmh = o.optDouble("avgSpeedKmh", 0.0);
                    t.avgMovingSpeedKmh = o.optDouble("avgMovingSpeedKmh", 0.0);
                    t.stopCount = o.optInt("stopCount", 0);
                    t.longestStopMs = o.optLong("longestStopMs", 0L);
                    t.harshBrakeCount = o.optInt("harshBrakeCount", 0);
                    t.rapidAccelCount = o.optInt("rapidAccelCount", 0);
                    t.sharpTurnCount = o.optInt("sharpTurnCount", 0);
                    t.ecoScore = o.optInt("ecoScore", 0);
                    t.minAltitudeM = o.optDouble("minAltitudeM", 0.0);
                    t.maxAltitudeM = o.optDouble("maxAltitudeM", 0.0);
                    t.elevationGainM = o.optDouble("elevationGainM", 0.0);
                    t.hasAltitude = o.optBoolean("hasAltitude", false);
                    t.avgAccuracyM = o.optDouble("avgAccuracyM", 0.0);
                    t.avgSatellites = o.optDouble("avgSatellites", 0.0);
                    t.startLat = o.optDouble("startLat", 0.0);
                    t.startLon = o.optDouble("startLon", 0.0);
                    t.endLat = o.optDouble("endLat", 0.0);
                    t.endLon = o.optDouble("endLon", 0.0);
                    t.startPlace = o.optString("startPlace", "");
                    t.endPlace = o.optString("endPlace", "");
                    t.mileageKmpl = o.optDouble("mileageKmpl", 22.0);
                    t.dieselPriceInr = o.optDouble("dieselPriceInr", 95.20);

                    JSONArray pts = o.optJSONArray("routeLatLon");
                    if (pts != null) {
                        t.routeLatLon = new float[pts.length()];
                        for (int j = 0; j < pts.length(); j++) {
                            t.routeLatLon[j] = (float) pts.optDouble(j, 0.0);
                        }
                    }
                    JSONArray spds = o.optJSONArray("routeSpeedsKmh");
                    if (spds != null) {
                        t.routeSpeedsKmh = new float[spds.length()];
                        for (int j = 0; j < spds.length(); j++) {
                            t.routeSpeedsKmh[j] = (float) spds.optDouble(j, 0.0);
                        }
                    }
                    if (t.pointCount >= 2 && t.distanceKm >= TripParser.MIN_TRIP_DISTANCE_KM) {
                        summary.trips.add(t);
                    }
                }
            }
            TripParser.recomputeSummaryTotals(summary);
            return summary;
        } catch (Exception e) {
            return null;
        }
    }
}
