package com.jiroriyuma.commandapi;

import android.content.Context;
import android.hardware.Camera;
import android.media.MediaScannerConnection;
import android.os.Environment;
import android.os.PowerManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

/**
 * Runs commands and builds their JSON answer: {"success":true,"command":"camera","filename":"camera.jpg","filesize":48213}.
 * To add a command: add a case to execute() and write the method. Throw to fail: the exception text becomes "message".
 */
@SuppressWarnings("deprecation")
final class CommandHandler {

    /** Keeps the CPU awake until closed. */
    interface AwakeLock extends AutoCloseable {
        @Override
        void close();
    }

    private static final String TAG = "CommandHandler";

    private final Context context;
    private final PowerManager.WakeLock requestLock;
    private final Flashlight flashlight = new Flashlight();
    private final AudioPlayer audioPlayer = new AudioPlayer();
    private final PhotoCapture photoCapture;
    private final VideoCapture videoCapture;
    private final AudioRecorder audioRecorder;

    CommandHandler(Context context, DeviceOrientation orientation) {
        this.context = context;
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        this.requestLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CommandService:request");
        this.requestLock.setReferenceCounted(false);
        this.photoCapture = new PhotoCapture(orientation);
        this.videoCapture = new VideoCapture(context, orientation);
        this.audioRecorder = new AudioRecorder(context);
    }

    /** Hold this while a request is served, even when Config.KEEP_CPU_AWAKE is off. The timeout means a bug can never keep the CPU awake forever. */
    AwakeLock keepAwake() {
        requestLock.acquire(Config.REQUEST_WAKE_LOCK_MS);
        return requestLock::release;
    }

    /** Frees the torch and the player. Called once, when the server stops. */
    void release() {
        flashlight.release();
        audioPlayer.stop();
    }

    /** A file in the cache folder, or null if the name is not a plain file name (no folders, no ".."). */
    File cacheFile(String name) {
        boolean plain = !name.isEmpty() && !name.equals(".") && !name.equals("..") && name.indexOf('/') < 0 && name.indexOf('\\') < 0;
        return plain ? new File(context.getCacheDir(), name) : null;
    }

    /**
     * The folder every audio_* command works in: "audio_play" inside the app's private cache folder. The audio commands never touch any
     * other place on the phone (only list_files, upload_file, request_file and delete_file reach the rest of the storage).
     */
    private File audioDir() throws IOException {
        File dir = new File(context.getCacheDir(), "audio_play");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create the audio folder");
        return dir;
    }

    /** A file in the audio folder, or null if the name is not a plain file name (no folders, no "..", no paths). */
    private File audioFile(String name) throws IOException {
        File plain = cacheFile(name); // only used to check that the name is plain
        return plain == null ? null : new File(audioDir(), name);
    }

    /**
     * Where a client-supplied name points. An absolute path ("/storage/emulated/0/Download/a.pdf") is that exact place anywhere on the
     * phone (needs the storage permission, see Permissions); a plain name ("camera.jpg") is a file in the cache folder, as before.
     * Returns null for anything else (e.g. "folder/a.txt").
     */
    File locate(String path) throws IOException {
        if (path.startsWith("/")) return new File(path).getCanonicalFile(); // resolves "..", so the result is the real location
        return cacheFile(path);
    }

    /** The file a request_file names: "path" if given (anywhere on the phone), else "filename" (cache folder, or an absolute path). */
    static String fileArg(JSONObject cmd) throws JSONException {
        return cmd.has("path") ? cmd.getString("path") : cmd.getString("filename");
    }

