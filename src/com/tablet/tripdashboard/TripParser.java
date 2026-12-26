package com.tablet.tripdashboard;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reliable on-demand parser for GPSLogger CSV files with noise filtering,
 * auto-splitting across parked gaps, smoothed speed/acceleration, and Eco scoring.
 */
public final class TripParser {

    private static final double EARTH_RADIUS_M = 6371000.0;
    private static final double MAX_ACCURACY_M = 25.0;
    private static final double MAX_HDOP = 3.0;
    private static final int MIN_SATELLITES = 5;
    private static final double MAX_ACCURACY_FOR_EVENTS_M = 15.0;
    private static final double MOVING_THRESHOLD_KMH = 2.0;
    private static final double MAX_PLAUSIBLE_SPEED_KMH = 160.0;
    private static final long MIN_STOP_DURATION_MS = 15_000L;
    private static final long MAX_IDLE_GAP_MS = 180_000L;
    private static final long SPLIT_GAP_MS = 600_000L; // 10 min parked gap splits into a new trip
    private static final long WARMUP_GAP_MS = 30_000L;
    private static final long EVENT_COOLDOWN_MS = 10_000L;
    private static final long TURN_COOLDOWN_MS = 8_000L;
    public static final double MIN_TRIP_DISTANCE_KM = 0.200;

    public static final class TripStats {
        public String fileName;
        public String filePath;
        public String customName;
        public long fileLength;
        public long fileLastModified;
        public int pointCount;
        public long startEpochMs;
        public long endEpochMs;
        public double distanceKm;
        public double cityKm;
        public double cruisingKm;
        public double fastKm;
        public long durationMs;
        public long movingTimeMs;
        public long stoppedTimeMs;
        public long cityTimeMs;
        public long cruisingTimeMs;
        public long fastTimeMs;
        public double maxSpeedKmh;
        public double avgSpeedKmh;
        public double avgMovingSpeedKmh;
        public int stopCount;
        public long longestStopMs;
        public int harshBrakeCount;
        public int rapidAccelCount;
        public int sharpTurnCount;
        public int ecoScore;
        public double minAltitudeM;
        public double maxAltitudeM;
        public double elevationGainM;
        public boolean hasAltitude;
        public double avgAccuracyM;
        public double avgSatellites;
        public double startLat;
        public double startLon;
        public double endLat;
        public double endLon;
        public String startPlace;
        public String endPlace;
        public float[] routeLatLon;
        public float[] routeSpeedsKmh;
        public double mileageKmpl;
        public double dieselPriceInr;

        public String displayTitle() {
            if (customName != null && !customName.trim().isEmpty()) {
                return customName.trim();
            }
            boolean hasStart = startPlace != null && !startPlace.trim().isEmpty();
            boolean hasEnd = endPlace != null && !endPlace.trim().isEmpty();
            if (hasStart && hasEnd) {
                String s = startPlace.trim();
                String e = endPlace.trim();
                return s.equalsIgnoreCase(e) ? s : (s + " → " + e);
            }
            if (hasStart) return startPlace.trim();
            if (hasEnd) return endPlace.trim();
            return formatTime(startEpochMs);
        }
    }

    public static final class DashboardSummary {
        public final List<TripStats> trips = new ArrayList<>();
        public double totalDistanceKm;
        public long totalDurationMs;
        public long totalMovingTimeMs;
        public double overallAvgSpeedKmh;
        public double peakSpeedKmh;
        public String sourceFolder;
        public int removedShortTrips;
        public int parserVersion = TripCache.PARSER_VERSION;
    }

    private static final class RawPoint {
        long ts;
        double lat, lon, elev, acc, sat, hdop, repSpeedMs, bearing;
        boolean hasElev, hasAcc, hasSat, hasHdop, hasRepSpeed, hasBearing;
    }

    private TripParser() {
    }

