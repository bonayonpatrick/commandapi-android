# CommandAPI Android

**Version 0.1.0** &middot; [Release notes](CHANGELOG.md#010---2026-12-22)

> **Warning:** This app gives whoever can reach the phone's TCP port, or your Socket.IO relay, control over its camera, microphone, files, Wi-Fi and location. Set `Config.AUTH_TOKEN` (and a relay token) before using it on any network you don't fully trust, and only install it on a phone you own or where the user has clearly agreed to be monitored. This is a 0.1.0 release: expect bugs, and don't rely on it for anything safety-critical.

An Android app that runs a small TCP server on the phone (port 8080). Send it a one-line JSON command to
take a photo, record video or audio, play audio, use the torch, or read the battery, volume, RAM, storage, sensors, device info, network, Wi-Fi and Bluetooth.

Android 4.4+.

## Start

1. Open the project in Android Studio and run it on the phone.
2. Open **CommandAPI** and allow Camera and Microphone (plus Notifications on Android 13+). The blank screen is normal.
3. The notification **Command server running** means the server is on.

There is no stop button (use *Settings > Apps > CommandAPI > Force stop*) and no autostart (open the app again after a reboot).

## Setup

The app can run in two modes: **TCP** (the default) or **Socket.IO**. Both run the same commands; only how a command reaches the phone differs.

### TCP mode (default)

Nothing extra to set up. The phone listens on port **8080** and you connect to it directly from the same network (see [Connect](#connect)).

### Socket.IO mode (relay server)

Use this when the phone has no address others can reach (e.g. behind carrier-grade NAT) or when you want to send commands from anywhere.

1. Deploy the relay server from **[commandapi-socketio-server](https://github.com/bonayonpatrick/commandapi-socketio-server)** — follow that repo's README to run it.
2. In the app, tap the **Socket.IO** button and enter the relay's address (an `https://` URL is recommended, so the token travels encrypted).
3. If your relay requires a password, type it in the **Server token** field and press **Save token**. The app then sends `Authorization: Bearer <token>` on every request.
4. The app connects out to the relay and answers commands addressed to this device's id.

`AUTH_TOKEN` is **not** checked on the Socket.IO path — the relay token is what protects it.

### WebUI (control both modes)

To control the phone from a browser instead of sending raw JSON, use **[commandapi-webui](https://github.com/bonayonpatrick/commandapi-webui)**. It can talk to the phone over **both Socket.IO and TCP**, so you can drive either transport from one place.

1. Deploy the WebUI from **[commandapi-webui](https://github.com/bonayonpatrick/commandapi-webui)** — follow that repo's README.
2. Point it at your relay server (for Socket.IO mode) and/or the phone's IP and port `8080` (for TCP mode).
3. Use the WebUI's controls to send commands

## Connect

The server listens on every network interface of the phone, port **8080**. The notification lists the phone's addresses,
for example `tun0=10.8.0.2, wlan0=192.168.1.50 | port 8080`. Use the one on the same network as your computer
(`wlan0` is Wi-Fi, `tun0` is a VPN).

Send **one JSON line ending with a newline**. The phone replies with one JSON object and closes the connection. Quick test:

```bash
echo '{"command":"battery_info"}' | nc PHONE_IP 8080
```

## Commands

| command | example | in the reply |
|---|---|---|
| `camera` | `{"command":"camera","face":"back","flash":false,"exposure":0}` | `filename` |
| `camera_get_exposure` | `{"command":"camera_get_exposure","face":"back"}` | `message` |
| `torch` | `{"command":"torch","state":true}` | |
| `video_record` | `{"command":"video_record","duration":10,"face":"back","flash":false}` | `filename` |
| `audio_record` | `{"command":"audio_record","duration":10}` | `filename` |
| `audio_upload` | `{"command":"audio_upload","filename":"hello.mp3"}` then the raw audio bytes | `message` |
| `audio_play` | `{"command":"audio_play","filename":"hello.mp3"}` | |
| `list_audio_files` | `{"command":"list_audio_files"}` | `message` |
| `delete_audio_file` | `{"command":"delete_audio_file","filename":"hello.mp3"}` | `message` |
| `request_file` | `{"command":"request_file","filename":"camera.jpg"}` or `{"command":"request_file","path":"/storage/emulated/0/DCIM/Camera/a.jpg"}` | the file itself, not JSON (see Files) |
| `audio_stop` | `{"command":"audio_stop"}` | |
| `audio_is_playing` | `{"command":"audio_is_playing"}` | `message` |
| `sensors_read` | `{"command":"sensors_read"}` or `{"command":"sensors_read","sensor":"lsm6dsm_acc","timeout":2000}` | `message` |
| `device_info` | `{"command":"device_info"}` | `message` |
| `ip_addresses` | `{"command":"ip_addresses"}` | `message` |
| `list_files` | `{"command":"list_files"}` or `{"command":"list_files","path":"/storage/emulated/0/Download"}` | `message` |
| `upload_file` | `{"command":"upload_file","filename":"notes.txt","path":"/storage/emulated/0/Download"}` + the raw file | `message` |
| `delete_file` | `{"command":"delete_file","path":"/storage/emulated/0/Download/old.zip"}` or `{"command":"delete_file","path":"/storage/emulated/0/Old","recursive":true}` | `message` |
| `audio_pause` | `{"command":"audio_pause"}` | `message` |
| `audio_resume` | `{"command":"audio_resume"}` | `message` |
| `bluetooth_get` | `{"command":"bluetooth_get"}` | `message` |
| `bluetooth_set` | `{"command":"bluetooth_set","state":true}` | `message` |
| `bluetooth_scan` | `{"command":"bluetooth_scan","duration":8}` | `message` |
| `wifi_scan` | `{"command":"wifi_scan"}` | `message` |
| `ping` | `{"command":"ping"}` | `model` |
| `rename_file` | `{"command":"rename_file","path":"/storage/emulated/0/Download/a.txt","new_name":"b.txt"}` | `message` |
| `screen_on` | `{"command":"screen_on"}` | |
| `get_location` | `{"command":"get_location"}` | `message` |
| `battery_info` | `{"command":"battery_info"}` | `message` |
| `system_info` | `{"command":"system_info"}` | `message` |
| `volume_get` | `{"command":"volume_get"}` | `message` |
| `volume_set` | `{"command":"volume_set","percent":50}` or `{"command":"volume_set","level":10}` | `message` |

- `upload_file` and `audio_upload` accept an optional `size` (bytes); a shorter or longer upload is rejected.
- `face` is `"back"` (default) or `"front"`. `flash` and `exposure` are optional.
- `camera_get_exposure` returns the range accepted by `exposure` in `camera`: `{"min":-12,"max":12,"step":0.1666}`. `step` is the EV size of one unit.
  It switches the torch off, because it shares the camera.
- `duration` is in seconds (1 - 300). The reply arrives after the recording ends, so use a client timeout longer than that.
- `torch`: `success` is `false` if the phone has no torch, or if you switch it off when it was not on.
  A `camera` or `video_record` command switches the torch off, because they share the camera.
- **Audio files** live in their own folder, `audio_play`, inside the app's private cache folder. The `audio_*` commands only ever use that folder, never the rest of the phone's storage; only `list_files`, `upload_file`, `request_file` and `delete_file` reach all files. `filename` is always a plain name (no folders).
- `audio_upload` sends an audio file from your computer to the phone and saves it in the audio folder, without playing it: `filename` is required. Send the audio right after the JSON line, then close your sending side to end the upload (max 32 MB).
  An existing file with that name is replaced. `message` returns `filename` and `size`.
- `audio_play` plays a file from the audio folder and uploads nothing. If the file is not there, the reply is `success:false` with `Audio file not found: ...`.
- `list_audio_files` lists the audio files present: `message` has `count` and `files`, each with `name`, `size` (bytes) and `modified` (epoch millis).
- `delete_audio_file` deletes one file from the audio folder (it stops playback first). If the file is not there, the reply is `success:false` with `Audio file not found: ...`.
- `audio_stop` stops the clip `audio_play` is playing. It also succeeds when nothing is playing.
- `audio_is_playing` tells what the player is doing: `{"state":"playing","playing":true,"paused":false,"stopped":false}`. `state` is `playing`, `paused` (after `audio_pause`), `loading` (the clip is still being prepared; all three booleans are `false`) or `stopped` (nothing is playing: never started, stopped with `audio_stop`, or the clip finished).
- `sensors_read` returns the **current values** of the sensors. To read just one, give its name or type in `sensor` (`name` and `type` mean the same): `{"command":"sensors_read","sensor":"lsm6dsm_acc"}` or `"sensor":"android.sensor.light"`.
  An exact name or type reads only that sensor; a part of one (`accelerometer`, `light`, `proximity`) reads every sensor that contains it. Without `sensor`, all sensors are read and the reply is a few KB, so read until the phone closes the connection.
  `timeout` is how long to wait for readings in milliseconds (default 2000, 200 - 8000). Each sensor gives `name`, `type`, `values` and `accuracy`. `values` are the sensor's own numbers, for example x, y, z in m/s² (accelerometer),
  µT (magnetic field), rad/s (gyroscope), lux (light) or cm (proximity). A sensor that did not report in time has `"values":null`; if it was skipped or refused to start, `error` says why (for example it needs a permission the app does not have).
  If **no** sensor reported within `timeout`, the command fails (`success:false`, `message` says "No sensor responded ..."). The whole command is also capped at 10 seconds: if the phone's sensor service hangs, you get `success:false` with "The sensors did not respond within 10 seconds" instead of never getting an answer.
- `device_info` returns manufacturer, brand, model, Android version/SDK, screen size and density, and uptime in milliseconds.
- `ip_addresses` lists every non-loopback IP address the phone currently has, across Wi-Fi, mobile data and VPN, each tagged with its interface name and whether it's IPv4 or IPv6. The last entry has the interface name `public`: the network's public IP as seen by the internet (from `https://api.ipify.org`, IPv4 only). It is left out when the phone is offline, and the command can take up to ~5 seconds longer then.
- `list_files` lists a folder anywhere on the phone. `path` is an absolute folder such as `/storage/emulated/0/Download`; without it, the app's cache folder is listed
  (what `camera`, `video_record` and `audio_record` save into). `message` has `path` (the folder listed), `parent` (`null` at `/`), `root` (the phone's shared storage, `/storage/emulated/0` on most phones, a good place to start),
  `count` and `files`: each with `name`, `size` (bytes), `modified` (epoch millis) and `directory` (`true` for a subfolder; folders come first).
- `upload_file` sends a file from your computer to the phone and saves it there: `filename` is required and must be a plain name. `path` is the folder on the phone to save it in
  (any folder, created if missing; without it the cache folder). Send the file right after the JSON line, then close your sending side to end it (max 32 MB). An existing file with that name is replaced. It does not play it.
  `message` returns `path` (where it was saved) and `size`.
- `delete_file` deletes a file or a folder anywhere on the phone: `path` (or `filename`) is an absolute path, or a plain name in the cache folder. An empty folder is deleted as it is; a folder with something inside is only deleted with `"recursive":true`, which removes everything in it (there is no undo). Symbolic links are deleted, not followed, and `/` and the phone's storage root are refused. `message` returns `path`, `directory` and `deleted` (how many files and folders were removed).
- `audio_pause` and `audio_resume` pause and resume the clip `audio_play` started. Each returns `{"changed":true}` if it actually did something, `{"changed":false}` if there was nothing to pause/resume.
- `bluetooth_get` tells whether Bluetooth is on: `{"supported":true,"enabled":true,"state":"ON"}`. `state` is `ON`, `OFF`, `TURNING_ON` or `TURNING_OFF` (`NO_ADAPTER` if the phone has no Bluetooth). On Android 12+ it needs the Nearby devices permission the app already asks for.
- `bluetooth_set` takes `state` (true/false). **On Android 13 and later this normally fails** — Google stopped letting ordinary apps flip Bluetooth without the user tapping the system prompt, so expect `success:false` with an explanatory message on recent phones.
- `bluetooth_scan` takes an optional `duration` in seconds (default 8) and returns the nearby devices it found: `name` (may be `null` if the device hides it), `address`, `bonded` and `rssiDbm`. Bluetooth must already be on.
- `wifi_scan` returns the nearby Wi-Fi networks: `ssid`, `bssid` (the access point's MAC address), `levelDbm`, `frequencyMHz`, `capabilities` and `wps` (true if the capabilities string advertises WPS). Wi-Fi must already be on, and this needs location permission (that's an Android restriction on scan results, not something this app adds). Android also throttles how often an app can actually trigger a new scan, so results can be a few seconds stale.
- `request_file` downloads a file from the phone: `filename` (a plain cache-folder name, or an absolute path) or `path` (an absolute path to any file on the phone). See Files.
  Over Socket.IO the phone uploads the file to the relay's `/upload`, and the reply's `filename` is the name the server stored it under (it adds a random prefix): use that name for `/download/<filename>`. The phone's own file name is in `local_filename`. `audio_upload` and `upload_file` take the server's name in `filename` the same way, and the file is saved on the phone under that name. Failures report the server's own message (wrong token, file too large, extension not allowed).
  **Stall timeout.** Over Socket.IO, if a transfer goes 20 seconds without a single byte moving (or, for a download, without even a response from the relay), the phone cancels it instead of hanging. The error is `"Upload stalled: no progress for 20s"` or `"Download stalled: no progress for 20s"`. This only catches a stalled connection — a transfer that is simply slow but still trickling data is not cut off by it.
- `volume_set` takes `percent` (0 - 100) or `level` (the phone's own steps).
- Requests are handled one at a time. A client that stays silent for 15 seconds is dropped, and so is one that stops reading a download.

## Reply

Every command except `request_file` gets one JSON object back. It has no trailing newline, so read until the phone closes the connection.

```json
{"success":true,"command":"camera","filename":"camera.jpg","filesize":48213}
```

- `success`: `true` if the command worked.
- `command`: the command you sent.
- `filename`: for `camera`, `video_record` and `audio_record`, the file that was saved on the phone. Download it with `request_file` (see Files).
- `filesize`: for the same three commands, the size of the saved file in bytes.
- `message`: the details for `battery_info`, `camera_get_exposure`, `audio_is_playing`, `system_info`, `device_info`, `ip_addresses`, `list_files`, `audio_pause`, `audio_resume`, `bluetooth_scan`, `bluetooth_set`, `wifi_scan`, `volume_get` and `volume_set`, or the error text when a command fails.

More examples:

```json
{"success":true,"command":"torch"}
{"success":false,"command":"camera"}
{"success":false,"command":"audio_play","message":"Audio file not found: hello.mp3"}
{"success":false,"command":"does_not_exist"}
{"success":true,"command":"volume_set","message":{"stream":"music","requested":10,"applied":10,"actual":10,"max":15,"percent":66.66666666666667,"success":true}}
{"success":true,"command":"battery_info","message":{"level":87,"levelRaw":87,"scale":100,"status":"CHARGING","statusCode":2,"charging":true,"plugged":{"usb":false,"ac":true,"wireless":false},"health":"GOOD","healthCode":2,"temperatureC":29.5,"temperatureRaw":295,"voltageMv":4120,"currentRaw":512000,"currentMa":512,"technology":"Li-ion","present":true}}
```

In `system_info`, `ram` and `storage` each give `totalBytes`, `usedBytes`, `freeBytes` and `percent` used (`storage` is the internal data partition).
`ram` also has `lowMemory`, which is `true` when Android considers memory low. If one of them cannot be read, it holds `success: false` and an `error` text.

For `volume_set` and `volume_get`, `success` inside `message` is `false` (with an `error` text) when Android did not apply the volume.
In `battery_info`, `currentMa` is the battery current in milliamps and `currentRaw` is the phone's own number. Both are `null` if the
phone does not report it, and some brands flip the sign.

The phone sends **no reply at all** (it just closes the connection) if the request is not valid JSON, has no `command`,
is longer than 4096 bytes or takes more than 10 seconds to arrive, has a wrong `token`, or is a `request_file` without a `filename` or `path`.

## Files

**Access to all files.** `list_files`, `upload_file` and `request_file` work on the whole phone when the app has storage access, not only in its cache folder:

- Android 11 and later: when the app starts it opens the Settings screen **Allow access to manage all files**; switch it on for CommandAPI. Until then only the cache folder works.
- Android 6 - 10: allow the **Storage** permission when the app asks.
- Android 4.4 - 5.1: nothing to do, it is granted at install.

Use absolute paths (`/storage/emulated/0/...`). Android itself still blocks other apps' private folders (`/data/data/...`) and, on Android 11+, `/storage/emulated/0/Android/data` and `Android/obb`.

`camera`, `video_record` and `audio_record` do not send the file back. They save it in the app's private cache folder on the phone
as `camera.jpg`, `video.mp4` and `recording.m4a`, and each new one replaces the previous one. Android can also clear that folder
when storage runs low.

Use `request_file` to download one. Its reply is **not JSON**:

- The phone first sends **one status byte**: `0x01` if the file was found, `0x00` if it was not found (or is a folder, or the name is not a plain file name such as `camera.jpg`).
- After `0x01` the **raw file bytes** follow, then the phone closes the connection. There is no length, so read until it closes.
- The file stays on the phone. Other requests wait while a big file downloads.

```bash
echo '{"command":"request_file","filename":"camera.jpg"}' | nc PHONE_IP 8080 | tail -c +2 > photo.jpg
```

`tail -c +2` drops the status byte. The Python example below checks it instead.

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

In `app/src/main/java/com/example/commandapi/Config.java`:

- `USE_SOCKET_IO`: the default of the **Socket.IO** button on the app's main screen, used until the button is first pressed. `false` (default) runs the local TCP server below. `true` instead connects out to a Socket.IO relay
  (the server URL field on the main screen; `SOCKET_IO_ADDRESS` in `Config.java` is only the default until you save one) and answers commands addressed to this device's id — useful when the phone has no address
  others can reach, e.g. behind carrier-grade NAT. Both transports run the same commands and share the same fixes;
  only how a command reaches the phone differs. The button switches transport at once, without restarting the app, and is remembered across restarts. `AUTH_TOKEN` below is not checked on the Socket.IO path.
- `PORT`: `8080` (TCP transport only).
- **Server token (Socket.IO relay password).** If the relay only accepts `Authorization: Bearer <token>`, type the token in the **Server token** field on the main screen and press **Save token**. The field hides what you typed, like a password.
  The app then sends `Authorization: Bearer <token>` when it connects to the relay and on every file upload and download. Saving reconnects at once. Leave it empty if the relay has no password. Use an `https://` address: with `http://` the token travels unencrypted.
  This is separate from `AUTH_TOKEN` below, which protects the TCP server.
- `AUTH_TOKEN`: set a secret and send `"token":"..."` with every command. Empty means no protection. (TCP transport only.)
- `KEEP_CPU_AWAKE`: the default of the **Keep CPU awake** button on the app's main screen, used until the button is first pressed.
  OFF lets the CPU sleep when idle to save battery, but with the screen off the phone may answer late or not at all. Turn it ON if the
  phone must always answer. The button takes effect at once, without restarting the server, and is remembered across restarts.
- `TORCH_TIMEOUT_MS`: the torch switches itself off after this long (10 minutes). `0` means never.
- `MAX_RECORD_SECONDS`: `300`.
- `PREVIEW_SETTLE_MS`: `500`. Raise it if photos come out dark.

## Security

The server listens on every interface (Wi-Fi, VPN, mobile data, hotspot). Unless you set `AUTH_TOKEN`, anyone who can reach the phone
can use its camera and microphone, and download the photos, videos and recordings it saved. The connection is plain TCP (the token is not encrypted either), so use a trusted network or a VPN.
Keep the notification visible, and only record people who know about it.