package com.tablet.tripdashboard;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Lightweight standalone GPS trip logger service with dynamic persistent status notification:
 * Acquiring GPS / Logging Drive / Paused (Stationary) / Paused (Manual) / Power Off (2m grace).
 */
public class TripLoggerService extends Service implements LocationListener {

    public static final String ACTION_START = "com.tablet.tripdashboard.ACTION_START_LOG";
    public static final String ACTION_STOP_GRACE = "com.tablet.tripdashboard.ACTION_STOP_GRACE";
    public static final String ACTION_STOP_NOW = "com.tablet.tripdashboard.ACTION_STOP_NOW";
    public static final String ACTION_PAUSE = "com.tablet.tripdashboard.ACTION_PAUSE_LOG";
    public static final String ACTION_RESUME = "com.tablet.tripdashboard.ACTION_RESUME_LOG";

    private static final String CHANNEL_ID = "trip_logger_channel";
    private static final int NOTIF_ID = 1001;
    private static final long GRACE_STOP_MS = 120_000L; // 2 min traffic-light grace
    private static final long STATIONARY_THRESHOLD_MS = 30_000L; // 30s stationary -> Paused (Stationary)
    private static final long TICK_MS = 10_000L;
    private static final long LOG_INTERVAL_MS = 2_000L;
    private static final float LOG_DISTANCE_M = 5.0f;
    private static final float MAX_ACCURACY_M = 35.0f;
    private static final float MOVING_SPEED_MS = 2.0f / 3.6f;

    private static volatile boolean loggingActive = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocationManager locationManager;
    private BufferedWriter csvWriter;
    private File currentFile;

    private int loggedPoints = 0;
    private double sessionDistKm = 0.0;
    private double lastSpeedKmh = 0.0;
    private double lastLat = Double.NaN;
    private double lastLon = Double.NaN;
    private long lastMoveEpochMs = 0L;
    private boolean manualPaused = false;
    private boolean inGraceStop = false;

