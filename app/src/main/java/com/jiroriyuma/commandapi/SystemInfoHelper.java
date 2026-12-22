package com.jiroriyuma.commandapi;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Environment;
import android.os.StatFs;

import org.json.JSONException;
import org.json.JSONObject;

/** Reads the RAM and internal storage usage. Sizes are in bytes. */
final class SystemInfoHelper {

    private SystemInfoHelper() {}

    static JSONObject getSystemInfo(Context context) throws JSONException {
        return new JSONObject().put("ram", ram(context)).put("storage", storage());
    }

    private static JSONObject ram(Context context) throws JSONException {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return JsonUtils.error("ActivityManager unavailable");
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(info);
        return usage(info.totalMem, info.totalMem - info.availMem).put("lowMemory", info.lowMemory);
    }

    /** The internal data partition, the one apps and their cache live on. */
    private static JSONObject storage() throws JSONException {
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            return usage(stat.getTotalBytes(), stat.getTotalBytes() - stat.getAvailableBytes());
        } catch (Exception e) {
            return JsonUtils.error(e);
        }
    }

    private static JSONObject usage(long total, long used) throws JSONException {
        double percent = total > 0 ? Math.round(used * 1000.0 / total) / 10.0 : 0;
        return new JSONObject().put("totalBytes", total).put("usedBytes", used).put("freeBytes", total - used).put("percent", percent);
    }
}
