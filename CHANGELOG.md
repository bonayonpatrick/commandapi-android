# Changelog

## [0.2.0] - 2026-12-26

### Added
- Start and Stop actions in the app bar, with the visible action reflecting whether the command service is running.
- A service watchdog that schedules recurring checks and attempts to restart the command service if Android or the device manufacturer kills it.
- An immediate service-restart attempt when the app task is swiped away from Recents.

### Changed
- Replaced the launcher icons with the updated app icon assets across the available screen densities.
- `ping` now returns the device model only, without prefixing the manufacturer name.
- Expanded and reorganized the README with clearer command references, audio playback details, file-transfer behavior, and settings documentation.

### Fixed
- Registered the watchdog broadcast receiver in the manifest so its scheduled checks can be delivered.
- The Stop action now cancels the watchdog and prevents the service from being automatically restarted until the user starts it again.

### Notes
- No new command names or transport dependencies were added in this release.
- The watchdog is a best-effort restart mechanism. Android background-execution and battery policies may still delay or prevent automatic restarts on some devices.

## [0.1.0] - 2026-12-22

First tagged release. Package renamed from `com.example.commandapi` to `com.jiroriyuma.commandapi`.

### Added
- `ping` command (replaces `echo`), returns the phone's model.
- `rename_file`, `get_location` commands.
- Connected Wi-Fi name included in `wifi_scan`'s reply.

### Fixed
- Upload-stall timeout raised from 20 to 60 seconds, and a running/queued command is no longer re-sent, which had caused repeated "upload stalled" replies.
- A truncated TCP upload (`upload_file`/`audio_upload`) is rejected if the client sends a `size` field that doesn't match what arrived.
- Wrong token or invalid JSON over TCP now gets a JSON error reply instead of a silently closed connection.
- Sensor wait message now reads "5 seconds" instead of "5.0 seconds".

### Changed
- Cleartext (`http://`) relay addresses are now allowed to connect (still unencrypted).

[0.2.0]: https://github.com/bonayonpatrick/commandapi-android/releases/tag/v0.2.0
[0.1.0]: https://github.com/bonayonpatrick/commandapi-android/releases/tag/v0.1.0
