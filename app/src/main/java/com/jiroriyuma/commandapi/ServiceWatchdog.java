package com.jiroriyuma.commandapi;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

/**
 * Starts {@link CommandService} back up if it is ever found not running.
 * {@code START_STICKY} already asks Android to restart a killed foreground service, but that
 * restart can be delayed or skipped by aggressive OEM battery managers (common on Chinese
 * Android skins) or when Android decides not to restart it after repeated crashes. This is a
 * second, independent path: a recurring alarm that checks and, if needed, restarts the service,
 * plus an immediate restart when the app's task is swiped away from Recents.
 */
public final class ServiceWatchdog extends BroadcastReceiver {

    private static final String TAG = "ServiceWatchdog";
    private static final String ACTION_CHECK = "com.jiroriyuma.commandapi.action.CHECK_SERVICE";
    private static final long INTERVAL_MS = 15_000; // how often the watchdog checks

    @Override
    public void onReceive(Context context, Intent intent) {
        schedule(context); // re-arm first: do this even if starting the service below throws
        Log.i(TAG, "Watchdog check: restarting the command service"); // onStartCommand is a no-op if it's already running
        start(context);
    }

    /** Arms (or re-arms) the recurring check. Safe to call repeatedly. */
    static void schedule(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = pendingIntent(context);
        long next = SystemClock.elapsedRealtime() + INTERVAL_MS;
        // ...AndAllowWhileIdle so the check still fires in Doze. Android 12+ requires the
        // SCHEDULE_EXACT_ALARM permission for an exact alarm, and on Android 14+ that permission
        // is not granted automatically, so fall back to an inexact alarm rather than crash.
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, next, pi);
            } else {
                am.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, next, pi);
            }
        } catch (SecurityException e) {
            Log.w(TAG, "No permission for an exact alarm; the watchdog will fire late instead of crashing", e);
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, next, pi);
        }
    }

    static void cancel(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(pendingIntent(context));
    }

    static void start(Context context) {
        Intent service = new Intent(context, CommandService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(service);
        else context.startService(service);
    }

    private static PendingIntent pendingIntent(Context context) {
        Intent intent = new Intent(context, ServiceWatchdog.class).setAction(ACTION_CHECK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getBroadcast(context, 0, intent, flags);
    }
}
