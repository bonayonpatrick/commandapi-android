package com.jiroriyuma.commandapi;

import android.Manifest;
import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

/** Foreground service that keeps the command transport alive: notification plus the wake and Wi-Fi locks.
 *  Runs the local TCP server, or a Socket.IO client instead (the "Socket.IO" button, default Config.USE_SOCKET_IO) — see CommandServer / SocketIoSession. */
public class CommandService extends Service implements CommandServer.Listener, SocketIoSession.Listener, SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String TAG = "CommandService";
    private static final String CHANNEL_ID = "command_server";
    private static final int NOTIFICATION_ID = 1;

    private CommandServer tcpServer;
    private SocketIoSession socketSession;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private boolean destroyed;
    private boolean stoppedByUser;

    static final String ACTION_STOP = "com.jiroriyuma.commandapi.action.STOP";

    /** True once the user has pressed Stop and not Start again since: MainActivity uses this to show the right menu item. */
    @SuppressWarnings("deprecation") // getRunningServices is restricted to the caller's own services on modern Android anyway, which is all this needs
    static boolean isRunning(Context context) {
        android.app.ActivityManager am = (android.app.ActivityManager) context.getSystemService(ACTIVITY_SERVICE);
        for (android.app.ActivityManager.RunningServiceInfo info : am.getRunningServices(Integer.MAX_VALUE)) {
            if (CommandService.class.getName().equals(info.service.getClassName())) return true;
        }
        return false;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stoppedByUser = true; // read by onDestroy, so it does not get the watchdog to bring the service back
            ServiceWatchdog.cancel(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running()) return START_STICKY; // already running: starting the service again changes nothing
        try {
            createChannel();
            startForegroundCompat(buildNotification(Settings.useSocketIo(this) ? "Connecting..." : "Starting server..."));
            acquireLocks();
            Settings.prefs(this).registerOnSharedPreferenceChangeListener(this); // the main-screen buttons apply without a restart
            startTransport();
            ServiceWatchdog.schedule(this); // belt-and-suspenders: catches kills that START_STICKY misses or an OEM delays
            return START_STICKY; // Android restarts the service if it gets killed
        } catch (Exception e) {
            Log.e(TAG, "Could not start the command transport", e); // e.g. a permission was refused
            stopSelf();
            return START_NOT_STICKY;
        }
    }

    private boolean running() { return tcpServer != null || socketSession != null; }

    /** Starts the transport chosen by the "Socket.IO" button: the Socket.IO client, or else the local TCP server. */
    private synchronized void startTransport() throws Exception {
        if (destroyed) return;
        if (Settings.useSocketIo(this)) {
            updateNotification("Connecting...");
            socketSession = new SocketIoSession(this, new CommandHandler(this, new DeviceOrientation(this)), this, Settings.deviceId(this));
            socketSession.start();
        } else {
            updateNotification("Starting server...");
            tcpServer = new CommandServer(new CommandHandler(this, new DeviceOrientation(this)), this);
            tcpServer.start();
        }
    }

    private synchronized void stopTransport() {
        if (tcpServer != null) tcpServer.stop();
        if (socketSession != null) socketSession.stop();
        tcpServer = null;
        socketSession = null;
    }

    /** Swaps the transport when the button changes. Does nothing if the right one is already running. */
    private synchronized void applyTransport() {
        if (destroyed || !running()) return;
        boolean wantSocketIo = Settings.useSocketIo(this);
        if (wantSocketIo == (socketSession != null)) return;
        stopTransport();
        try {
            startTransport();
        } catch (Exception e) {
            Log.e(TAG, "Could not switch the command transport", e);
            stopSelf();
        }
    }

    /** Reconnects to the new address or with the new password when they are changed while the Socket.IO client is running. */
    private synchronized void restartSocketIo() {
        if (destroyed || socketSession == null) return;
        stopTransport();
        try {
            startTransport();
        } catch (Exception e) {
            Log.e(TAG, "Could not reconnect to the new Socket.IO address", e);
            stopSelf();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public synchronized void onDestroy() {
        destroyed = true;
        Settings.prefs(this).unregisterOnSharedPreferenceChangeListener(this); // before releaseLocks(), so nothing re-acquires the CPU lock
        stopTransport();
        releaseLocks();
        stopForeground(true);
        if (!stoppedByUser) ServiceWatchdog.schedule(this); // in case this onDestroy is itself the kill: the next alarm tick brings the service back
        super.onDestroy();
    }

    /** Some OEMs kill the whole app (service included) instead of just removing it from Recents.
     *  Restart right away rather than waiting for the next watchdog tick or for START_STICKY. */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (!stoppedByUser) ServiceWatchdog.start(this);
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public IBinder onBind(Intent intent) { return null; } // not a bound service

    /** Shows the addresses the server can be reached on. Called from the server thread. */
    @Override
    public synchronized void onListening(String addresses) {
        updateNotification(addresses + " | port " + Config.PORT);
    }

    /** Shows the Socket.IO connection state. Called from the socket's own thread. */
    @Override
    public synchronized void onStatus(String text) {
        updateNotification(text);
    }

    private void updateNotification(String text) {
        if (destroyed) return; // would leave a stuck notification behind
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTIFICATION_ID, buildNotification(text));
    }

    /** Called on the main thread when a setting changes on the main screen. The key is null when all settings are cleared (Android 11+). */
    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (key == null || Settings.KEEP_CPU_AWAKE.equals(key)) applyCpuLock();
        if (key == null || Settings.USE_SOCKET_IO.equals(key)) applyTransport();
        if (key == null || Settings.SOCKET_IO_URL.equals(key) || Settings.AUTH_TOKEN.equals(key)) restartSocketIo(); // the address or the password changed
    }

    // Keeps Wi-Fi connected while the screen is off. The CPU lock follows the "Keep CPU awake" button: it is the biggest battery drain
    @SuppressWarnings("deprecation") // Wi-Fi lock modes are deprecated on new Android, where they hardly matter in the background
    private void acquireLocks() {
        wakeLock = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CommandService:wake");
        wakeLock.setReferenceCounted(false); // one acquire() or release() decides the state, however often the button is pressed
        applyCpuLock();

        // FULL keeps the connection but leaves Wi-Fi power saving on; HIGH_PERF turned it off and kept the radio fully awake
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL, "CommandService:wifi");
        wifiLock.setReferenceCounted(false);
        wifiLock.acquire();
    }

    /** Holds the CPU lock while the button is ON, drops it when OFF. */
    private void applyCpuLock() {
        if (Settings.keepCpuAwake(this)) wakeLock.acquire();
        else if (wakeLock.isHeld()) wakeLock.release();
    }

    private void releaseLocks() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
    }

    // Notification channel is required on Android 8.0 and newer
    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        // IMPORTANCE_LOW: the notification stays quiet
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Command server", NotificationManager.IMPORTANCE_LOW);
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(channel);
    }

    @SuppressWarnings("deprecation") // Builder(Context) is still needed below Android 8
    private Notification buildNotification(String text) {
        boolean hasChannels = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O;
        Notification.Builder builder = hasChannels ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        return builder.setContentTitle("Command server running")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text)) // expandable, so a long address list is not cut off
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setOngoing(true)
                .build();
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) startForeground(NOTIFICATION_ID, notification, foregroundType());
        else startForeground(NOTIFICATION_ID, notification);
    }

    /** Declares only the types whose permission is granted: Android 14 refuses a type without its permission. */
    @TargetApi(Build.VERSION_CODES.R)
    private int foregroundType() {
        int type = 0;
        if (Permissions.has(this, Manifest.permission.CAMERA)) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
        if (Permissions.has(this, Manifest.permission.RECORD_AUDIO)) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        if (Permissions.has(this, Manifest.permission.ACCESS_FINE_LOCATION) || Permissions.has(this, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
        }
        return type;
    }
}
