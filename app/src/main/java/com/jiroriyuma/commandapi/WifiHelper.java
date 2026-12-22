package com.jiroriyuma.commandapi;

import android.content.Context;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/**
 * Nearby Wi-Fi networks. Needs ACCESS_FINE_LOCATION (Android's scan-result APIs are location
 * APIs) and, on Android 13+, NEARBY_WIFI_DEVICES.
 */
final class WifiHelper {

    private WifiHelper() {}

    static JSONObject scan(Context context) throws JSONException {
        if (!Permissions.has(context, android.Manifest.permission.ACCESS_FINE_LOCATION)) {
            throw new SecurityException("Wi-Fi scan needs location permission (not granted)");
        }
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wifi == null) throw new IllegalStateException("Wi-Fi is not available on this device");
        if (!wifi.isWifiEnabled()) throw new IllegalStateException("Wi-Fi is turned off");

        wifi.startScan(); // deprecated and throttled by the OS, but the only public API for this
        List<ScanResult> results = wifi.getScanResults(); // may be from a slightly earlier scan

        JSONArray list = new JSONArray();
        for (ScanResult r : results) {
            String capabilities = r.capabilities == null ? "" : r.capabilities;
            list.put(new JSONObject()
                    .put("ssid", r.SSID)
                    .put("bssid", r.BSSID) // the access point's MAC address
                    .put("levelDbm", r.level)
                    .put("frequencyMHz", r.frequency)
                    .put("capabilities", capabilities)
                    .put("wps", capabilities.contains("WPS")));
        }
        String name = connectedName(wifi);
        return new JSONObject().put("connected", name == null ? JSONObject.NULL : name)
                .put("count", list.length()).put("networks", list);
    }

    /** The name of the Wi-Fi the phone is on, or null if not connected or Android hides it. */
    @SuppressWarnings("deprecation")
    private static String connectedName(WifiManager wifi) {
        android.net.wifi.WifiInfo info = wifi.getConnectionInfo();
        String ssid = info == null ? null : info.getSSID();
        if (ssid == null || ssid.equals("<unknown ssid>") || ssid.equals("0x")) return null;
        return ssid.replaceAll("^\"|\"$", "");
    }
}
