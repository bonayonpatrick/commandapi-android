package com.jiroriyuma.commandapi;

import android.media.MediaPlayer;
import android.util.Log;

import java.io.File;
import java.io.IOException;

/** Plays one clip at a time. Called from the server thread; MediaPlayer callbacks arrive on the main thread. */
final class AudioPlayer {

    private static final String TAG = "AudioPlayer";

    private MediaPlayer player;
    private boolean prepared; // the current clip has finished loading and was started
    private boolean paused;   // the current clip was paused by pause() and not resumed yet

    synchronized boolean play(File file) {
        stop();
        MediaPlayer newPlayer = new MediaPlayer();
        player = newPlayer;
        prepared = false;
        paused = false;
        try {
            newPlayer.setDataSource(file.getAbsolutePath());
            newPlayer.setOnPreparedListener(this::onPrepared);
            newPlayer.setOnCompletionListener(this::release);
            newPlayer.setOnErrorListener((mp, what, extra) -> {
                Log.e(TAG, "Playback error: " + what + ", " + extra);
                release(mp);
                return true;
            });
            newPlayer.prepareAsync();
            return true;
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Could not play " + file, e);
            release(newPlayer);
            return false;
        }
    }

    /** Called on the main thread when the clip has loaded. Ignored if the clip was stopped or replaced while it was loading. */
    private synchronized void onPrepared(MediaPlayer mp) {
        if (player != mp) return;
        try {
            mp.start();
            prepared = true;
        } catch (IllegalStateException e) {
            Log.e(TAG, "Could not start", e);
            release(mp);
        }
    }

    synchronized void stop() { release(player); }

    /** No-op if nothing is playing or it is not yet prepared. */
    synchronized boolean pause() {
        try {
            if (player == null || !player.isPlaying()) return false;
            player.pause();
            paused = true;
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    /** No-op if nothing is paused. */
    synchronized boolean resume() {
        try {
            if (player == null || player.isPlaying()) return false;
            player.start();
            paused = false;
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    /** True while a clip is actually playing (not while it is still loading). */
    synchronized boolean isPlaying() {
        try {
            return player != null && player.isPlaying();
        } catch (IllegalStateException e) {
            return false;
        }
    }

    /** "playing", "paused", "loading" (the clip is still being prepared) or "stopped" (nothing is playing: never started, stopped, or finished). */
    synchronized String state() {
        if (player == null) return "stopped";
        if (!prepared) return "loading";
        if (paused) return "paused";
        return isPlaying() ? "playing" : "stopped";
    }

    /** Releases only the given player, so a late callback from an old clip can't kill the new one. */
    private synchronized void release(MediaPlayer target) {
        if (target == null) return;
        target.release();
        if (player == target) player = null;
    }
}
