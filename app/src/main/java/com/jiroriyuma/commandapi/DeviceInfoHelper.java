package com.jiroriyuma.commandapi;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import org.json.JSONException;
import org.json.JSONObject;

final class DeviceInfoHelper {

    private DeviceInfoHelper() {}

    static JSONObject getDeviceInfo(Context context) throws JSONException {
        DisplayMetrics metrics = new DisplayMetrics();
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (wm != null) wm.getDefaultDisplay().getRealMetrics(metrics);

        return new JSONObject()
                .put("manufacturer", Build.MANUFACTURER)
                .put("brand", Build.BRAND)
                .put("model", Build.MODEL)
                .put("device", Build.DEVICE)
                .put("board", Build.BOARD)
                .put("androidVersion", Build.VERSION.RELEASE)
                .put("sdkInt", Build.VERSION.SDK_INT)
                .put("screenWidthPx", metrics.widthPixels)
                .put("screenHeightPx", metrics.heightPixels)
                .put("density", metrics.density)
                .put("uptimeMillis", SystemClock.elapsedRealtime());
    }
}
