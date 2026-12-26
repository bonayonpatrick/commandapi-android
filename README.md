# CommandAPI Android

**Version 0.2.0** &middot; [Release notes](CHANGELOG.md#020---2026-12-26)

> **Warning:** This app gives whoever can reach the phone's TCP port, or your Socket.IO relay, control over its camera, microphone, files, Wi-Fi and location. Set `Config.AUTH_TOKEN` (and a relay token) before using it on any network you don't fully trust, and only install it on a phone you own or where the user has clearly agreed to be monitored. This is a 0.2.0 release: expect bugs, and don't rely on it for anything safety-critical.

An Android app that runs a small TCP server on the phone (port 8080). Send it a one-line JSON command to take a photo, record video or audio, play audio, use the torch, get the current location, or read the battery, volume, RAM, storage, sensors, device info, network, Wi-Fi and Bluetooth.

Android 4.4+.

## Start

1. Open the project in Android Studio and run it on the phone.
2. Open **CommandAPI** and allow Camera and Microphone (plus Notifications on Android 13+). The blank screen is normal.
3. The notification **Command server running** means the server is on.

Use the **play/stop** icons in the app's action bar to start and stop the server. Stop is final — nothing brings the server back until you press play again or reopen the app. There's no autostart after a reboot (open the app again).

If the system kills the service on its own (low memory, battery manager, swiped from Recents) while it's meant to be running, a watchdog checks every 15 seconds and restarts it. Force-stopping the app from *Settings > Apps > CommandAPI* overrides all of this — Android blocks the app from running anything, the watchdog included, until you open it again.

## Setup

The app runs in one of two modes — **TCP** (default) or **Socket.IO**. Both run the same commands; only how a command reaches the phone differs.

### TCP mode (default)

Nothing to set up. The phone listens on port **8080** and you connect to it directly over the same network (see [Connect](#connect)).

### Socket.IO mode (relay server)

Use this when the phone has no address others can reach (e.g. behind carrier-grade NAT), or when you want to send commands from anywhere.

1. Deploy the relay server from **[commandapi-socketio-server](https://github.com/bonayonpatrick/commandapi-socketio-server)** — follow that repo's README.
2. In the app, tap **Socket.IO** and enter the relay's address (use `https://` so the token travels encrypted).
3. If the relay requires a password, enter it in **Server token** and press **Save token**. The app then sends `Authorization: Bearer <token>` on every request.
4. The app connects out to the relay and answers commands addressed to this device's id.

`AUTH_TOKEN` is **not** checked on the Socket.IO path — the relay token is what protects it there.

### WebUI (control both modes)

To control the phone from a browser instead of sending raw JSON, use **[commandapi-webui](https://github.com/bonayonpatrick/commandapi-webui)**. It talks to the phone over both Socket.IO and TCP, so you can drive either transport from one place.

1. Deploy it, following that repo's README.
2. Point it at your relay server (Socket.IO) and/or the phone's IP and port `8080` (TCP).
3. Use its controls to send commands.

## Connect

The server listens on every network interface of the phone, port **8080**. The notification lists the phone's addresses, e.g. `tun0=10.8.0.2, wlan0=192.168.1.50 | port 8080`. Use the one on the same network as your computer (`wlan0` is Wi-Fi, `tun0` is a VPN).

Send **one JSON line ending with a newline**. The phone replies with one JSON object and closes the connection. Quick test:

```bash
echo '{"command":"battery_info"}' | nc PHONE_IP 8080
```

## Commands

| command | example | in the reply |
|---|---|---|
| `ping` | `{"command":"ping"}` | `model` |
| `camera` | `{"command":"camera","face":"back","flash":false,"exposure":0}` | `filename` |
| `camera_get_exposure` | `{"command":"camera_get_exposure","face":"back"}` | `message` |
| `torch` | `{"command":"torch","state":true}` | |
| `video_record` | `{"command":"video_record","duration":10,"face":"back","flash":false}` | `filename` |
| `audio_record` | `{"command":"audio_record","duration":10}` | `filename` |
| `audio_upload` | `{"command":"audio_upload","filename":"hello.mp3"}` then the raw audio bytes | `message` |
| `audio_play` | `{"command":"audio_play","filename":"hello.mp3"}` | |
| `audio_stop` | `{"command":"audio_stop"}` | |
| `audio_pause` | `{"command":"audio_pause"}` | `message` |
| `audio_resume` | `{"command":"audio_resume"}` | `message` |
| `audio_is_playing` | `{"command":"audio_is_playing"}` | `message` |
| `list_audio_files` | `{"command":"list_audio_files"}` | `message` |
| `delete_audio_file` | `{"command":"delete_audio_file","filename":"hello.mp3"}` | `message` |
| `list_files` | `{"command":"list_files"}` or `{"command":"list_files","path":"/storage/emulated/0/Download"}` | `message` |
| `upload_file` | `{"command":"upload_file","filename":"notes.txt","path":"/storage/emulated/0/Download"}` + the raw file | `message` |
| `request_file` | `{"command":"request_file","filename":"camera.jpg"}` or `{"command":"request_file","path":"/storage/emulated/0/DCIM/Camera/a.jpg"}` | the file itself, not JSON (see [Files](#files)) |
| `rename_file` | `{"command":"rename_file","path":"/storage/emulated/0/Download/a.txt","new_name":"b.txt"}` | `message` |
| `delete_file` | `{"command":"delete_file","path":"/storage/emulated/0/Download/old.zip"}` or `{"command":"delete_file","path":"/storage/emulated/0/Old","recursive":true}` | `message` |
| `get_location` | `{"command":"get_location"}` | `message` |
| `sensors_read` | `{"command":"sensors_read"}` or `{"command":"sensors_read","sensor":"lsm6dsm_acc","timeout":2000}` | `message` |
| `device_info` | `{"command":"device_info"}` | `message` |
| `system_info` | `{"command":"system_info"}` | `message` |
| `battery_info` | `{"command":"battery_info"}` | `message` |
| `ip_addresses` | `{"command":"ip_addresses"}` | `message` |
| `wifi_scan` | `{"command":"wifi_scan"}` | `message` |
| `bluetooth_get` | `{"command":"bluetooth_get"}` | `message` |
| `bluetooth_set` | `{"command":"bluetooth_set","state":true}` | `message` |
| `bluetooth_scan` | `{"command":"bluetooth_scan","duration":8}` | `message` |
| `volume_get` | `{"command":"volume_get"}` | `message` |
| `volume_set` | `{"command":"volume_set","percent":50}` or `{"command":"volume_set","level":10}` | `message` |
| `screen_on` | `{"command":"screen_on"}` | |

### Camera, video & audio capture

- `face` is `"back"` (default) or `"front"`. `flash` and `exposure` are optional.
- `camera_get_exposure` returns the range accepted by `exposure` in `camera`: `{"min":-12,"max":12,"step":0.1666}`. `step` is the EV size of one unit. It switches the torch off, since it shares the camera.
- `duration` (for `video_record`, `audio_record`) is in seconds, 1–300. The reply arrives after recording ends, so use a client timeout longer than that.
- `torch`: `success` is `false` if the phone has no torch, or you switch it off when it wasn't on. A `camera` or `video_record` command switches the torch off, since they share the camera.
- Captured files are saved in the app's private cache folder as `camera.jpg`, `video.mp4` and `recording.m4a` — each new capture replaces the previous one, and Android can clear this folder when storage runs low. Download them with `request_file` (see [Files](#files)); they aren't sent back directly.

### Audio playback

Audio files live in their own folder (`audio_play`) inside the app's private cache. The `audio_*` commands only ever touch that folder — never the rest of the phone's storage. `filename` is always a plain name (no folders).

- `audio_upload` sends an audio file from your computer to the phone and saves it in the audio folder, without playing it: `filename` is required. Send the audio right after the JSON line, then close your sending side to end the upload (max 32 MB). An existing file with that name is replaced. `message` returns `filename` and `size`.
- `audio_play` plays a file from the audio folder; it uploads nothing. If the file isn't there: `success:false`, `"Audio file not found: ..."`.
- `audio_stop` stops the current clip. Succeeds even if nothing is playing.
- `audio_pause` / `audio_resume` pause and resume the current clip. Each returns `{"changed":true}` if it did something, `{"changed":false}` if there was nothing to pause/resume.
- `audio_is_playing` reports player state: `{"state":"playing","playing":true,"paused":false,"stopped":false}`. `state` is `playing`, `paused` (after `audio_pause`), `loading` (clip still preparing — all three booleans `false`), or `stopped` (nothing playing: never started, stopped, or finished).
- `list_audio_files` lists files in the audio folder: `message` has `count` and `files`, each with `name`, `size` (bytes) and `modified` (epoch millis).
- `delete_audio_file` deletes one file from the audio folder (stopping playback first if needed). If not found: `success:false`, `"Audio file not found: ..."`.

### Files (anywhere on the phone)

- `list_files` lists a folder anywhere on the phone. `path` is an absolute folder, e.g. `/storage/emulated/0/Download`; without it, the app's cache folder is listed. `message` has `path`, `parent` (`null` at `/`), `root` (the phone's shared storage, usually `/storage/emulated/0` — a good place to start), `count` and `files` (each with `name`, `size`, `modified`, `directory` — folders listed first).
- `upload_file` sends a file from your computer and saves it on the phone: `filename` is required (plain name). `path` is the destination folder (created if missing; defaults to the cache folder). Send the file right after the JSON line, then close your sending side to end it (max 32 MB). An existing file with that name is replaced. `message` returns `path` and `size`.
- `upload_file` and `audio_upload` accept an optional `size` (bytes); if what arrives doesn't match, the upload is rejected with `"Incomplete upload: got X of Y bytes"` and the partial file is discarded.
- `request_file` downloads a file: `filename` (a plain cache-folder name, or an absolute path) or `path` (absolute path to any file). See [Files](#files) below for the wire format.
  - Over Socket.IO, the phone uploads the file to the relay's `/upload`; the reply's `filename` is the server-stored name (with a random prefix) — use that for `/download/<filename>`. The phone's own name is in `local_filename`. `audio_upload` / `upload_file` take the server's name in `filename` the same way. Failures report the relay's own message (wrong token, file too large, extension not allowed).
  - **Stall timeout.** Over Socket.IO, if a transfer goes 60 seconds without a byte moving (or, for a download, without even a response from the relay), the phone cancels it: `"Upload stalled: no progress for 60s"` / `"Download stalled: no progress for 60s"`. A transfer that's merely slow but still trickling data isn't cut off.
- `rename_file` renames a file or folder in place: `path` (the item) and `new_name` (a plain name, no folders). Fails if the source doesn't exist or the new name is already taken.
- `delete_file` deletes a file or folder anywhere on the phone: `path` (or `filename`) is an absolute path, or a plain name in the cache folder. An empty folder deletes as-is; a non-empty one needs `"recursive":true` (removes everything inside — no undo). Symlinks are deleted, not followed; `/` and the storage root are refused. `message` returns `path`, `directory` and `deleted` (count of files/folders removed).

### Location & network

- `get_location` waits up to 10 seconds for a fresh fix from each enabled provider (falling back to its last known one), and returns `message.locations`: an array with `provider`, `fresh` (true if just obtained), `latitude`, `longitude`, `time` (epoch millis), `ageSeconds`, and — when available — `accuracyMeters`, `altitudeMeters`, `speedMps`, `bearingDegrees`. Needs location permission and location services on; fails with `"No location yet: try again near a window or outdoors"` if nothing comes back.
- `ip_addresses` lists every non-loopback IP address the phone currently has — Wi-Fi, mobile data and VPN — each tagged with interface name and IPv4/IPv6. The last entry, interface `public`, is the network's public IP as seen from the internet (via `https://api.ipify.org`, IPv4 only); it's omitted when offline, which can add ~5 seconds to the command.
- `wifi_scan` returns nearby Wi-Fi networks: `ssid`, `bssid` (access point MAC), `levelDbm`, `frequencyMHz`, `capabilities`, `wps` (true if capabilities advertise WPS). Wi-Fi must be on; this needs location permission (an Android restriction on scan results, not added by this app). Android also throttles how often an app can trigger a new scan, so results can be a few seconds stale.
- `bluetooth_get` reports whether Bluetooth is on: `{"supported":true,"enabled":true,"state":"ON"}`. `state` is `ON`, `OFF`, `TURNING_ON`, `TURNING_OFF` (`NO_ADAPTER` if unsupported). Needs the Nearby devices permission on Android 12+ (already requested by the app).
- `bluetooth_set` takes `state` (true/false). **Normally fails on Android 13+** — Google no longer lets ordinary apps toggle Bluetooth without a user tap, so expect `success:false` with an explanatory message on recent phones.
- `bluetooth_scan` takes an optional `duration` in seconds (default 8); returns nearby devices found: `name` (may be `null`), `address`, `bonded`, `rssiDbm`. Bluetooth must already be on.

### Sensors & device state

- `sensors_read` returns **current values** of the sensors. To read just one, give its name or type in `sensor` (`name`/`type` are interchangeable): `{"command":"sensors_read","sensor":"lsm6dsm_acc"}` or `"sensor":"android.sensor.light"`. An exact name/type reads only that sensor; a partial match (`accelerometer`, `light`, `proximity`) reads every sensor containing it. Without `sensor`, every sensor is read and the reply runs a few KB, so read until the phone closes the connection.
  `timeout` (ms, default 2000, 200–8000) is how long to wait for readings. Each sensor gives `name`, `type`, `values`, `accuracy`. `values` use the sensor's own units — x/y/z in m/s² (accelerometer), µT (magnetic field), rad/s (gyroscope), lux (light), cm (proximity). A sensor that didn't report in time has `"values":null`; if skipped or refused to start, `error` explains why (e.g. missing permission).
  If **no** sensor reports within `timeout`: `success:false`, `"No sensor responded ..."`. The whole command is also capped at 10 seconds — a hung sensor service returns `success:false`, `"The sensors did not respond within 10 seconds"`, instead of hanging forever.
- `device_info` returns manufacturer, brand, model, Android version/SDK, screen size/density, uptime (ms).
- `system_info` returns `ram` and `storage`, each with `totalBytes`, `usedBytes`, `freeBytes`, `percent` used (`storage` is the internal data partition). `ram` also has `lowMemory` (`true` when Android considers memory low). If either can't be read: `success:false` with an `error` text.
- `battery_info` — see the example reply below.
- `volume_get` / `volume_set` — `volume_set` takes `percent` (0–100) or `level` (the phone's own steps).
- `screen_on` wakes the screen (no reply fields).

### General

- Requests are handled one at a time. A client silent for 15 seconds is dropped, as is one that stops reading a download.

## Reply

Every command except `request_file` gets one JSON object back, with no trailing newline — read until the phone closes the connection.

```json
{"success":true,"command":"camera","filename":"camera.jpg","filesize":48213}
```

- `success`: `true` if the command worked.
- `command`: the command you sent.
- `filename` / `filesize`: for `camera`, `video_record`, `audio_record` — the saved file's name and size in bytes. Download it with `request_file`.
- `message`: result details (for `camera_get_exposure`, `audio_is_playing`, `list_files`, `audio_pause`/`resume`, `bluetooth_*`, `wifi_scan`, `volume_get`/`set`, `battery_info`, `system_info`, `device_info`, `ip_addresses`, `get_location`, `rename_file`, etc.), or the error text when a command fails.

More examples:

```json
{"success":true,"command":"torch"}
{"success":false,"command":"camera"}
{"success":false,"command":"audio_play","message":"Audio file not found: hello.mp3"}
{"success":false,"command":"does_not_exist"}
{"success":true,"command":"ping","model":"Pixel 7 Pro"}
{"success":true,"command":"volume_set","message":{"stream":"music","requested":10,"applied":10,"actual":10,"max":15,"percent":66.66666666666667,"success":true}}
{"success":true,"command":"battery_info","message":{"level":87,"levelRaw":87,"scale":100,"status":"CHARGING","statusCode":2,"charging":true,"plugged":{"usb":false,"ac":true,"wireless":false},"health":"GOOD","healthCode":2,"temperatureC":29.5,"temperatureRaw":295,"voltageMv":4120,"currentRaw":512000,"currentMa":512,"technology":"Li-ion","present":true}}
```

For `volume_set`/`volume_get`, `success` inside `message` is `false` (with an `error` text) when Android didn't apply the volume. In `battery_info`, `currentMa` is current in milliamps and `currentRaw` the phone's own number — both `null` if unreported, and some brands flip the sign.

A wrong or missing `token` gets a JSON reply (`{"success":false,"message":"Missing or wrong token"}`) and invalid JSON gets `{"success":false,"message":"Invalid JSON"}` — both close the connection right after. The phone sends **no reply at all** (just closes the connection) if the request has no `command`, is over 4096 bytes, takes more than 10 seconds to arrive, or is a `request_file` without `filename`/`path`.

## Files — all-storage access

`list_files`, `upload_file` and `request_file` work on the whole phone (not just the cache folder) once storage access is granted:

- Android 11+: on first launch the app opens **Allow access to manage all files** — switch it on for CommandAPI. Until then, only the cache folder works.
- Android 6–10: allow the **Storage** permission when prompted.
- Android 4.4–5.1: granted automatically at install.

Use absolute paths (`/storage/emulated/0/...`). Android still blocks other apps' private folders (`/data/data/...`) and, on Android 11+, `/storage/emulated/0/Android/data` and `Android/obb`.

**`request_file` wire format** (not JSON):

1. One status byte: `0x01` found, `0x00` not found (or it's a folder, or the name isn't a plain file name).
2. After `0x01`, the raw file bytes follow, then the phone closes the connection — no length prefix, so read until it closes.
3. The file stays on the phone. Other requests wait while a large file downloads.

```bash
echo '{"command":"request_file","filename":"camera.jpg"}' | nc PHONE_IP 8080 | tail -c +2 > photo.jpg
```

`tail -c +2` drops the status byte (the Python example below checks it instead).

## Python

```python
import json, socket

PHONE, PORT, TOKEN = "192.168.1.50", 8080, ""   # TOKEN must match AUTH_TOKEN (empty = none)

def send(command, payload=b"", timeout=30, **fields):
    """Send one command and return the phone's JSON reply as a dict (None if the phone sent no reply)."""
    if TOKEN:
        fields["token"] = TOKEN
    request = json.dumps({"command": command, **fields}).encode() + b"\n"
    with socket.create_connection((PHONE, PORT), timeout=timeout) as s:
        s.sendall(request + payload)
        s.shutdown(socket.SHUT_WR)   # ends an audio_upload / upload_file upload
        chunks = []
        while chunk := s.recv(65536):
            chunks.append(chunk)
    reply = b"".join(chunks)
    return json.loads(reply) if reply else None

def request_file(filename, save_as, timeout=60):
    """Download a file the phone saved. Returns True if it was found."""
    fields = {"command": "request_file", "filename": filename}
    if TOKEN:
        fields["token"] = TOKEN
    with socket.create_connection((PHONE, PORT), timeout=timeout) as s:
        s.sendall(json.dumps(fields).encode() + b"\n")
        s.shutdown(socket.SHUT_WR)
        if s.recv(1) != b"\x01":   # b"\x00" = not found, b"" = the phone refused the request
            return False
        with open(save_as, "wb") as f:
            while chunk := s.recv(65536):
                f.write(chunk)
    return True

print(send("camera", face="back"))                    # {'success': True, 'command': 'camera', 'filename': 'camera.jpg'}
request_file("camera.jpg", "photo.jpg")               # copy the photo to your computer
print(send("video_record", timeout=30, duration=10))  # the reply comes after the 10 seconds
request_file("video.mp4", "clip.mp4")
send("audio_upload", payload=open("hello.mp3", "rb").read(), filename="hello.mp3")   # save it on the phone
send("audio_play", filename="hello.mp3")                                              # play it
print(send("battery_info")["message"]["level"])
send("volume_set", percent=50)
```

## Settings

In `app/src/main/java/com/jiroriyuma/commandapi/Config.java`:

| Setting | Meaning |
|---|---|
| `USE_SOCKET_IO` | Default transport until the **Socket.IO** button on the main screen is first pressed. `false` (default): local TCP server. `true`: connects out to a Socket.IO relay (URL saved from the main screen; `SOCKET_IO_ADDRESS` here is just the initial default) and answers commands addressed to this device's id — useful behind carrier-grade NAT. Both transports run the same commands and share the same fixes. The button switches transport instantly, without restarting the app, and is remembered across restarts. `AUTH_TOKEN` is not checked on this path. |
| `PORT` | `8080` (TCP transport only). |
| Server token (Socket.IO) | If the relay requires `Authorization: Bearer <token>`, enter it in **Server token** on the main screen and press **Save token** (the field hides input like a password). Sent on every relay connection, upload and download; saving reconnects immediately. Leave empty if the relay has no password. Use `https://` — over `http://` the token is unencrypted. Separate from `AUTH_TOKEN` below. |
| `AUTH_TOKEN` | Secret for the TCP server; send `"token":"..."` with every command. Empty = no protection. (TCP transport only.) |
| `KEEP_CPU_AWAKE` | Default of the **Keep CPU awake** button. OFF lets the CPU sleep when idle (saves battery, but the phone may answer late or not at all with the screen off). ON keeps it responsive. Takes effect instantly, without restarting the server, and is remembered across restarts. |
| `TORCH_TIMEOUT_MS` | Torch auto-off delay (default 10 minutes). `0` = never. |
| `MAX_RECORD_SECONDS` | `300`. |
| `PREVIEW_SETTLE_MS` | `500` — raise this if photos come out dark. |

## Security

The server listens on every interface (Wi-Fi, VPN, mobile data, hotspot). Unless you set `AUTH_TOKEN`, anyone who can reach the phone can use its camera and microphone, read its location, and download the photos, videos and recordings it saved. The connection is plain TCP — the token travels unencrypted too — so use a trusted network or a VPN. Keep the notification visible, and only record people who know about it.
