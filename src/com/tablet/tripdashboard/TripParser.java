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
 * Lightweight on-demand parser for GPSLogger CSV files.
 */
public final class TripParser {

    private static final double EARTH_RADIUS_M = 6371000.0;
    private static final double MAX_ACCURACY_M = 35.0;
    private static final double MOVING_THRESHOLD_KMH = 2.0;
    private static final double MAX_PLAUSIBLE_SPEED_KMH = 220.0;
    private static final long MIN_STOP_DURATION_MS = 15_000L;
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
        public float[] routeLatLon;
        public float[] routeSpeedsKmh;
        public double mileageKmpl;
        public double dieselPriceInr;

        public String displayTitle() {
            if (customName != null && !customName.trim().isEmpty()) {
                return customName.trim();
            }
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
        List<String> searched = new ArrayList<>();

        for (File dir : directories) {
            if (dir == null) {
                continue;
            }
            searched.add(dir.getAbsolutePath());
            if (!dir.exists() || !dir.isDirectory()) {
                continue;
            }
            File[] files = dir.listFiles((d, name) -> {
                String lower = name.toLowerCase(Locale.US);
                return lower.endsWith(".csv") && !lower.equals("trip_summary.csv");
            });
            if (files != null) {
                csvFiles.addAll(Arrays.asList(files));
            }
        }

        summary.sourceFolder = searched.isEmpty() ? "" : searched.get(0);
        Collections.sort(csvFiles, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));

        for (File f : csvFiles) {
            String key = cacheKey(f.getName(), f.length(), f.lastModified());
            TripStats cached = cachedByKey != null ? cachedByKey.get(key) : null;
            TripStats stats = cached != null ? cached : parseFile(f);
            if (stats != null && stats.pointCount >= 2 && stats.distanceKm >= MIN_TRIP_DISTANCE_KM) {
                stats.filePath = f.getAbsolutePath();
                if (cached == null) {
                    stats.fileLength = f.length();
                    stats.fileLastModified = f.lastModified();
                    stats.mileageKmpl = newTripMileageKmpl;
                    stats.dieselPriceInr = newTripDieselInr;
                }
                summary.trips.add(stats);
            } else if (stats != null && stats.distanceKm < MIN_TRIP_DISTANCE_KM) {
                f.delete();
                summary.removedShortTrips++;
            }
        }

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

