package com.tablet.tripdashboard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;

/**
 * Starts TripLoggerService automatically on power connect (or boot if plugged in),
 * and triggers the 2-minute traffic-light grace stop on power disconnect.
 */
public class BootPowerReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();

        if (Intent.ACTION_POWER_CONNECTED.equals(action)) {
            startLogger(context, TripLoggerService.ACTION_START);
        } else if (Intent.ACTION_POWER_DISCONNECTED.equals(action)) {
            if (TripLoggerService.isLogging()) {
                startLogger(context, TripLoggerService.ACTION_STOP_GRACE);
            }
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            Intent bat = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int plugged = bat != null ? bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) : 0;
            if (plugged != 0) {
                startLogger(context, TripLoggerService.ACTION_START);
            }
        }
    }

    private static void startLogger(Context context, String action) {
        Intent svc = new Intent(context, TripLoggerService.class);
        svc.setAction(action);
        context.startForegroundService(svc);
    }
}
