package com.jiroriyuma.commandapi;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.UUID;

/** Settings changed from the main screen, plus the device id. They survive app and phone restarts. */
final class Settings {
    static final String KEEP_CPU_AWAKE = "keep_cpu_awake";
    static final String USE_SOCKET_IO = "use_socket_io";
    static final String SOCKET_IO_URL = "socket_io_url";
    static final String AUTH_TOKEN = "auth_token";
    private static final String DEVICE_ID = "device_id";

    private Settings() {}

    static SharedPreferences prefs(Context context) { return context.getSharedPreferences("settings", Context.MODE_PRIVATE); }

    /** Config.KEEP_CPU_AWAKE is only the value used before the button is ever pressed. */
    static boolean keepCpuAwake(Context context) { return prefs(context).getBoolean(KEEP_CPU_AWAKE, Config.KEEP_CPU_AWAKE); }

    static void setKeepCpuAwake(Context context, boolean on) { prefs(context).edit().putBoolean(KEEP_CPU_AWAKE, on).apply(); }

    /** Config.USE_SOCKET_IO is only the value used before the button is ever pressed. */
    static boolean useSocketIo(Context context) { return prefs(context).getBoolean(USE_SOCKET_IO, Config.USE_SOCKET_IO); }

    static void setUseSocketIo(Context context, boolean on) { prefs(context).edit().putBoolean(USE_SOCKET_IO, on).apply(); }

    /** The Socket.IO relay address. Config.SOCKET_IO_ADDRESS is only the value used until a new one is saved. Never ends with a slash. */
    static String socketIoUrl(Context context) {
        String url = prefs(context).getString(SOCKET_IO_URL, "");
        return clean(url.isEmpty() ? Config.SOCKET_IO_ADDRESS : url);
    }

    static void setSocketIoUrl(Context context, String url) { prefs(context).edit().putString(SOCKET_IO_URL, clean(url)).apply(); }

    /**
     * The password of the Socket.IO relay, sent as "Authorization: Bearer <token>" on the socket connection and on every file upload and download.
     * Empty (the default) means the relay is open and no header is sent. This is separate from Config.AUTH_TOKEN, which protects the TCP server.
     */
    static String authToken(Context context) { return prefs(context).getString(AUTH_TOKEN, "").trim(); }

    static void setAuthToken(Context context, String token) { prefs(context).edit().putString(AUTH_TOKEN, token.trim()).apply(); }

    private static String clean(String url) {
        url = url.trim();
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        return url;
    }

    /** A random id made up the first time it's needed and kept after that, so the Socket.IO relay can tell this phone apart from others. */
    static String deviceId(Context context) {
        SharedPreferences prefs = prefs(context);
        String id = prefs.getString(DEVICE_ID, null);
        if (id != null) return id;
        id = UUID.randomUUID().toString();
        prefs.edit().putString(DEVICE_ID, id).apply();
        return id;
    }
}