    public static DashboardSummary parseDirectories(
            Map<String, TripStats> cachedByKey,
            double newTripMileageKmpl,
            double newTripDieselInr,
            File... directories) {
        DashboardSummary summary = new DashboardSummary();
        List<File> csvFiles = new ArrayList<>();
        for (File dir : directories) {
            if (dir != null && dir.exists() && dir.isDirectory()) {
                if (summary.sourceFolder == null) {
                    summary.sourceFolder = dir.getAbsolutePath();
                }
                File[] found = dir.listFiles((d, name) ->
                        name.toLowerCase(Locale.US).endsWith(".csv")
                                && !name.equalsIgnoreCase("trip_summary.csv"));
                if (found != null) {
                    csvFiles.addAll(Arrays.asList(found));
                }
            }
        }

        Collections.sort(csvFiles, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));

        for (File f : csvFiles) {
            List<TripStats> parsedList = parseFile(f);
            if (parsedList == null || parsedList.isEmpty()) {
                continue;
            }
            boolean allShort = true;
            for (TripStats stats : parsedList) {
                if (stats.distanceKm >= MIN_TRIP_DISTANCE_KM) {
                    allShort = false;
                    String key = cacheKey(stats.fileName, f.length(), f.lastModified());
                    TripStats prev = cachedByKey != null ? cachedByKey.get(key) : null;
                    if (prev != null) {
                        stats.customName = prev.customName;
                        stats.startPlace = prev.startPlace;
                        stats.endPlace = prev.endPlace;
                        stats.mileageKmpl = prev.mileageKmpl > 0 ? prev.mileageKmpl : newTripMileageKmpl;
                        stats.dieselPriceInr = prev.dieselPriceInr > 0 ? prev.dieselPriceInr : newTripDieselInr;
                    } else {
                        stats.mileageKmpl = newTripMileageKmpl;
                        stats.dieselPriceInr = newTripDieselInr;
                    }
                    stats.fileLength = f.length();
                    stats.fileLastModified = f.lastModified();
                    summary.trips.add(stats);
                }
            }
            if (allShort) {
                f.delete();
                summary.removedShortTrips++;
            }
        }

