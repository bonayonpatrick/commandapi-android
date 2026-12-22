package com.jiroriyuma.commandapi;

import android.content.Context;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.URISyntaxException;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import io.socket.client.IO;
import io.socket.client.Socket;

/**
 * Alternative to TcpSession: instead of listening for incoming connections, connects out to a Socket.IO
 * relay (the address saved on the main screen, Settings.socketIoUrl) and answers commands addressed to this device's id. Every command runs
 * through the same CommandHandler the TCP transport uses, so both transports share the same bug fixes.
 */
final class SocketIoSession {

    /** Told about connection state, so the service can show it in the notification. */
    interface Listener {
        void onStatus(String text);
    }

    private static final String TAG = "SocketIoSession";

    private final Context context;
    private final CommandHandler handler;
    private final Listener listener;
    private final String deviceId;
    private final String token; // the relay's password, read once: a new one restarts the session
    private final FileTransfer fileTransfer;
    private final String url;
    private volatile Socket socket;
    private final java.util.Set<String> pending = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    /**
     * Commands run here, one at a time and in order, never on the Socket.IO event thread. That thread is the one that actually sends
     * everything the app emits: while a command (a file transfer, a recording) blocks it, the progress events pile up unsent and
     * all arrive at once when the command ends.
     */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "SocketIoCommands");
        thread.setDaemon(true);
        return thread;
    });

    SocketIoSession(Context context, CommandHandler handler, Listener listener, String deviceId) {
        this.context = context;
        this.handler = handler;
        this.listener = listener;
        this.deviceId = deviceId;
        this.url = Settings.socketIoUrl(context); // read once: a new address restarts the session
        this.token = Settings.authToken(context);
        this.fileTransfer = new FileTransfer(token);
    }

    void start() throws URISyntaxException {
        okhttp3.OkHttpClient client = TlsCompat.apply(new okhttp3.OkHttpClient.Builder()).build();
        IO.Options options = new IO.Options();
        options.callFactory = client;
        options.webSocketFactory = client;
        if (!token.isEmpty()) { // "Authorization: Bearer <token>" on the polling requests and on the WebSocket handshake
            options.extraHeaders = Collections.singletonMap("Authorization", Collections.singletonList("Bearer " + token));
        }
        socket = IO.socket(url, options);

        socket.on(Socket.EVENT_CONNECT, args -> {
            Log.i(TAG, "Connected");
            listener.onStatus("Connected to Socket.IO");
            socket.emit("chat", deviceId + " is connected.");
        });
        socket.on(Socket.EVENT_DISCONNECT, args -> {
            Log.i(TAG, "Disconnected");
            listener.onStatus("Disconnected — reconnecting...");
        });
        socket.on(Socket.EVENT_CONNECT_ERROR, args -> {
            Log.e(TAG, "Connect error", args.length > 0 && args[0] instanceof Exception ? (Exception) args[0] : null);
            listener.onStatus("Connection error — retrying...");
        });
        socket.on("response", args -> {
            try {
                String key = args.length > 0 ? String.valueOf(args[0]) : "";
                if (!pending.add(key)) return; // the same command is already running or waiting
                worker.execute(() -> {
                    try { onMessage(args); } finally { pending.remove(key); }
                });
            } catch (RejectedExecutionException e) {
                Log.w(TAG, "Session stopped, command dropped");
            }
        });
        socket.connect();
    }

    /** Releases the camera/audio resources (via handler) the same way the TCP transport does when it stops. */
    void stop() {
        worker.shutdownNow(); // interrupts a command that is still running
        Socket s = socket;
        if (s != null) { s.off(); s.disconnect(); s.close(); socket = null; }
        handler.release();
    }

    private void onMessage(Object[] args) {
        try {
            if (args.length == 0 || !(args[0] instanceof JSONObject)) return;
            JSONObject msg = parseMessage(((JSONObject) args[0]).opt("message"));
            if (msg == null) return; // not a command (e.g. a relayed chat reply from a device), ignore it

            // ping is a broadcast query: every device answers it, whatever its "target"
            if ("ping".equals(msg.optString("command"))) {
                emitChat(new JSONObject().put("command", "ping").put("success", true)
                        .put("model", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL));
                return; // one reply per ping
            }
            if (!deviceId.equals(msg.optString("target"))) return;

            JSONObject body = runCommand(msg.getJSONObject("message"));
            uploadFileIfAny(body);
            emitChat(body);
        } catch (Exception e) {
            Log.e(TAG, "Command failed", e);
            emitError(e.getMessage());
        }
    }

    /** Returns the command envelope, or null when the payload isn't one (missing, empty, or not JSON). */
    private static JSONObject parseMessage(Object raw) {
        if (raw instanceof JSONObject) return (JSONObject) raw;
        if (!(raw instanceof String) || ((String) raw).trim().isEmpty()) return null;
        try {
            return new JSONObject((String) raw);
        } catch (JSONException e) {
            return null; // plain chat text like "<id> is connected."
        }
    }

    /** Runs one command through CommandHandler, downloading the file first for audio_upload and upload_file (there is no live connection to stream it from). */
    private JSONObject runCommand(JSONObject command) throws Exception {
        try (CommandHandler.AwakeLock ignored = handler.keepAwake()) {
            String name = command.optString("command");
            if (!"audio_upload".equals(name) && !"upload_file".equals(name)) return handler.execute(command, new ByteArrayInputStream(new byte[0]));

            String filename = command.getString("filename");
            File staging = handler.cacheFile(filename + ".download");
            if (staging == null) throw new IllegalArgumentException("Invalid filename: use a plain file name");
            fileTransfer.download(deviceId, socket, url, filename, staging.getAbsolutePath()); // filename is the name the server gave the file
            try (FileInputStream in = new FileInputStream(staging)) {
                return handler.execute(command, in);
            } finally {
                staging.delete(); // only a staging copy; handler.execute() wrote its own cacheFile(filename)
            }
        }
    }

    /** Uploads the file a reply refers to, and points the reply's "filename" at the name the server stored it under (the one to download); the phone's own name moves to "local_filename". */
    private void uploadFileIfAny(JSONObject body) throws Exception {
        String filename = body.optString("filename");
        if (filename.isEmpty()) return;
        String path = body.optString("path"); // request_file reports the real location, anywhere on the phone
        File file = path.isEmpty() ? handler.cacheFile(filename) : new File(path);
        if (file == null || !file.isFile()) return;
        String serverName = fileTransfer.upload(deviceId, socket, url, file);
        body.put("local_filename", filename).put("filename", serverName);
    }

    private void emitChat(JSONObject body) throws Exception {
        Socket s = socket;
        if (s == null || !s.connected()) return;
        s.emit("chat", body.put("sender", deviceId));
    }

    private void emitError(String message) {
        Socket s = socket;
        if (s == null) return;
        try {
            s.emit("error", new JSONObject().put("success", false).put("message", message).put("sender", deviceId));
        } catch (Exception ignored) { }
    }
}