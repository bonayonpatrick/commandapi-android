package com.jiroriyuma.commandapi;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Turning Bluetooth on/off and scanning for nearby devices. Since Android 13 (API 33) a normal
 * app can no longer toggle Bluetooth without the user tapping the system prompt; enable()/
 * disable() throw a SecurityException there (set() reports that clearly instead of silently
 * failing). Scanning needs BLUETOOTH_SCAN (Android 12+) or location permission (older versions).
 */
final class BluetoothHelper {

    private BluetoothHelper() {}

    @SuppressLint("MissingPermission")
    static JSONObject set(Context context, boolean on) throws JSONException {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) throw new IllegalStateException("This device has no Bluetooth adapter");
        requirePermission(context);
        try {
            boolean changed = on ? adapter.enable() : adapter.disable();
            if (!changed) throw new IllegalStateException("Bluetooth did not change state (it may already be " + (on ? "on" : "off") + ")");
        } catch (SecurityException e) {
            throw new SecurityException("Android " + Build.VERSION.SDK_INT + " blocks apps from "
                    + (on ? "enabling" : "disabling") + " Bluetooth directly; the user has to use the system toggle");
        }
        return new JSONObject().put("enabled", on);
    }

    /** Whether Bluetooth is on right now. "state" is ON, OFF, TURNING_ON or TURNING_OFF; "enabled" is true only for ON. */
    @SuppressLint("MissingPermission")
    static JSONObject get(Context context) throws JSONException {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) return new JSONObject().put("supported", false).put("enabled", false).put("state", "NO_ADAPTER");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !Permissions.has(context, android.Manifest.permission.BLUETOOTH_CONNECT)) {
            throw new SecurityException("Reading the Bluetooth state needs the BLUETOOTH_CONNECT permission (not granted)");
        }
        int state = adapter.getState();
        String name;
        switch (state) {
            case BluetoothAdapter.STATE_ON:          name = "ON"; break;
            case BluetoothAdapter.STATE_OFF:         name = "OFF"; break;
            case BluetoothAdapter.STATE_TURNING_ON:  name = "TURNING_ON"; break;
            case BluetoothAdapter.STATE_TURNING_OFF: name = "TURNING_OFF"; break;
            default:                                 name = "UNKNOWN";
        }
        return new JSONObject().put("supported", true).put("enabled", state == BluetoothAdapter.STATE_ON).put("state", name);
    }

    @SuppressLint("MissingPermission")
    static JSONObject scan(Context context, int seconds) throws JSONException, InterruptedException {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) throw new IllegalStateException("This device has no Bluetooth adapter");
        if (!adapter.isEnabled()) throw new IllegalStateException("Bluetooth is turned off");
        requirePermission(context);

        JSONArray found = new JSONArray();
        CountDownLatch finished = new CountDownLatch(1);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                if (BluetoothDevice.ACTION_FOUND.equals(intent.getAction())) {
                    BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    short rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE);
                    if (device == null) return;
                    try {
                        found.put(new JSONObject()
                                .put("name", device.getName())
                                .put("address", device.getAddress())
                                .put("bonded", device.getBondState() == BluetoothDevice.BOND_BONDED)
                                .put("rssiDbm", rssi == Short.MIN_VALUE ? JSONObject.NULL : rssi));
                    } catch (JSONException ignored) { }
                } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(intent.getAction())) {
                    finished.countDown();
                }
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        context.registerReceiver(receiver, filter);
        try {
            adapter.startDiscovery();
            finished.await(Math.max(1, seconds), TimeUnit.SECONDS);
        } finally {
            adapter.cancelDiscovery();
            try { context.unregisterReceiver(receiver); } catch (IllegalArgumentException ignored) { }
        }
        return new JSONObject().put("count", found.length()).put("devices", found);
    }

    private static void requirePermission(Context context) {
        String permission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? android.Manifest.permission.BLUETOOTH_CONNECT
                : android.Manifest.permission.ACCESS_FINE_LOCATION;
        if (!Permissions.has(context, permission)) {
            throw new SecurityException("Bluetooth needs the " + permission + " permission (not granted)");
        }
    }
}
