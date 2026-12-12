package com.example.commandapi;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class SensorsHelper {

    private SensorsHelper() {}

    /**
     * The current value of every sensor, or only the requested one: "filter" is a sensor name or type ("lsm6dsm_acc", "android.sensor.light");
     * an exact match reads only that sensor, otherwise every sensor whose name or type contains the text ("light", "accelerometer").
     * Listens to each sensor until it reports once, or until timeoutMs has passed (200 - 10000). Sensors that did not report in time
     * (not moving, no permission, one-shot triggers) have "values": null. "values" holds the sensor's own numbers: for example
     * x, y, z in m/s² for the accelerometer, µT for the magnetic field, lux for light, cm for proximity.
     */
    static JSONObject read(Context context, String filter, int timeoutMs) throws JSONException, InterruptedException {
        SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) throw new IllegalStateException("This device has no sensor service");
        String wanted = filter.trim().toLowerCase(Locale.ROOT);

        List<Sensor> chosen = new ArrayList<>();
        List<Sensor> exact = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Sensor s : sm.getSensorList(Sensor.TYPE_ALL)) {
            if (isOneShot(s)) continue; // trigger sensors (significant motion) never report a value on their own
            String name = s.getName().toLowerCase(Locale.ROOT), type = typeOf(s).toLowerCase(Locale.ROOT);
            if (!wanted.isEmpty() && !name.contains(wanted) && !type.contains(wanted)) continue;
            if (!seen.add(key(s))) continue;
            chosen.add(s);
            if (name.equals(wanted) || type.equals(wanted)) exact.add(s);
        }
        // An exact name or type ("lsm6dsm_acc", "android.sensor.light") reads only that sensor, not every sensor whose text happens to contain it
        if (!exact.isEmpty()) chosen = exact;
        if (chosen.isEmpty()) throw new IllegalStateException(wanted.isEmpty() ? "This device reports no sensors" : "No sensor matches \"" + filter + "\"");

        Map<String, JSONObject> readings = new ConcurrentHashMap<>();
        CountDownLatch all = new CountDownLatch(chosen.size());
        SensorEventListener listener = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent event) {
                String key = key(event.sensor);
                if (readings.containsKey(key)) return; // the first reading is enough
                try {
                    JSONArray values = new JSONArray();
                    for (float v : event.values) values.put(Float.isNaN(v) || Float.isInfinite(v) ? JSONObject.NULL : (Object) Double.valueOf(Float.toString(v))); // 9.78, not 9.779999732971191
                    JSONObject reading = new JSONObject().put("values", values).put("accuracy", event.accuracy);
                    if (readings.putIfAbsent(key, reading) == null) all.countDown();
                } catch (JSONException ignored) { }
            }

            @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
        };

        // Own thread for the callbacks, so this works from any thread and never waits on the main looper
        HandlerThread thread = new HandlerThread("SensorsRead");
        thread.start();
        try {
            Handler handler = new Handler(thread.getLooper());
            for (Sensor s : chosen) sm.registerListener(listener, s, SensorManager.SENSOR_DELAY_NORMAL, handler);
            all.await(Math.max(200, Math.min(timeoutMs, 10000)), TimeUnit.MILLISECONDS);
        } finally {
            sm.unregisterListener(listener);
            thread.quit();
        }

        JSONArray list = new JSONArray();
        for (Sensor s : chosen) {
            JSONObject reading = readings.get(key(s));
            JSONObject item = new JSONObject().put("name", s.getName()).put("type", typeOf(s));
            if (reading == null) item.put("values", JSONObject.NULL);
            else item.put("values", reading.get("values")).put("accuracy", reading.get("accuracy"));
            list.put(item);
        }
        return new JSONObject().put("count", list.length()).put("reported", readings.size()).put("sensors", list);
    }

    private static String key(Sensor s) {
        return s.getName() + "#" + s.getType();
    }

    private static boolean isOneShot(Sensor s) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) return s.getReportingMode() == Sensor.REPORTING_MODE_ONE_SHOT;
        return s.getType() == Sensor.TYPE_SIGNIFICANT_MOTION;
    }

    /** getStringType() only exists from Android 4.4W (API 20); on API 19 fall back to the numeric type. */
    private static String typeOf(Sensor s) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH ? s.getStringType() : "type_" + s.getType();
    }
}