    private final Runnable statusTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!loggingActive) return;
            refreshNotification();
            handler.postDelayed(this, TICK_MS);
        }
    };

    private final Runnable graceStopRunnable = () -> {
        closeWriter();
        stopLocationUpdates();
        handler.removeCallbacks(statusTickRunnable);
        loggingActive = false;
        manualPaused = false;
        inGraceStop = false;
        stopForeground(true);
        stopSelf();
    };

    public static boolean isLogging() {
        return loggingActive;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null && intent.getAction() != null ? intent.getAction() : ACTION_START;

        if (ACTION_STOP_NOW.equals(action)) {
            handler.removeCallbacks(graceStopRunnable);
            graceStopRunnable.run();
            return START_NOT_STICKY;
        }

        if (ACTION_STOP_GRACE.equals(action)) {
            if (!loggingActive) {
                stopSelf();
                return START_NOT_STICKY;
            }
            inGraceStop = true;
            handler.removeCallbacks(graceStopRunnable);
            handler.postDelayed(graceStopRunnable, GRACE_STOP_MS);
            refreshNotification();
            return START_STICKY;
        }

        if (ACTION_PAUSE.equals(action)) {
            if (loggingActive) {
                manualPaused = true;
                refreshNotification();
            }
            return START_STICKY;
        }

        if (ACTION_RESUME.equals(action)) {
            if (loggingActive) {
                manualPaused = false;
                lastMoveEpochMs = System.currentTimeMillis();
                refreshNotification();
            }
            return START_STICKY;
        }

        // ACTION_START
        inGraceStop = false;
        manualPaused = false;
        handler.removeCallbacks(graceStopRunnable);
        if (!loggingActive) {
            sessionDistKm = 0.0;
            lastSpeedKmh = 0.0;
            lastLat = Double.NaN;
            lastLon = Double.NaN;
            lastMoveEpochMs = 0L;
            openNewCsv();
            startLocationUpdates();
            loggingActive = true;
            handler.removeCallbacks(statusTickRunnable);
            handler.postDelayed(statusTickRunnable, TICK_MS);
        }
        startForeground(NOTIF_ID, buildCurrentNotification());
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(graceStopRunnable);
        handler.removeCallbacks(statusTickRunnable);
        stopLocationUpdates();
        closeWriter();
        loggingActive = false;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startLocationUpdates() {
        if (locationManager == null) return;
        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, LOG_INTERVAL_MS, LOG_DISTANCE_M, this, Looper.getMainLooper());
            }
        } catch (SecurityException ignored) {
        }
    }

    private void stopLocationUpdates() {
        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
            } catch (Exception ignored) {
            }
        }
    }

    private void openNewCsv() {
        closeWriter();
        loggedPoints = 0;
        try {
            File dir = new File(Environment.getExternalStorageDirectory(), "GPSLogger");
            if (!dir.exists()) dir.mkdirs();
            String stamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.US)
                    .withZone(ZoneId.systemDefault())
                    .format(Instant.now());
            currentFile = new File(dir, "td_" + stamp + ".csv");
            csvWriter = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(currentFile, false), StandardCharsets.UTF_8));
            csvWriter.write("time,lat,lon,elevation,accuracy,bearing,speed,satellites,provider\n");
            csvWriter.flush();
        } catch (Exception ignored) {
            csvWriter = null;
        }
    }

    private void closeWriter() {
        if (csvWriter != null) {
            try {
                csvWriter.flush();
                csvWriter.close();
            } catch (Exception ignored) {
            }
            csvWriter = null;
        }
    }

    @Override
    public void onLocationChanged(Location loc) {
        if (loc == null || csvWriter == null || manualPaused) return;
        if (loc.hasAccuracy() && loc.getAccuracy() > MAX_ACCURACY_M) return;

        long now = System.currentTimeMillis();
        float spdMs = loc.hasSpeed() ? loc.getSpeed() : 0.0f;
        lastSpeedKmh = spdMs * 3.6;

        if (!Double.isNaN(lastLat) && !Double.isNaN(lastLon)) {
            float[] res = new float[1];
            Location.distanceBetween(lastLat, lastLon, loc.getLatitude(), loc.getLongitude(), res);
            if (spdMs >= MOVING_SPEED_MS || res[0] >= 5.0f) {
                sessionDistKm += (res[0] / 1000.0);
                lastMoveEpochMs = now;
            }
        } else {
            lastMoveEpochMs = now;
        }
        lastLat = loc.getLatitude();
        lastLon = loc.getLongitude();

        try {
            String iso = DateTimeFormatter.ISO_OFFSET_DATE_TIME
                    .withZone(ZoneId.systemDefault())
                    .format(Instant.ofEpochMilli(loc.getTime() > 0 ? loc.getTime() : now));
            String elev = loc.hasAltitude() ? String.format(Locale.US, "%.1f", loc.getAltitude()) : "";
            String acc = loc.hasAccuracy() ? String.format(Locale.US, "%.1f", loc.getAccuracy()) : "";
            String brg = loc.hasBearing() ? String.format(Locale.US, "%.1f", loc.getBearing()) : "";
            String spd = loc.hasSpeed() ? String.format(Locale.US, "%.2f", loc.getSpeed()) : "";
            int sats = loc.getExtras() != null ? loc.getExtras().getInt("satellites", 0) : 0;

            csvWriter.write(String.format(Locale.US, "%s,%.6f,%.6f,%s,%s,%s,%s,%d,%s\n",
                    iso, loc.getLatitude(), loc.getLongitude(), elev, acc, brg, spd, sats,
                    loc.getProvider() != null ? loc.getProvider() : "gps"));
            loggedPoints++;
            if (loggedPoints % 3 == 0) {
                csvWriter.flush();
                refreshNotification();
            }
        } catch (Exception ignored) {
        }
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}

    private void createNotificationChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Trip Logger", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildCurrentNotification() {
        String title;
        String text;
        if (inGraceStop) {
            title = "Trip Dashboard • Power Off";
            text = String.format(Locale.US, "Stopping in 2m unless power returns • %.1f km", sessionDistKm);
        } else if (manualPaused) {
            title = "Trip Dashboard • Paused (Manual)";
            text = String.format(Locale.US, "Tap Resume to continue • %.1f km logged", sessionDistKm);
        } else if (loggedPoints == 0) {
            title = "Trip Dashboard • Acquiring GPS…";
            text = "Waiting for outdoor satellite fix";
        } else {
            long idleMs = lastMoveEpochMs > 0 ? (System.currentTimeMillis() - lastMoveEpochMs) : 0L;
            if (idleMs >= STATIONARY_THRESHOLD_MS) {
                title = "Trip Dashboard • Paused (Stationary)";
                text = String.format(Locale.US, "Car stationary %s • %.1f km logged",
                        TripParser.formatDuration(idleMs), sessionDistKm);
            } else {
                title = "Trip Dashboard • Logging Drive";
                text = String.format(Locale.US, "%.1f km • %.0f km/h • %d pts",
                        sessionDistKm, lastSpeedKmh, loggedPoints);
            }
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent toggleIntent = new Intent(this, TripLoggerService.class);
        toggleIntent.setAction(manualPaused ? ACTION_RESUME : ACTION_PAUSE);
        PendingIntent togglePi = PendingIntent.getService(
                this, 2, toggleIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, TripLoggerService.class);
        stopIntent.setAction(ACTION_STOP_NOW);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, manualPaused ? "Resume" : "Pause", togglePi).build())
                .addAction(new Notification.Action.Builder(null, "Stop", stopPi).build())
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build();
    }

    private void refreshNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildCurrentNotification());
        }
    }
}
