# Changelog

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

[0.1.0]: https://github.com/bonayonpatrick/commandapi-android/releases/tag/v0.1.0