    /** Runs one command and always returns the answer. "in" is the connection: audio_upload and upload_file read the file from it. */
    JSONObject execute(JSONObject cmd, InputStream in) throws InterruptedException {
        String command = cmd.optString("command");
        JSONObject response = new JSONObject();
        try {
            response.put("success", false).put("command", command);
            Log.d(TAG, "Command: " + command);
            switch (command) {
                case "ping":         response.put("model", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).put("success", true); break;
                case "rename_file":  response.put("message", renameFile(cmd)).put("success", true); break;
                case "screen_on":    screenOn(); response.put("success", true); break;
                case "camera":       saved(response, camera(cmd)); break;
                case "camera_get_exposure": response.put("message", cameraGetExposure(cmd)).put("success", true); break;
                case "video_record": saved(response, videoRecord(cmd)); break;
                case "audio_record": saved(response, audioRecord(cmd)); break;
                case "torch":        torch(cmd.getBoolean("state")); response.put("success", true); break;
                case "audio_upload": response.put("message", audioUpload(cmd, in)).put("success", true); break;
                case "list_audio_files": response.put("message", listAudioFiles()).put("success", true); break;
                case "delete_audio_file": response.put("message", deleteAudioFile(cmd)).put("success", true); break;
                case "audio_play":   audioPlay(cmd); response.put("success", true); break;
                case "audio_stop":   audioPlayer.stop(); response.put("success", true); break;
                case "audio_is_playing": response.put("message", audioState()).put("success", true); break;
                case "sensors_read":  response.put("message", SensorsHelper.read(context, sensorFilter(cmd), cmd.optInt("timeout", Config.SENSOR_READ_DEFAULT_TIMEOUT_MS))).put("success", true); break;
                case "device_info":   response.put("message", DeviceInfoHelper.getDeviceInfo(context)).put("success", true); break;
                case "ip_addresses":  response.put("message", NetworkHelper.getIpAddresses()).put("success", true); break;
                case "list_files":    response.put("message", listFiles(cmd)).put("success", true); break;
                case "upload_file":   response.put("message", uploadFile(cmd, in)).put("success", true); break;
                case "request_file":  { File f = requestFile(cmd); saved(response, f); response.put("path", f.getAbsolutePath()); break; } // Socket.IO only: the session then uploads it to the relay. The TCP transport streams the file itself
                case "delete_file":   response.put("message", deleteFile(cmd)).put("success", true); break;
                case "audio_pause":   response.put("message", new JSONObject().put("changed", audioPlayer.pause())).put("success", true); break;
                case "audio_resume":  response.put("message", new JSONObject().put("changed", audioPlayer.resume())).put("success", true); break;
                case "bluetooth_get": response.put("message", BluetoothHelper.get(context)).put("success", true); break;
                case "bluetooth_set": response.put("message", BluetoothHelper.set(context, cmd.getBoolean("state"))).put("success", true); break;
                case "bluetooth_scan": response.put("message", BluetoothHelper.scan(context, cmd.optInt("duration", 8))).put("success", true); break;
                case "get_location": response.put("message", LocationHelper.get(context)).put("success", true); break;
                case "wifi_scan":     response.put("message", WifiHelper.scan(context)).put("success", true); break;
                case "battery_info": response.put("message", BatteryInfoHelper.getBatteryInfo(context)).put("success", true); break;
                case "system_info":  response.put("message", SystemInfoHelper.getSystemInfo(context)).put("success", true); break;
                case "volume_get":   response.put("message", VolumeHelper.getVolume(context)).put("success", true); break;
                case "volume_set":   response.put("message", volumeSet(cmd)).put("success", true); break;
                default:             Log.w(TAG, "Unknown command: " + command);
            }
        } catch (InterruptedException e) {
            throw e; // the service is stopping
        } catch (Exception e) {
            Log.e(TAG, command + " failed", e);
            fail(response, e.getMessage());
        }
        return response;
    }

    // ---- commands: return the saved file name or nothing, and throw to fail ----