    private static TripStats parseFile(File file) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                return null;
            }
            String[] headers = headerLine.split(",");
            Map<String, Integer> col = new HashMap<>();
            for (int i = 0; i < headers.length; i++) {
                col.put(headers[i].trim().toLowerCase(Locale.US), i);
            }

            Integer timeIdx = col.get("time");
            Integer latIdx = col.get("lat");
            Integer lonIdx = col.get("lon");
            if (timeIdx == null || latIdx == null || lonIdx == null) {
                return null;
            }
            Integer elevIdx = col.get("elevation");
            Integer accIdx = col.get("accuracy");
            Integer spdIdx = col.get("speed");
            Integer satIdx = col.get("satellites");

            TripStats stats = new TripStats();
            stats.fileName = file.getName();
            stats.filePath = file.getAbsolutePath();
            stats.minAltitudeM = Double.MAX_VALUE;
            stats.maxAltitudeM = -Double.MAX_VALUE;

            List<Double> ptsLat = new ArrayList<>();
            List<Double> ptsLon = new ArrayList<>();
            List<Double> ptsSpeed = new ArrayList<>();

            long prevTime = -1L;
            double prevLat = 0;
            double prevLon = 0;
            double prevElev = Double.NaN;
            long currentStopMs = 0L;
            boolean inStop = false;

            double sumAcc = 0;
            int countAcc = 0;
            double sumSat = 0;
            int countSat = 0;

            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) {
                    continue;
                }
                String[] parts = line.split(",", -1);
                if (parts.length <= Math.max(timeIdx, Math.max(latIdx, lonIdx))) {
                    continue;
                }

                long ts = parseTimestamp(parts[timeIdx]);
                double lat = parseDouble(parts[latIdx], Double.NaN);
                double lon = parseDouble(parts[lonIdx], Double.NaN);
                if (ts <= 0 || Double.isNaN(lat) || Double.isNaN(lon)) {
                    continue;
                }

                double acc = accIdx != null && accIdx < parts.length ? parseDouble(parts[accIdx], Double.NaN) : Double.NaN;
                if (!Double.isNaN(acc) && acc > MAX_ACCURACY_M) {
                    continue;
                }

                if (!Double.isNaN(acc)) {
                    sumAcc += acc;
                    countAcc++;
                }
                if (satIdx != null && satIdx < parts.length) {
                    double sat = parseDouble(parts[satIdx], Double.NaN);
                    if (!Double.isNaN(sat) && sat >= 0) {
                        sumSat += sat;
                        countSat++;
                    }
                }

                double elev = elevIdx != null && elevIdx < parts.length ? parseDouble(parts[elevIdx], Double.NaN) : Double.NaN;
                if (!Double.isNaN(elev)) {
                    stats.hasAltitude = true;
                    if (elev < stats.minAltitudeM) stats.minAltitudeM = elev;
                    if (elev > stats.maxAltitudeM) stats.maxAltitudeM = elev;
                    if (!Double.isNaN(prevElev) && elev > prevElev && (elev - prevElev) < 100.0) {
                        stats.elevationGainM += (elev - prevElev);
                    }
                    prevElev = elev;
                }

                double reportedSpeedMs = spdIdx != null && spdIdx < parts.length ? parseDouble(parts[spdIdx], Double.NaN) : Double.NaN;

                if (stats.pointCount == 0) {
                    stats.startEpochMs = ts;
                    stats.startLat = lat;
                    stats.startLon = lon;
                }
                stats.endEpochMs = ts;
                stats.endLat = lat;
                stats.endLon = lon;
                stats.pointCount++;

                double speedKmh = (!Double.isNaN(reportedSpeedMs) && reportedSpeedMs >= 0)
                        ? reportedSpeedMs * 3.6
                        : 0.0;

                if (prevTime > 0 && ts > prevTime) {
                    long dtMs = ts - prevTime;
                    double segDistM = haversineMeters(prevLat, prevLon, lat, lon);
                    double impliedSpeedKmh = (segDistM / (dtMs / 1000.0)) * 3.6;

                    if (impliedSpeedKmh <= MAX_PLAUSIBLE_SPEED_KMH) {
                        stats.distanceKm += (segDistM / 1000.0);
                    }

                    if (Double.isNaN(reportedSpeedMs) || reportedSpeedMs < 0) {
                        speedKmh = impliedSpeedKmh;
                    }

                    if (speedKmh <= MAX_PLAUSIBLE_SPEED_KMH) {
                        if (speedKmh > stats.maxSpeedKmh) {
                            stats.maxSpeedKmh = speedKmh;
                        }
                        if (speedKmh >= MOVING_THRESHOLD_KMH) {
                            stats.movingTimeMs += dtMs;
                            if (speedKmh < 40.0) {
                                stats.cityTimeMs += dtMs;
                            } else if (speedKmh < 80.0) {
                                stats.cruisingTimeMs += dtMs;
                            } else {
                                stats.fastTimeMs += dtMs;
                            }
                            if (inStop && currentStopMs >= MIN_STOP_DURATION_MS) {
                                stats.stopCount++;
                                if (currentStopMs > stats.longestStopMs) {
                                    stats.longestStopMs = currentStopMs;
                                }
                            }
                            inStop = false;
                            currentStopMs = 0L;
                        } else {
                            stats.stoppedTimeMs += dtMs;
                            inStop = true;
                            currentStopMs += dtMs;
                        }
                    }
                }

                ptsLat.add(lat);
                ptsLon.add(lon);
                ptsSpeed.add(Math.min(speedKmh, MAX_PLAUSIBLE_SPEED_KMH));

                prevTime = ts;
                prevLat = lat;
                prevLon = lon;
            }

            if (inStop && currentStopMs >= MIN_STOP_DURATION_MS) {
                stats.stopCount++;
                if (currentStopMs > stats.longestStopMs) {
                    stats.longestStopMs = currentStopMs;
                }
            }

            stats.durationMs = Math.max(0L, stats.endEpochMs - stats.startEpochMs);
            if (stats.durationMs > 0) {
                stats.avgSpeedKmh = stats.distanceKm / (stats.durationMs / 3600000.0);
            }
            if (stats.movingTimeMs > 0) {
                stats.avgMovingSpeedKmh = stats.distanceKm / (stats.movingTimeMs / 3600000.0);
            }
            if (countAcc > 0) {
                stats.avgAccuracyM = sumAcc / countAcc;
            }
            if (countSat > 0) {
                stats.avgSatellites = sumSat / countSat;
            }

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
            for (int i = 0; i < packed.size(); i++) {
                stats.routeLatLon[i] = packed.get(i);
            }
            stats.routeSpeedsKmh = new float[packedSpd.size()];
            for (int i = 0; i < packedSpd.size(); i++) {
                stats.routeSpeedsKmh[i] = packedSpd.get(i);
            }

            return stats;
        } catch (Exception e) {
            return null;
        }
    }

    private static long parseTimestamp(String raw) {
        if (raw == null) return -1L;
        String s = raw.trim();
        if (s.isEmpty()) return -1L;
        try {
            return OffsetDateTime.parse(s).toInstant().toEpochMilli();
        } catch (Exception ignored) {
        }
        try {
            return Instant.parse(s).toEpochMilli();
        } catch (Exception ignored) {
        }
        return -1L;
    }

    private static double parseDouble(String raw, double fallback) {
        if (raw == null) return fallback;
        String s = raw.trim();
        if (s.isEmpty()) return fallback;
        try {
            return Double.parseDouble(s);
        } catch (Exception e) {
            return fallback;
        }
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
        if (hrs > 0) {
            return String.format(Locale.US, "%dh %02dm", hrs, mins);
        }
        if (mins > 0) {
            return String.format(Locale.US, "%dm %02ds", mins, secs);
        }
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
