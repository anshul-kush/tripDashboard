package com.tablet.tripdashboard;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lightweight on-demand reverse geocoder for trip start/end locations.
 * Uses Android's built-in Geocoder with per-run coordinate caching and safe offline fallback.
 */
public final class LocationResolver {

    public interface ProgressListener {
        void onProgress(int current, int total, int updatedCount);
    }

    private LocationResolver() {
    }

    public static void populateMissingPlaces(Context context, List<TripParser.TripStats> trips) {
        refreshPlaces(context, trips, false, null);
    }

    public static int refreshPlaces(
            Context context,
            List<TripParser.TripStats> trips,
            boolean forceAll,
            ProgressListener listener) {
        if (context == null || trips == null || trips.isEmpty() || !Geocoder.isPresent()) {
            return 0;
        }
        Geocoder geocoder = new Geocoder(context, Locale.getDefault());
        Map<String, String> memCache = new HashMap<>();

        int total = trips.size();
        int updated = 0;

        for (int i = 0; i < total; i++) {
            TripParser.TripStats t = trips.get(i);
            boolean changed = false;

            if ((forceAll || isEmpty(t.startPlace)) && (t.startLat != 0.0 || t.startLon != 0.0)) {
                String resolved = resolveShortName(geocoder, memCache, t.startLat, t.startLon);
                if (!resolved.isEmpty()) {
                    t.startPlace = resolved;
                    changed = true;
                }
            }
            if ((forceAll || isEmpty(t.endPlace)) && (t.endLat != 0.0 || t.endLon != 0.0)) {
                String resolved = resolveShortName(geocoder, memCache, t.endLat, t.endLon);
                if (!resolved.isEmpty()) {
                    t.endPlace = resolved;
                    changed = true;
                }
            }

            if (changed) {
                updated++;
            }
            if (listener != null) {
                listener.onProgress(i + 1, total, updated);
            }
        }
        return updated;
    }

    private static String resolveShortName(Geocoder geocoder, Map<String, String> memCache, double lat, double lon) {
        String key = String.format(Locale.US, "%.3f,%.3f", lat, lon);
        if (memCache.containsKey(key)) {
            return memCache.get(key);
        }
        String name = "";
        try {
            List<Address> list = geocoder.getFromLocation(lat, lon, 1);
            if (list != null && !list.isEmpty()) {
                Address a = list.get(0);
                name = firstNonEmpty(
                        a.getSubLocality(),
                        a.getLocality(),
                        a.getThoroughfare(),
                        a.getSubAdminArea(),
                        a.getFeatureName());
            }
        } catch (Exception ignored) {
        }
        if (name != null && !name.isEmpty()) {
            memCache.put(key, name);
        }
        return name != null ? name : "";
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v.trim();
            }
        }
        return "";
    }

    private static boolean isEmpty(String s) {
        return s == null || s.trim().isEmpty();
    }
}
