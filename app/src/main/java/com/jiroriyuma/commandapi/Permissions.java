package com.jiroriyuma.commandapi;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.Process;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class Permissions {

    private Permissions() {}

    /** Works on every API level: before Android 6 manifest permissions are granted at install time. */
    static boolean has(Context context, String permission) {
        return context.checkPermission(permission, Process.myPid(), Process.myUid()) == PackageManager.PERMISSION_GRANTED;
    }

    /** Whether list_files, upload_file and request_file can reach all files on the phone, not only the app's cache folder. */
    static boolean hasAllFilesAccess(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return Environment.isExternalStorageManager();
        return has(context, Manifest.permission.READ_EXTERNAL_STORAGE) && has(context, Manifest.permission.WRITE_EXTERNAL_STORAGE);
    }

    /** Runtime permissions the app wants and does not have yet. */
    static String[] missing(Context context) {
        List<String> wanted = new ArrayList<>(Arrays.asList(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) wanted.add(Manifest.permission.POST_NOTIFICATIONS);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            wanted.add(Manifest.permission.BLUETOOTH_SCAN);
            wanted.add(Manifest.permission.BLUETOOTH_CONNECT);
        }

        // Android 6-10: ordinary storage permissions. Android 11+ needs "all files access" instead, which is granted in Settings (see hasAllFilesAccess)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            wanted.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            wanted.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }

        List<String> missing = new ArrayList<>();
        for (String permission : wanted) if (!has(context, permission)) missing.add(permission);
        return missing.toArray(new String[0]);
    }
}
