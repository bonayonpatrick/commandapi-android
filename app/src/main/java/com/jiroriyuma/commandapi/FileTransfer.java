package com.jiroriyuma.commandapi;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.FilterInputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import io.socket.client.Socket;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

/** HTTP upload/download to the Socket.IO relay, with upload and download progress reported back over the socket. */
final class FileTransfer {

    private static final String TAG = "FileTransfer";
    private static final long PROGRESS_INTERVAL_NS = TimeUnit.MILLISECONDS.toNanos(250);

    private final OkHttpClient client = TlsCompat.apply(new OkHttpClient.Builder()
            .retryOnConnectionFailure(false) // a retry would send the file again and repeat every progress message
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS))
            .build();

    private final String token; // the relay's password; empty means none

    FileTransfer(String token) { this.token = token; }

    private Request.Builder request(HttpUrl url) {
        Request.Builder builder = new Request.Builder().url(url);
        if (!token.isEmpty()) builder.header("Authorization", "Bearer " + token);
        return builder;
    }

    /** Builds baseUrl/segment[/name] with every part properly URL-encoded. */
    private static HttpUrl endpoint(String baseUrl, String... segments) throws IOException {
        HttpUrl base = HttpUrl.parse(baseUrl);
        if (base == null) throw new IOException("Invalid server address: " + baseUrl);
        HttpUrl.Builder builder = base.newBuilder();
        for (String segment : segments) builder.addPathSegment(segment);
        return builder.build();
    }

    /** The server's own message for a failed request: its JSON "error" if it sent one, else the start of the body, plus a hint for common codes. */
    private static String failure(int code, String body) {
        String detail = body == null ? "" : body.trim();
        try {
            String error = new JSONObject(detail).optString("error");
            if (!error.isEmpty()) detail = error;
        } catch (JSONException ignored) { }
        if (detail.length() > 150) detail = detail.substring(0, 150);
        String hint = code == 401 || code == 403 ? " (wrong or missing server token)" : code == 413 ? " (file is larger than the server's upload limit)" : "";
        return "HTTP " + code + hint + (detail.isEmpty() ? "" : ": " + detail);
    }

    /**
     * Uploads the file to baseUrl/upload and returns the name the server stored it under. The server adds a random prefix, so this
     * is the name that must be used to download it, not file.getName().
     */
    String upload(String deviceId, Socket socket, String baseUrl, File file) throws IOException {
        StallWatchdog watchdog = new StallWatchdog();
        RequestBody fileBody = new ProgressRequestBody(deviceId, socket, file, watchdog);
        MultipartBody body = new MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", file.getName(), fileBody).build();
        Request request = request(endpoint(baseUrl, "upload")).post(body).build();
        okhttp3.Call call = client.newCall(request);
        watchdog.attach(call);

        Log.i(TAG, "Uploading " + file.getName());
        watchdog.start();
        try (Response response = call.execute()) {
            String text = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) throw new IOException("Upload failed: " + failure(response.code(), text));
            try {
                JSONObject json = new JSONObject(text);
                String name = json.optString("filename");
                if (!json.optBoolean("success", true) || name.isEmpty()) throw new IOException("Upload failed: " + failure(response.code(), text));
                return name;
            } catch (JSONException e) {
                throw new IOException("Upload failed: the server did not return a filename");
            }
        } catch (IOException e) {
            throw watchdog.stalled() ? watchdog.stallError("Upload") : e;
        } finally {
            watchdog.stop();
        }
    }

    /** Downloads baseUrl/download/filename (the name the server gave the file) to savePath. */
    void download(String deviceId, Socket socket, String baseUrl, String filename, String savePath) throws IOException {
        HttpUrl url = endpoint(baseUrl, "download", filename);
        Request request = request(url).get().build();
        StallWatchdog watchdog = new StallWatchdog();
        okhttp3.Call call = client.newCall(request);
        watchdog.attach(call);

        Log.i(TAG, "Downloading " + url);
        watchdog.start();
        try (Response response = call.execute()) {
            watchdog.touch(); // the server replied: the stall clock restarts for the body that follows
            if (!response.isSuccessful()) {
                String text = response.body() == null ? "" : response.body().string();
                throw new IOException("Download failed: " + failure(response.code(), text));
            }
            if (response.body() == null) throw new IOException("Empty response body");

            File destination = new File(savePath);
            File parent = destination.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();

            try (InputStream in = new ProgressInputStream(response.body().byteStream(), response.body().contentLength(), deviceId, socket, watchdog);
                 FileOutputStream out = new FileOutputStream(destination)) {
                IoUtils.copy(in, out, Config.MAX_UPLOAD_BYTES, Config.UPLOAD_TIMEOUT_MS);
            }
        } catch (IOException e) {
            throw watchdog.stalled() ? watchdog.stallError("Download") : e;
        } finally {
            watchdog.stop();
        }
    }

    /**
     * Cancels an in-flight upload or download if it goes SOCKETIO_STALL_TIMEOUT_MS without a single byte moving (or, for a
     * download, without even a response). OkHttp's own read/write timeouts don't cover this: they reset on every chunk, however
     * small, so a connection that trickles one byte every 59 seconds never trips them and would otherwise hang the app.
     */
    private static final class StallWatchdog implements Runnable {
        private final AtomicLong lastProgressNs = new AtomicLong(System.nanoTime());
        private final Thread thread = new Thread(this, "FileTransferStallWatchdog");
        private volatile okhttp3.Call call;
        private volatile boolean stopped, stalled;

        StallWatchdog() { thread.setDaemon(true); }

        void attach(okhttp3.Call call) { this.call = call; }

        /** Call this on every chunk moved (upload or download), however small, to reset the stall clock. */
        void touch() { lastProgressNs.set(System.nanoTime()); }

        void start() { thread.start(); }

        void stop() {
            stopped = true;
            thread.interrupt();
        }

        boolean stalled() { return stalled; }

        IOException stallError(String what) {
            return new IOException(what + " stalled: no progress for " + (Config.SOCKETIO_STALL_TIMEOUT_MS / 1000) + "s");
        }

        @Override public void run() {
            long stallNs = TimeUnit.MILLISECONDS.toNanos(Config.SOCKETIO_STALL_TIMEOUT_MS);
            try {
                while (!stopped) {
                    Thread.sleep(500);
                    if (System.nanoTime() - lastProgressNs.get() > stallNs) {
                        stalled = true;
                        okhttp3.Call c = call;
                        if (c != null) c.cancel(); // makes the blocked execute() throw, so the worker thread is freed
                        return;
                    }
                }
            } catch (InterruptedException ignored) {
                // stop() was called: the transfer finished on its own
            }
        }
    }

    /** RequestBody that emits throttled upload-speed events over the socket, read by the web UI. */
    private static final class ProgressRequestBody extends RequestBody {

        private final String deviceId;
        private final Socket socket;
        private final File file;

        private final StallWatchdog watchdog;

        ProgressRequestBody(String deviceId, Socket socket, File file, StallWatchdog watchdog) {
            this.deviceId = deviceId;
            this.socket = socket;
            this.file = file;
            this.watchdog = watchdog;
        }

        @Override public MediaType contentType() { return MediaType.parse("application/octet-stream"); }
        @Override public long contentLength() { return file.length(); }

        @Override
        public void writeTo(BufferedSink sink) throws IOException {
            byte[] buffer = new byte[Config.BUFFER_SIZE];
            long uploaded = 0, total = file.length();
            long startTime = System.nanoTime(), lastEmit = 0;

            try (FileInputStream in = new FileInputStream(file)) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    sink.write(buffer, 0, read);
                    uploaded += read;
                    watchdog.touch();

                    long now = System.nanoTime();
                    if (now - lastEmit < PROGRESS_INTERVAL_NS && uploaded < total) continue;
                    lastEmit = now;
                    emitProgress(uploaded, total, now - startTime);
                }
            }
        }

        private void emitProgress(long uploaded, long total, long elapsedNs) {
            FileTransfer.emitProgress(deviceId, socket, "upload_speed", uploaded, total, elapsedNs);
        }
    }

    /** InputStream that emits throttled download-speed events over the socket, read by the web UI. total is -1 when unknown. */
    private static final class ProgressInputStream extends FilterInputStream {

        private final long total;
        private final String deviceId;
        private final Socket socket;
        private final long startTime = System.nanoTime();
        private long downloaded, lastEmit;

        private final StallWatchdog watchdog;

        ProgressInputStream(InputStream in, long total, String deviceId, Socket socket, StallWatchdog watchdog) {
            super(in);
            this.total = total;
            this.deviceId = deviceId;
            this.socket = socket;
            this.watchdog = watchdog;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            progress(b == -1 ? -1 : 1);
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = super.read(buffer, offset, length);
            progress(n);
            return n;
        }

        private void progress(int read) {
            if (read > 0) { downloaded += read; watchdog.touch(); }
            boolean finished = read == -1 || (total > 0 && downloaded >= total);
            long now = System.nanoTime();
            if (!finished && now - lastEmit < PROGRESS_INTERVAL_NS) return;
            lastEmit = now;
            FileTransfer.emitProgress(deviceId, socket, "download_speed", downloaded, total, now - startTime);
        }
    }

    /** Sends one progress event: percent, MB done, MB total, MB/s and seconds left. */
    private static void emitProgress(String deviceId, Socket socket, String status, long done, long total, long elapsedNs) {
        if (socket == null || !socket.connected()) return;
        try {
            double elapsed = elapsedNs / 1e9;
            double doneMB = done / 1024.0 / 1024.0;
            double totalMB = Math.max(total, 0) / 1024.0 / 1024.0;
            double speed = elapsed > 0 ? doneMB / elapsed : 0;
            double eta = speed > 0 && totalMB > 0 ? Math.max(totalMB - doneMB, 0) / speed : 0;

            JSONObject progress = new JSONObject();
            progress.put("status", status).put("percent", total > 0 ? done * 100.0 / total : 0)
                    .put(status.equals("upload_speed") ? "uploaded" : "downloaded", doneMB)
                    .put("total", totalMB).put("speed", speed).put("eta", eta);

            JSONObject chat = new JSONObject().put("message", progress).put("sender", deviceId);
            socket.emit("chat", chat);
        } catch (Exception e) {
            Log.w(TAG, "Progress emit failed", e);
        }
    }
}