    private File camera(JSONObject cmd) throws IOException, InterruptedException {
        int facing = facingOf(cmd);
        flashlight.release(); // the torch holds the camera
        byte[] jpeg = photoCapture.take(facing, cmd.optBoolean("flash"), cmd.optInt("exposure"));
        if (jpeg == null) throw new IllegalStateException("Photo failed: the camera is busy, blocked or has no permission");
        File file = cacheFile("camera.jpg");
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(jpeg);
        } catch (IOException e) {
            file.delete(); // don't leave half a photo behind
            throw e;
        }
        return file;
    }

    /** The minimum and maximum exposure values the camera accepts for "exposure" in the camera command. */
    private JSONObject cameraGetExposure(JSONObject cmd) throws JSONException {
        int facing = facingOf(cmd);
        flashlight.release(); // the torch holds the camera
        return photoCapture.exposureRange(facing);
    }

    private File videoRecord(JSONObject cmd) throws IOException, JSONException, InterruptedException {
        int facing = facingOf(cmd);
        int seconds = seconds(cmd);
        flashlight.release();
        File file = cacheFile("video.mp4");
        if (!videoCapture.record(file, facing, seconds, cmd.optBoolean("flash"))) {
            throw new IllegalStateException("Recording failed: the camera or microphone is unavailable");
        }
        return file;
    }

    private File audioRecord(JSONObject cmd) throws IOException, JSONException, InterruptedException {
        File file = cacheFile("recording.m4a");
        if (!audioRecorder.record(file, seconds(cmd))) throw new IllegalStateException("Recording failed: the microphone is unavailable");
        return file;
    }

    private void torch(boolean on) throws IOException {
        if (on) {
            if (!flashlight.turnOn()) throw new IllegalStateException("This phone has no torch");
            return;
        }
        if (!flashlight.turnOff()) throw new IllegalStateException("The torch was not on");
    }

    /** Plays a file from the audio folder (saved there by audio_upload). Fails if it is not there. audio_play never uploads anything. */
    private void audioPlay(JSONObject cmd) throws IOException, JSONException {
        String name = cmd.getString("filename");
        File file = audioFile(name);
        if (file == null) throw new IllegalArgumentException("Invalid filename: use a plain file name");
        if (!file.isFile()) throw new IllegalStateException("Audio file not found: " + name);
        if (!audioPlayer.play(file)) throw new IllegalStateException("Could not play " + name + ": not a playable audio file");
    }

    /** Everything after the command line is the audio file; the client signals the end by closing its side. Saved in the audio folder, not played. */
    private JSONObject audioUpload(JSONObject cmd, InputStream in) throws IOException, JSONException {
        String name = cmd.getString("filename");
        File file = audioFile(name);
        if (file == null) throw new IllegalArgumentException("Invalid filename: use a plain file name");
        audioPlayer.stop(); // the clip being replaced may still be playing
        long size = saveStream(file, in, cmd.optLong("size", -1));
        return new JSONObject().put("filename", name).put("size", size);
    }

    /** What the player is doing: "state" is playing, paused, loading or stopped, with the matching booleans. "stopped" also means a clip that finished. */
    private JSONObject audioState() throws JSONException {
        String state = audioPlayer.state();
        return new JSONObject().put("state", state).put("playing", state.equals("playing"))
                .put("paused", state.equals("paused")).put("stopped", state.equals("stopped"));
    }

    /** The audio files present in the audio folder. */
    private JSONObject listAudioFiles() throws IOException, JSONException {
        File[] files = audioDir().listFiles();
        JSONArray list = new JSONArray();
        if (files != null) {
            Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File f : files) {
                if (f.isFile() && !f.getName().endsWith(".part")) {
                    list.put(new JSONObject().put("name", f.getName()).put("size", f.length()).put("modified", f.lastModified()));
                }
            }
        }
        return new JSONObject().put("count", list.length()).put("files", list);
    }

    /** Deletes one file from the audio folder (it stops the player first, in case it is the clip being played). */
    private JSONObject deleteAudioFile(JSONObject cmd) throws IOException, JSONException {
        String name = cmd.getString("filename");
        File file = audioFile(name);
        if (file == null) throw new IllegalArgumentException("Invalid filename: use a plain file name");
        if (!file.isFile()) throw new IllegalStateException("Audio file not found: " + name);
        audioPlayer.stop();
        if (!file.delete()) throw new IllegalStateException("Could not delete " + name);
        return new JSONObject().put("filename", name);
    }

    /**
     * Lists a folder: "path" is an absolute folder anywhere on the phone (e.g. /storage/emulated/0/Download).
     * Without "path" it lists the cache folder (what camera, video_record etc. save into). Subfolders are listed too, with "directory":true.
     * "root" is the phone's main shared storage, a good place to start browsing from.
     */
    private JSONObject listFiles(JSONObject cmd) throws JSONException, IOException {
        String requested = cmd.optString("path");
        File dir = requested.isEmpty() ? context.getCacheDir() : locate(requested);
        if (dir == null) throw new IllegalArgumentException("Invalid path: use an absolute folder such as /storage/emulated/0/Download");
        if (!dir.exists()) throw new IllegalStateException("No such folder: " + dir);
        if (!dir.isDirectory()) throw new IllegalStateException("Not a folder: " + dir);
        File[] files = dir.listFiles();
        if (files == null) throw new IllegalStateException("Cannot read " + dir + ": the storage permission is missing or the folder is protected by Android");

        Arrays.sort(files, (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1; // folders first
            return a.getName().compareToIgnoreCase(b.getName());
        });
        JSONArray list = new JSONArray();
        for (File f : files) {
            boolean folder = f.isDirectory();
            list.put(new JSONObject().put("name", f.getName()).put("size", folder ? 0 : f.length())
                    .put("modified", f.lastModified()).put("directory", folder));
        }
        File parent = dir.getParentFile();
        return new JSONObject().put("path", dir.getAbsolutePath()).put("parent", parent == null ? JSONObject.NULL : parent.getAbsolutePath())
                .put("root", Environment.getExternalStorageDirectory().getAbsolutePath())
                .put("count", list.length()).put("files", list);
    }

    /**
     * Everything after the command line is the file; the client signals the end by closing its side.
     * "filename" is the plain file name, "path" the folder to save it in (anywhere on the phone, created if missing; default: the cache folder).
     * An existing file with that name is replaced. Returns where it was saved.
     */
    private JSONObject uploadFile(JSONObject cmd, InputStream in) throws IOException, JSONException {
        String name = cmd.getString("filename");
        if (cacheFile(name) == null) throw new IllegalArgumentException("Invalid filename: use a plain file name (the folder goes in \"path\")");
        String destination = cmd.optString("path");
        File dir = destination.isEmpty() ? context.getCacheDir() : locate(destination);
        if (dir == null) throw new IllegalArgumentException("Invalid path: use an absolute folder such as /storage/emulated/0/Download");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("Cannot create folder " + dir + ": the storage permission is missing or the folder is protected by Android");

        File file = new File(dir, name);
        long size = saveStream(file, in, cmd.optLong("size", -1));
        MediaScannerConnection.scanFile(context, new String[]{file.getAbsolutePath()}, null, null); // so it shows up in Gallery / Files apps
        return new JSONObject().put("path", file.getAbsolutePath()).put("size", size);
    }

    /** Writes the stream to a temp name first and then moves it over "file", so a failed transfer never destroys the file that is already there. Returns the size. */
    private static long saveStream(File file, InputStream in, long expected) throws IOException {
        File part = new File(file.getParentFile(), file.getName() + ".part");
        long size;
        try (OutputStream out = new FileOutputStream(part)) {
            size = IoUtils.copy(in, out, Config.MAX_UPLOAD_BYTES, Config.UPLOAD_TIMEOUT_MS);
        } catch (IOException e) {
            part.delete();
            throw e;
        }
        if (expected >= 0 && size != expected) {
            part.delete();
            throw new IllegalStateException("Incomplete upload: got " + size + " of " + expected + " bytes");
        }
        if (size == 0) {
            part.delete();
            throw new IllegalStateException("No file received");
        }
        if (file.exists() && !file.delete()) {
            part.delete();
            throw new IllegalStateException("Could not replace " + file);
        }
        if (!part.renameTo(file)) {
            part.delete();
            throw new IllegalStateException("Could not save " + file);
        }
        return size;
    }

    /** The file a request_file asks for: "path" (or "filename") may be any readable file on the phone. */
    private File requestFile(JSONObject cmd) throws IOException, JSONException {
        File file = locate(fileArg(cmd));
        if (file == null || !file.isFile()) throw new IllegalStateException("No such file: " + fileArg(cmd));
        if (!file.canRead()) throw new IllegalStateException("Cannot read " + file + ": the storage permission is missing or the file is protected by Android");
        return file;
    }

    /**
     * Deletes a file or a folder anywhere on the phone: "path" (or "filename") is an absolute path, or a plain name in the cache folder.
     * A folder that is not empty is only deleted with "recursive":true, which removes everything inside it. Symbolic links are removed, never followed.
     * The phone's storage root and "/" are refused. Returns what was deleted and how many files and folders that was.
     */
    private JSONObject deleteFile(JSONObject cmd) throws IOException, JSONException {
        String arg = fileArg(cmd);
        File target = locateLink(arg);
        if (target == null) throw new IllegalArgumentException("Invalid path: use an absolute path such as /storage/emulated/0/Download/old.zip");

        String real = target.getCanonicalPath();
        if (real.equals("/") || real.equals(Environment.getExternalStorageDirectory().getCanonicalPath())) {
            throw new IllegalArgumentException("Refusing to delete " + real);
        }
        if (!isLink(target) && !target.exists()) throw new IllegalStateException("No such file or folder: " + target);

        boolean folder = !isLink(target) && target.isDirectory();
        int deleted;
        if (folder) {
            String[] children = target.list();
            if (children != null && children.length > 0 && !cmd.optBoolean("recursive")) {
                throw new IllegalStateException(target + " is not empty: send \"recursive\":true to delete it and everything inside");
            }
            deleted = deleteTree(target);
        } else {
            if (!target.delete()) throw new IllegalStateException("Could not delete " + target + ": the storage permission is missing or the file is protected by Android");
            deleted = 1;
        }
        MediaScannerConnection.scanFile(context, new String[]{target.getAbsolutePath()}, null, null); // drops it from Gallery / Files apps
        return new JSONObject().put("path", target.getAbsolutePath()).put("directory", folder).put("deleted", deleted);
    }

    /** Like locate(), but a symbolic link at the end of the path stays a link instead of turning into its target. */
    private File locateLink(String path) throws IOException {
        if (!path.startsWith("/")) return cacheFile(path);
        File file = new File(path);
        File parent = file.getParentFile();
        String name = file.getName();
        if (parent == null) return file; // "/"
        if (name.isEmpty() || name.equals(".") || name.equals("..")) return file.getCanonicalFile();
        return new File(parent.getCanonicalFile(), name);
    }

    private static boolean isLink(File file) throws IOException {
        File parent = file.getParentFile();
        if (parent == null) return false;
        File entry = new File(parent.getCanonicalFile(), file.getName());
        return !entry.getCanonicalPath().equals(entry.getAbsolutePath()); // the real location differs: it is a link
    }

    /** Deletes a folder and everything in it; returns how many files and folders were removed. Fails on the first thing that cannot be deleted. */
    private static int deleteTree(File dir) throws IOException {
        int count = 0;
        File[] children = dir.listFiles();
        if (children == null) throw new IllegalStateException("Cannot read " + dir + ": the storage permission is missing or the folder is protected by Android");
        for (File child : children) {
            count += !isLink(child) && child.isDirectory() ? deleteTree(child) : deleteOne(child);
        }
        return count + deleteOne(dir);
    }

    private static int deleteOne(File file) {
        if (!file.delete()) throw new IllegalStateException("Could not delete " + file + ": the storage permission is missing or the file is protected by Android");
        return 1;
    }

    /** The sensor a sensors_read asks for: "sensor", "name" or "type" (all mean the same). Empty means every sensor. */
    private JSONObject renameFile(JSONObject cmd) throws IOException, JSONException {
        File source = locateLink(fileArg(cmd));
        String newName = cmd.getString("new_name");
        if (source == null || cacheFile(newName) == null) throw new IllegalArgumentException("Invalid path or new_name (new_name is a plain name)");
        if (!source.exists()) throw new IllegalStateException("No such file or folder: " + source);
        File target = new File(source.getParentFile(), newName);
        if (target.exists()) throw new IllegalStateException(newName + " already exists");
        if (!source.renameTo(target)) throw new IllegalStateException("Could not rename " + source);
        MediaScannerConnection.scanFile(context, new String[]{source.getAbsolutePath(), target.getAbsolutePath()}, null, null);
        return new JSONObject().put("path", target.getAbsolutePath());
    }

    /** Lights the screen for a few seconds. It does not unlock the phone. */
    private void screenOn() {
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "CommandService:screen").acquire(10000);
    }

    private static String sensorFilter(JSONObject cmd) {
        for (String key : new String[]{"sensor", "name", "type"}) {
            String value = cmd.optString(key).trim();
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private JSONObject volumeSet(JSONObject cmd) throws JSONException {
        if (cmd.has("percent")) return VolumeHelper.setVolumePercent(context, cmd.getInt("percent"));
        return VolumeHelper.setVolume(context, cmd.getInt("level"));
    }

    // ---- helpers ----

    /** Adds the saved file's name and its size in bytes ("filesize"). */
    private static void saved(JSONObject response, File file) throws JSONException {
        response.put("filename", file.getName()).put("filesize", file.length()).put("success", true);
    }

    private static void fail(JSONObject response, String message) {
        try {
            if (message != null) response.put("message", message);
        } catch (JSONException ignored) { }
    }

    private static int facingOf(JSONObject cmd) {
        String face = cmd.optString("face", "back");
        if (face.equals("back")) return Camera.CameraInfo.CAMERA_FACING_BACK;
        if (face.equals("front")) return Camera.CameraInfo.CAMERA_FACING_FRONT;
        throw new IllegalArgumentException("Unknown face \"" + face + "\", use \"back\" or \"front\"");
    }

    /** The requested duration, kept between 1 second and the configured maximum. */
    private static int seconds(JSONObject cmd) throws JSONException {
        return Math.max(1, Math.min(cmd.getInt("duration"), Config.MAX_RECORD_SECONDS));
    }
}
