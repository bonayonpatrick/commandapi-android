package com.jiroriyuma.commandapi;

import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.Manifest;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.util.Log;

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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;

final class SensorsHelper {

    private static final String TAG = "SensorsHelper";

    /** The whole command gives up after this long, whatever the phone's sensor service is doing: the reply is then success:false. See Config. */
    private static final int RESPONSE_LIMIT_MS = Config.SENSOR_READ_RESPONSE_LIMIT_MS;
    /** The longest wait for readings a client can ask for with "timeout" (the rest of RESPONSE_LIMIT_MS is for starting and stopping the sensors). See Config. */
    private static final int MAX_WAIT_MS = Config.SENSOR_READ_MAX_WAIT_MS;

    /**
     * The sensor service is a system call that some phones (many vendor sensors, as on Samsung) can leave blocked for good. So the whole read
     * runs on its own thread and the command only waits for it for a limited time: a stuck sensor then gives an error, not a server that
     * never answers again. BUSY stops a second read from piling up behind one that is stuck.
     */
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "SensorsRead");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    private SensorsHelper() {}

    static JSONObject read(Context context, String filter, int timeoutMs) throws JSONException, InterruptedException {
        if (!BUSY.compareAndSet(false, true)) {
            throw new IllegalStateException("An earlier sensors_read is still stuck in the phone's sensor service. Restart the app, or read one sensor with \"sensor\".");
        }
        Future<JSONObject> future;
        try {
            future = EXECUTOR.submit(() -> {
                try {
                    return readNow(context, filter, timeoutMs);
                } finally {
                    BUSY.set(false);
                }
            });
        } catch (RuntimeException e) {
            BUSY.set(false);
            throw e;
        }
        try {
            return future.get(RESPONSE_LIMIT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new IllegalStateException("The sensors did not respond within " + RESPONSE_LIMIT_MS / 1000 + " seconds. Try again, or read one sensor with \"sensor\".");
        } catch (InterruptedException e) {
            future.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof JSONException) throw (JSONException) cause;
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            throw new IllegalStateException(String.valueOf(cause), cause);
        }
    }

    /**
     * The current value of every sensor, or only the requested one: "filter" is a sensor name or type ("lsm6dsm_acc", "android.sensor.light");
     * an exact match reads only that sensor, otherwise every sensor whose name or type contains the text ("light", "accelerometer").
     * Listens to each sensor until it reports once, or until timeoutMs has passed (200 - 8000). If no sensor reported at all, or the whole command takes more than 10 seconds, it fails (success:false). Sensors that did not report in time
     * (not moving, no permission, one-shot triggers) have "values": null. "values" holds the sensor's own numbers: for example
     * x, y, z in m/s² for the accelerometer, µT for the magnetic field, lux for light, cm for proximity.
     */
    private static JSONObject readNow(Context context, String filter, int timeoutMs) throws JSONException, InterruptedException {
        SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) throw new IllegalStateException("This device has no sensor service");
        String wanted = filter.trim().toLowerCase(Locale.ROOT);

        List<Sensor> chosen = new ArrayList<>();
        List<Sensor> exact = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Sensor s : sm.getSensorList(Sensor.TYPE_ALL)) {
            if (isOneShot(s)) continue; // trigger sensors (significant motion) never report a value on their own
            String name = nameOf(s).toLowerCase(Locale.ROOT), type = typeOf(s).toLowerCase(Locale.ROOT);
            if (!wanted.isEmpty() && !name.contains(wanted) && !type.contains(wanted)) continue;
            if (!seen.add(key(s))) continue;
            chosen.add(s);
            if (name.equals(wanted) || type.equals(wanted)) exact.add(s);
        }
        // An exact name or type ("lsm6dsm_acc", "android.sensor.light") reads only that sensor, not every sensor whose text happens to contain it
        if (!exact.isEmpty()) chosen = exact;
        if (chosen.isEmpty()) throw new IllegalStateException(wanted.isEmpty() ? "This device reports no sensors" : "No sensor matches \"" + filter + "\"");

        Map<String, JSONObject> readings = new ConcurrentHashMap<>();
        Map<String, String> problems = new ConcurrentHashMap<>(); // why a sensor was not read: shown as "error"
        int waitMs = Math.max(200, Math.min(timeoutMs, MAX_WAIT_MS));
        CountDownLatch all = new CountDownLatch(chosen.size());
        SensorEventListener listener = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent event) {
                // Runs on the callback thread: nothing may escape from here, an uncaught exception would end the whole app
                try {
                    if (event == null || event.sensor == null || event.values == null) return;
                    String key = key(event.sensor);
                    if (readings.containsKey(key)) return; // the first reading is enough
                    JSONArray values = new JSONArray();
                    for (float v : event.values) values.put(Float.isNaN(v) || Float.isInfinite(v) ? JSONObject.NULL : (Object) Double.valueOf(Float.toString(v))); // 9.78, not 9.779999732971191
                    JSONObject reading = new JSONObject().put("values", values).put("accuracy", event.accuracy);
                    if (readings.putIfAbsent(key, reading) == null) all.countDown();
                } catch (Exception e) {
                    Log.w(TAG, "Ignored a bad sensor event", e);
                }
            }

            @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
        };

        // Own thread for the callbacks, so this works from any thread and never waits on the main looper
        HandlerThread thread = new HandlerThread("SensorsRead-callbacks");
        thread.setUncaughtExceptionHandler((t, e) -> Log.e(TAG, "Sensor callback thread failed", e)); // last line of defence: log it, do not kill the app
        thread.start();
        try {
            Handler handler = new Handler(thread.getLooper());
            for (Sensor s : chosen) {
                String missing = missingPermission(context, s);
                if (missing != null) { // would never report, and on some phones registering it throws
                    problems.put(key(s), "needs the permission " + missing);
                    all.countDown();
                    continue;
                }
                try {
                    if (!sm.registerListener(listener, s, SensorManager.SENSOR_DELAY_NORMAL, handler)) {
                        problems.put(key(s), "could not be started");
                        all.countDown();
                    }
                } catch (Exception e) { // one sensor that refuses (SecurityException, bad handle...) must not stop the others
                    Log.w(TAG, "Could not register " + nameOf(s), e);
                    problems.put(key(s), "could not be started: " + e.getClass().getSimpleName());
                    all.countDown();
                }
            }
            all.await(waitMs, TimeUnit.MILLISECONDS);
        } finally {
            try {
                sm.unregisterListener(listener);
            } catch (Exception e) {
                Log.w(TAG, "unregisterListener failed", e);
            }
            thread.quit();
        }

        // Not one sensor answered: that is a failure (success:false), not a list of null values
        if (readings.isEmpty()) {
            String reason = problems.size() == chosen.size() ? " (" + problems.values().iterator().next() + ")" : "";
            throw new IllegalStateException("No sensor responded within " + waitMs / 1000 + " seconds" + reason);
        }

        JSONArray list = new JSONArray();
        for (Sensor s : chosen) {
            JSONObject reading = readings.get(key(s));
            JSONObject item = new JSONObject().put("name", nameOf(s)).put("type", typeOf(s));
            if (reading == null) {
                item.put("values", JSONObject.NULL);
                String problem = problems.get(key(s));
                if (problem != null) item.put("error", problem);
            }
            else item.put("values", reading.get("values")).put("accuracy", reading.get("accuracy"));
            list.put(item);
        }
        return new JSONObject().put("count", list.length()).put("reported", readings.size()).put("sensors", list);
    }

    private static String key(Sensor s) {
        return nameOf(s) + "#" + s.getType();
    }

    /** Some vendor sensors have no name. */
    private static String nameOf(Sensor s) {
        String name = s.getName();
        return name == null ? "sensor_" + s.getType() : name;
    }

    /**
     * The permission this sensor's type needs, if the app does not have it, else null. The Sensor class itself has no API that reports
     * this (there is no Sensor.getRequiredPermission()), so this is a hardcoded list of the sensor types Android actually gates:
     * body sensors (heart rate and related) need BODY_SENSORS, and step counting needs ACTIVITY_RECOGNITION from Android 10 (API 29) on.
     */
    private static String missingPermission(Context context, Sensor s) {
        String permission = requiredPermission(s.getType());
        if (permission == null) return null;
        return context.checkPermission(permission, Process.myPid(), Process.myUid()) == PackageManager.PERMISSION_GRANTED ? null : permission;
    }

    private static String requiredPermission(int type) {
        switch (type) {
            case Sensor.TYPE_HEART_RATE:
            case Sensor.TYPE_HEART_BEAT:
                return Manifest.permission.BODY_SENSORS;
            case Sensor.TYPE_STEP_COUNTER:
            case Sensor.TYPE_STEP_DETECTOR:
                return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ? Manifest.permission.ACTIVITY_RECOGNITION : null;
            default:
                return null;
        }
    }

    private static boolean isOneShot(Sensor s) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) return s.getReportingMode() == Sensor.REPORTING_MODE_ONE_SHOT;
        return s.getType() == Sensor.TYPE_SIGNIFICANT_MOTION;
    }

    /** getStringType() only exists from Android 4.4W (API 20); on API 19 fall back to the numeric type. */
    private static String typeOf(Sensor s) {
        String type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH ? s.getStringType() : null; // can be null on vendor sensors
        return type == null ? "type_" + s.getType() : type;
    }
}
