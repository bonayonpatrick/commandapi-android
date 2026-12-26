package com.jiroriyuma.commandapi;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ToggleButton;
import android.widget.Toast;

public class MainActivity extends Activity {

    private static final int REQUEST_PERMISSIONS = 1;
    private Menu menu;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        setupKeepAwakeButton();
        setupSocketIoButton();
        setupSocketIoUrl();
        setupAuthToken();
        if (savedInstanceState != null) return; // recreated (e.g. rotated): the first instance already asked and gets the answer

        String[] missing = Permissions.missing(this);
        if (missing.length > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) requestPermissions(missing, REQUEST_PERMISSIONS);
        else startServer();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);
        this.menu = menu;
        applyMenuVisibility(); // no invalidateOptionsMenu() here: the menu is already being built
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateMenu(); // the service can have been stopped or started from elsewhere (e.g. the watchdog) while this screen was hidden
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.action_play) { startServer(); updateMenu(); return true; }
        if (item.getItemId() == R.id.action_stop) { stopServer(); updateMenu(); return true; }
        return super.onOptionsItemSelected(item);
    }

    /** Shows Play when the service is stopped, Stop when it's running - never both at once. */
    private void applyMenuVisibility() {
        if (menu == null) return;
        boolean running = CommandService.isRunning(this);
        menu.findItem(R.id.action_play).setVisible(!running);
        menu.findItem(R.id.action_stop).setVisible(running);
    }

    /** Same, but also forces the action bar's icons to redraw - setVisible alone does not. Safe to call any time after the menu exists. */
    private void updateMenu() {
        applyMenuVisibility();
        invalidateOptionsMenu();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode != REQUEST_PERMISSIONS) return;
        // The camera is the core feature. Without the microphone only audio and video recording fail.
        if (Permissions.has(this, Manifest.permission.CAMERA)) startServer();
        else Toast.makeText(this, "Camera permission is required", Toast.LENGTH_LONG).show();
    }

    // The running service picks up the change itself (it listens to Settings), so nothing needs restarting
    private void setupKeepAwakeButton() {
        ToggleButton button = findViewById(R.id.keep_cpu_awake);
        button.setChecked(Settings.keepCpuAwake(this)); // before the listener, so showing the saved value does not save it again
        button.setOnCheckedChangeListener((view, on) -> Settings.setKeepCpuAwake(this, on));
    }

    // Same idea: the service listens to Settings and swaps between the TCP server and the Socket.IO client by itself
    private void setupSocketIoButton() {
        ToggleButton button = findViewById(R.id.use_socket_io);
        button.setChecked(Settings.useSocketIo(this));
        button.setOnCheckedChangeListener((view, on) -> Settings.setUseSocketIo(this, on));
    }

    // Saving reconnects the running Socket.IO client to the new address by itself
    private void setupSocketIoUrl() {
        EditText field = findViewById(R.id.socket_io_url);
        field.setText(Settings.socketIoUrl(this));
        Button save = findViewById(R.id.save_socket_io_url);
        save.setOnClickListener(v -> {
            String url = field.getText().toString().trim();
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                field.setError(getString(R.string.socket_io_url_invalid));
                return;
            }
            Settings.setSocketIoUrl(this, url);
            field.setText(Settings.socketIoUrl(this));
            Toast.makeText(this, R.string.socket_io_url_saved, Toast.LENGTH_SHORT).show();
        });
    }

    // Like the address: saving reconnects the running Socket.IO client, which then sends the new password
    private void setupAuthToken() {
        EditText field = findViewById(R.id.auth_token);
        field.setText(Settings.authToken(this)); // shown as dots, it is a password field
        Button save = findViewById(R.id.save_auth_token);
        save.setOnClickListener(v -> {
            String token = field.getText().toString().trim();
            if (!token.matches("[\\x21-\\x7E]*")) { // an HTTP header value: visible ASCII, no spaces or line breaks
                field.setError(getString(R.string.auth_token_invalid));
                return;
            }
            Settings.setAuthToken(this, token);
            field.setText(Settings.authToken(this));
            if (token.isEmpty()) Toast.makeText(this, R.string.auth_token_cleared, Toast.LENGTH_SHORT).show();
            else if (Settings.socketIoUrl(this).startsWith("http://")) Toast.makeText(this, R.string.auth_token_saved_http, Toast.LENGTH_LONG).show();
            else Toast.makeText(this, R.string.auth_token_saved, Toast.LENGTH_SHORT).show();
        });
    }

    private void startServer() {
        Intent intent = new Intent(this, CommandService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent);
        else startService(intent);
        Toast.makeText(this, "Command server started", Toast.LENGTH_SHORT).show();
        requestAllFilesAccess();
    }

    /** Stops the service for good: no watchdog restart and no START_STICKY restart until Play is pressed again. */
    private void stopServer() {
        Intent intent = new Intent(this, CommandService.class).setAction(CommandService.ACTION_STOP);
        startService(intent); // delivers the stop action to the already-running service; it then calls stopSelf()
        Toast.makeText(this, R.string.server_stopped, Toast.LENGTH_SHORT).show();
    }

    /**
     * Android 11+ only lets an app see files outside its own folder after the user flips "Allow access to manage all files" in Settings.
     * Without it list_files, upload_file and request_file still work, but only inside the app's cache folder.
     */
    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Permissions.hasAllFilesAccess(this)) return;
        Toast.makeText(this, "Allow access to all files to use the whole phone's storage", Toast.LENGTH_LONG).show();
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); // some phones lack the per-app screen
        }
    }
}