        Collections.sort(summary.trips, (a, b) -> Long.compare(b.startEpochMs, a.startEpochMs));
        recomputeSummaryTotals(summary);
        return summary;
    }

    public static void recomputeSummaryTotals(DashboardSummary summary) {
        summary.totalDistanceKm = 0;
        summary.totalDurationMs = 0;
        summary.totalMovingTimeMs = 0;
        summary.peakSpeedKmh = 0;
        for (TripStats t : summary.trips) {
            summary.totalDistanceKm += t.distanceKm;
            summary.totalDurationMs += t.durationMs;
            summary.totalMovingTimeMs += t.movingTimeMs;
            if (t.maxSpeedKmh > summary.peakSpeedKmh) {
                summary.peakSpeedKmh = t.maxSpeedKmh;
            }
        }
        summary.overallAvgSpeedKmh = summary.totalDurationMs > 0
                ? summary.totalDistanceKm / (summary.totalDurationMs / 3600000.0)
                : 0.0;
    }

    public static String cacheKey(String fileName, long length, long lastModified) {
        return fileName + "|" + length + "|" + lastModified;
    }

    private static List<TripStats> parseFile(File file) {
        List<RawPoint> validPoints = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null) return null;

            String[] headers = headerLine.split(",");
            Map<String, Integer> col = new HashMap<>();
            for (int i = 0; i < headers.length; i++) {
                col.put(headers[i].trim().toLowerCase(Locale.US), i);
            }

            Integer timeIdx = col.get("time");
            Integer latIdx = col.get("lat");
            Integer lonIdx = col.get("lon");
            if (timeIdx == null || latIdx == null || lonIdx == null) return null;

            Integer elevIdx = col.get("elevation");
            Integer accIdx = col.get("accuracy");
            Integer brgIdx = col.get("bearing");
            Integer spdIdx = col.get("speed");
            Integer satIdx = col.get("satellites");
            Integer hdopIdx = col.get("hdop");

            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                String[] parts = line.split(",", -1);
                if (parts.length <= Math.max(timeIdx, Math.max(latIdx, lonIdx))) continue;

                long ts = parseTimestamp(parts[timeIdx]);
                double lat = parseDouble(parts[latIdx], Double.NaN);
                double lon = parseDouble(parts[lonIdx], Double.NaN);
                if (ts <= 0 || Double.isNaN(lat) || Double.isNaN(lon)) continue;

                double acc = accIdx != null && accIdx < parts.length ? parseDouble(parts[accIdx], Double.NaN) : Double.NaN;
                if (!Double.isNaN(acc) && acc > MAX_ACCURACY_M) continue;

                double sat = satIdx != null && satIdx < parts.length ? parseDouble(parts[satIdx], Double.NaN) : Double.NaN;
                if (!Double.isNaN(sat) && sat >= 0 && sat < MIN_SATELLITES) continue;

                double hdop = hdopIdx != null && hdopIdx < parts.length ? parseDouble(parts[hdopIdx], Double.NaN) : Double.NaN;
                if (!Double.isNaN(hdop) && hdop > MAX_HDOP) continue;

                RawPoint p = new RawPoint();
                p.ts = ts;
                p.lat = lat;
                p.lon = lon;
                p.acc = acc; p.hasAcc = !Double.isNaN(acc);
                p.sat = sat; p.hasSat = !Double.isNaN(sat) && sat >= 0;
                p.hdop = hdop; p.hasHdop = !Double.isNaN(hdop);
                if (elevIdx != null && elevIdx < parts.length) {
                    p.elev = parseDouble(parts[elevIdx], Double.NaN);
                    p.hasElev = !Double.isNaN(p.elev);
                }
                if (spdIdx != null && spdIdx < parts.length) {
                    p.repSpeedMs = parseDouble(parts[spdIdx], Double.NaN);
                    p.hasRepSpeed = !Double.isNaN(p.repSpeedMs) && p.repSpeedMs >= 0;
                }
                if (brgIdx != null && brgIdx < parts.length) {
                    p.bearing = parseDouble(parts[brgIdx], Double.NaN);
                    p.hasBearing = !Double.isNaN(p.bearing) && p.bearing >= 0;
                }
                validPoints.add(p);
            }
        } catch (Exception e) {
            return null;
        }

        if (validPoints.size() < 2) return null;

        // Auto-split into segments on parked gaps > SPLIT_GAP_MS (10 min)
        List<List<RawPoint>> segments = new ArrayList<>();
        List<RawPoint> cur = new ArrayList<>();
        for (RawPoint p : validPoints) {
            if (!cur.isEmpty() && (p.ts - cur.get(cur.size() - 1).ts) > SPLIT_GAP_MS) {
                if (cur.size() >= 2) segments.add(cur);
                cur = new ArrayList<>();
            }
            cur.add(p);
        }
        if (cur.size() >= 2) segments.add(cur);

        List<TripStats> results = new ArrayList<>();
        boolean multi = segments.size() > 1;
        for (int sIdx = 0; sIdx < segments.size(); sIdx++) {
            String name = multi ? (file.getName() + "#" + (sIdx + 1)) : file.getName();
            TripStats stats = buildTripStats(name, file.getAbsolutePath(), segments.get(sIdx));
            if (stats != null) {
                results.add(stats);
            }
        }
        return results;
    }

    private static TripStats buildTripStats(String fileName, String filePath, List<RawPoint> pts) {
        if (pts.size() < 4) return null;

        TripStats stats = new TripStats();
        stats.fileName = fileName;
        stats.filePath = filePath;
        stats.minAltitudeM = Double.MAX_VALUE;
        stats.maxAltitudeM = -Double.MAX_VALUE;

        // Trim first 2 warm-up points after start
        int startIndex = Math.min(2, pts.size() - 2);

        List<Double> ptsLat = new ArrayList<>();
        List<Double> ptsLon = new ArrayList<>();
        List<Double> ptsSpeed = new ArrayList<>();

        double[] rawSpeeds = new double[pts.size()];
        for (int i = startIndex; i < pts.size(); i++) {
            RawPoint p = pts.get(i);
            double spd = p.hasRepSpeed ? p.repSpeedMs * 3.6 : 0.0;
            if (i > startIndex) {
                RawPoint prev = pts.get(i - 1);
                long dtMs = p.ts - prev.ts;
                if (dtMs > 0 && dtMs <= MAX_IDLE_GAP_MS) {
                    double distM = haversineMeters(prev.lat, prev.lon, p.lat, p.lon);
                    double imp = (distM / (dtMs / 1000.0)) * 3.6;
                    if (!p.hasRepSpeed || (spd > 60.0 && spd > imp * 1.5 + 20.0)) {
                        spd = imp;
                    }
                } else {
                    spd = 0.0;
                }
            }
            rawSpeeds[i] = Math.min(spd, MAX_PLAUSIBLE_SPEED_KMH);
        }

        // 3-point median smoothed speed
        double[] smoothSpeeds = new double[pts.size()];
        for (int i = startIndex; i < pts.size(); i++) {
            if (i == startIndex || i == pts.size() - 1) {
                smoothSpeeds[i] = rawSpeeds[i];
            } else {
                smoothSpeeds[i] = median3(rawSpeeds[i - 1], rawSpeeds[i], rawSpeeds[i + 1]);
            }
        }

        double prevElev = Double.NaN;
        long currentStopMs = 0L;
        boolean inStop = false;
        double sumAcc = 0; int countAcc = 0;
        double sumSat = 0; int countSat = 0;

        long lastBrakeTs = -1L, lastAccelTs = -1L, lastTurnTs = -1L;
        boolean prevWasBrake = false, prevWasAccel = false;
        int warmupSkip = 0;

        for (int i = startIndex; i < pts.size(); i++) {
            RawPoint p = pts.get(i);
            if (p.hasAcc) { sumAcc += p.acc; countAcc++; }
            if (p.hasSat) { sumSat += p.sat; countSat++; }
            if (p.hasElev) {
                stats.hasAltitude = true;
                if (p.elev < stats.minAltitudeM) stats.minAltitudeM = p.elev;
                if (p.elev > stats.maxAltitudeM) stats.maxAltitudeM = p.elev;
                if (!Double.isNaN(prevElev) && p.elev > prevElev && (p.elev - prevElev) < 100.0) {
                    stats.elevationGainM += (p.elev - prevElev);
                }
                prevElev = p.elev;
            }

            if (stats.pointCount == 0) {
                stats.startEpochMs = p.ts;
                stats.startLat = p.lat;
                stats.startLon = p.lon;
            }
            stats.endEpochMs = p.ts;
            stats.endLat = p.lat;
            stats.endLon = p.lon;
            stats.pointCount++;

            double speedKmh = smoothSpeeds[i];

            if (i > startIndex) {
                RawPoint prev = pts.get(i - 1);
                long dtMs = p.ts - prev.ts;
                if (dtMs > WARMUP_GAP_MS) {
                    warmupSkip = 2;
                }
                if (dtMs > MAX_IDLE_GAP_MS) {
                    if (inStop && currentStopMs >= MIN_STOP_DURATION_MS) {
                        stats.stopCount++;
                        if (currentStopMs > stats.longestStopMs) stats.longestStopMs = currentStopMs;
                    }
                    inStop = false;
                    currentStopMs = 0L;
                } else if (dtMs > 0) {
                    double segDistM = haversineMeters(prev.lat, prev.lon, p.lat, p.lon);
                    double imp = (segDistM / (dtMs / 1000.0)) * 3.6;

                    // If gap > 30s at nearly the same location (<50m), car was stopped (e.g. traffic light ignition off)
                    if (dtMs > WARMUP_GAP_MS && segDistM < 50.0) {
                        stats.stoppedTimeMs += dtMs;
                        inStop = true;
                        currentStopMs += dtMs;
                    } else {
                        if (speedKmh < MOVING_THRESHOLD_KMH) {
                            segDistM = 0.0; // Never accumulate distance while stationary
                        }
                        double segDistKm = (imp <= MAX_PLAUSIBLE_SPEED_KMH && warmupSkip == 0) ? (segDistM / 1000.0) : 0.0;
                        stats.distanceKm += segDistKm;

                        if (warmupSkip == 0 && (!p.hasAcc || p.acc <= MAX_ACCURACY_FOR_EVENTS_M) && speedKmh > stats.maxSpeedKmh) {
                            stats.maxSpeedKmh = speedKmh;
                        }

                        if (speedKmh >= MOVING_THRESHOLD_KMH) {
                            stats.movingTimeMs += dtMs;
                            if (speedKmh < 40.0) {
                                stats.cityTimeMs += dtMs;
                                stats.cityKm += segDistKm;
                            } else if (speedKmh < 80.0) {
                                stats.cruisingTimeMs += dtMs;
                                stats.cruisingKm += segDistKm;
                            } else {
                                stats.fastTimeMs += dtMs;
                                stats.fastKm += segDistKm;
                            }
                            if (inStop && currentStopMs >= MIN_STOP_DURATION_MS) {
                                stats.stopCount++;
                                if (currentStopMs > stats.longestStopMs) stats.longestStopMs = currentStopMs;
                            }
                            inStop = false;
                            currentStopMs = 0L;
                        } else {
                            stats.stoppedTimeMs += dtMs;
                            inStop = true;
                            currentStopMs += dtMs;
                        }

                        // Harsh Braking, Rapid Acceleration & Sharp Cornering (1-4s dt, accurate fixes, smoothed speed + cooldown)
                        if (warmupSkip == 0 && dtMs >= 1000L && dtMs <= 4000L && (!p.hasAcc || p.acc <= MAX_ACCURACY_FOR_EVENTS_M)) {
                            double dtSec = dtMs / 1000.0;
                            double accelMs2 = ((speedKmh - smoothSpeeds[i - 1]) / 3.6) / dtSec;
                            if (accelMs2 <= -3.0 && (lastBrakeTs < 0 || (p.ts - lastBrakeTs) >= EVENT_COOLDOWN_MS)) {
                                stats.harshBrakeCount++;
                                lastBrakeTs = p.ts;
                            }
                            if (accelMs2 >= 2.5 && (lastAccelTs < 0 || (p.ts - lastAccelTs) >= EVENT_COOLDOWN_MS)) {
                                stats.rapidAccelCount++;
                                lastAccelTs = p.ts;
                            }

                            if (speedKmh >= 25.0 && p.hasBearing && prev.hasBearing && dtMs <= 3000L) {
                                double dBrg = Math.abs(((p.bearing - prev.bearing + 540.0) % 360.0) - 180.0);
                                if (dBrg >= 45.0 && (lastTurnTs < 0 || (p.ts - lastTurnTs) >= TURN_COOLDOWN_MS)) {
                                    stats.sharpTurnCount++;
                                    lastTurnTs = p.ts;
                                }
                            }
                        }
                    }
                }
                if (warmupSkip > 0) warmupSkip--;
            }

            ptsLat.add(p.lat);
            ptsLon.add(p.lon);
            ptsSpeed.add(speedKmh);
        }

        if (inStop && currentStopMs >= MIN_STOP_DURATION_MS) {
            stats.stopCount++;
            if (currentStopMs > stats.longestStopMs) stats.longestStopMs = currentStopMs;
        }

        stats.durationMs = stats.movingTimeMs + stats.stoppedTimeMs;
        if (stats.durationMs > 0) stats.avgSpeedKmh = stats.distanceKm / (stats.durationMs / 3600000.0);
        if (stats.movingTimeMs > 0) stats.avgMovingSpeedKmh = stats.distanceKm / (stats.movingTimeMs / 3600000.0);
        if (countAcc > 0) stats.avgAccuracyM = sumAcc / countAcc;
        if (countSat > 0) stats.avgSatellites = sumSat / countSat;

        // Eco / Smoothness score (0-100) normalized per 10 km
        double dist10 = Math.max(0.5, stats.distanceKm / 10.0);
        double eventsPer10Km = (stats.harshBrakeCount + stats.rapidAccelCount + stats.sharpTurnCount) / dist10;
        double idlePct = stats.durationMs > 0 ? (stats.stoppedTimeMs * 100.0 / stats.durationMs) : 0.0;
        int rawScore = (int) Math.round(100.0 - Math.min(60.0, eventsPer10Km * 8.0) - Math.min(25.0, idlePct * 0.35));
        stats.ecoScore = Math.max(0, Math.min(100, rawScore));

        // Downsample route preview to at most 250 points
        int totalPts = ptsLat.size();
        int step = Math.max(1, totalPts / 250);
        List<Float> packed = new ArrayList<>();
        List<Float> packedSpd = new ArrayList<>();
        for (int i = 0; i < totalPts; i += step) {
            packed.add(ptsLat.get(i).floatValue());
            packed.add(ptsLon.get(i).floatValue());
            packedSpd.add(ptsSpeed.get(i).floatValue());
        }
        if (totalPts > 1 && (totalPts - 1) % step != 0) {
            packed.add(ptsLat.get(totalPts - 1).floatValue());
            packed.add(ptsLon.get(totalPts - 1).floatValue());
            packedSpd.add(ptsSpeed.get(totalPts - 1).floatValue());
        }
        stats.routeLatLon = new float[packed.size()];
        for (int i = 0; i < packed.size(); i++) stats.routeLatLon[i] = packed.get(i);
        stats.routeSpeedsKmh = new float[packedSpd.size()];
        for (int i = 0; i < packedSpd.size(); i++) stats.routeSpeedsKmh[i] = packedSpd.get(i);

        return stats;
    }

    private static double median3(double a, double b, double c) {
        if (a > b) { double t = a; a = b; b = t; }
        if (b > c) { b = c; }
        if (a > b) { b = a; }
        return b;
    }

    private static long parseTimestamp(String raw) {
        if (raw == null) return -1L;
        String s = raw.trim();
        if (s.isEmpty()) return -1L;
        try { return OffsetDateTime.parse(s).toInstant().toEpochMilli(); } catch (Exception ignored) {}
        try { return Instant.parse(s).toEpochMilli(); } catch (Exception ignored) {}
        return -1L;
    }

    private static double parseDouble(String raw, double fallback) {
        if (raw == null) return fallback;
        String s = raw.trim();
        if (s.isEmpty()) return fallback;
        try { return Double.parseDouble(s); } catch (Exception e) { return fallback; }
    }

    private static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return EARTH_RADIUS_M * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    public static String formatDuration(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long hrs = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        if (hrs > 0) return String.format(Locale.US, "%dh %02dm", hrs, mins);
        if (mins > 0) return String.format(Locale.US, "%dm %02ds", mins, secs);
        return String.format(Locale.US, "%ds", secs);
    }

    public static String formatTime(long epochMs) {
        if (epochMs <= 0) return "--";
        return DateTimeFormatter.ofPattern("dd MMM HH:mm", Locale.US)
                .withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(epochMs));
    }

    public static String formatIso(long epochMs) {
        if (epochMs <= 0) return "";
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME
                .withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(epochMs));
    }
}
