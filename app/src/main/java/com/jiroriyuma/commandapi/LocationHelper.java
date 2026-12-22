package com.jiroriyuma.commandapi;

import android.Manifest;
import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A fresh fix from every enabled provider, falling back to the last known one. */
final class LocationHelper {

    private static final int WAIT_SECONDS = 10;

    private LocationHelper() {}

    @SuppressWarnings({"MissingPermission", "deprecation"})
    static JSONObject get(Context context) throws JSONException, InterruptedException {
        if (!Permissions.has(context, Manifest.permission.ACCESS_FINE_LOCATION)
                && !Permissions.has(context, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            throw new SecurityException("Location permission is not granted");
        }
        LocationManager manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        java.util.List<String> providers = manager.getProviders(true);
        providers.remove(LocationManager.PASSIVE_PROVIDER);
        if (providers.isEmpty()) throw new IllegalStateException("Location is turned off");

        final Map<String, Location> fresh = new ConcurrentHashMap<>();
        final CountDownLatch waiting = new CountDownLatch(providers.size());
        LocationListener listener = new LocationListener() {
            @Override public void onLocationChanged(Location l) {
                if (fresh.put(l.getProvider(), l) == null) waiting.countDown();
            }
            // Required on old Android versions
            @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
            @Override public void onProviderEnabled(String provider) {}
            @Override public void onProviderDisabled(String provider) {}
        };
        try {
            for (String provider : providers) {
                try {
                    manager.requestSingleUpdate(provider, listener, Looper.getMainLooper());
                } catch (SecurityException | IllegalArgumentException e) {
                    waiting.countDown(); // e.g. GPS with only approximate permission
                }
            }
            waiting.await(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            manager.removeUpdates(listener);
        }

        JSONArray list = new JSONArray();
        for (String provider : providers) {
            Location l = fresh.get(provider);
            boolean isFresh = l != null;
            if (l == null) {
                try {
                    l = manager.getLastKnownLocation(provider);
                } catch (SecurityException e) {
                    continue;
                }
            }
            if (l == null) continue;
            JSONObject o = new JSONObject().put("provider", provider).put("fresh", isFresh)
                    .put("latitude", l.getLatitude()).put("longitude", l.getLongitude())
                    .put("time", l.getTime())
                    .put("ageSeconds", Math.max(0, (System.currentTimeMillis() - l.getTime()) / 1000));
            if (l.hasAccuracy()) o.put("accuracyMeters", l.getAccuracy());
            if (l.hasAltitude()) o.put("altitudeMeters", l.getAltitude());
            if (l.hasSpeed()) o.put("speedMps", l.getSpeed());
            if (l.hasBearing()) o.put("bearingDegrees", l.getBearing());
            list.put(o);
        }
        if (list.length() == 0) throw new IllegalStateException("No location yet: try again near a window or outdoors");
        return new JSONObject().put("locations", list);
    }
}
