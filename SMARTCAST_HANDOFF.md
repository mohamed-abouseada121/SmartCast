# SmartCast TV Handoff

Last updated: 2026-05-30

## Project Goal

SmartCast TV is a personal Android casting project. The target flow is:

1. Android phone discovers or selects local videos.
2. Phone hosts the selected video through a lightweight local HTTP server.
3. Android TV receiver gets playback commands.
4. TV plays the streamed video with Media3 ExoPlayer.

This repo currently contains a working early MVP scaffold with three Gradle modules:

- `mobile`: Android phone controller/browser/stream server.
- `tv`: Android TV receiver/player.
- `shared`: shared protocol constants and simple data models.

## Current Repo State

All project files are currently untracked in git. Before continuing in VS Code, make an initial commit or at least check `git status`.

Important modules and files:

- `settings.gradle.kts`: includes `:shared`, `:mobile`, `:tv`.
- `gradle/libs.versions.toml`: dependency versions.
- `shared/src/main/java/com/smartcast/shared/CastProtocol.kt`
- `mobile/src/main/java/com/smartcast/mobile/MainActivity.kt`
- `mobile/src/main/java/com/smartcast/mobile/CastControlClient.kt`
- `mobile/src/main/java/com/smartcast/mobile/VideoStreamServer.kt`
- `mobile/src/main/java/com/smartcast/mobile/VideoLibraryScanner.kt`
- `mobile/src/main/java/com/smartcast/mobile/DeviceNetwork.kt`
- `tv/src/main/java/com/smartcast/tv/MainActivity.kt`
- `tv/src/main/java/com/smartcast/tv/CastControlServer.kt`

## Tooling Installed On This Machine

The project was built and tested with locally installed portable tools:

```powershell
$env:JAVA_HOME='C:\Users\MSI\dev-tools\smartcast-tools\jdk-17'
$env:ANDROID_HOME='C:\Users\MSI\dev-tools\smartcast-tools\android-sdk'
$env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
$env:Path="C:\Users\MSI\dev-tools\smartcast-tools\jdk-17\bin;C:\Users\MSI\dev-tools\smartcast-tools\gradle-8.10.2\bin;C:\Users\MSI\dev-tools\smartcast-tools\android-sdk\platform-tools;$env:Path"
```

Installed/used:

- JDK 17
- Android SDK
- Gradle 8.10.2
- Android platform/build tools
- Android TV emulator image API 34
- AVD: `SmartCast_TV_API34`

Known devices during testing:

- Physical phone: `23129634`, model `M2012K11AG / alioth`
- Android TV emulator: `emulator-5554`

Check devices:

```powershell
adb devices -l
```

## Build Commands

Set environment first, then:

```powershell
gradle :mobile:assembleDebug :tv:assembleDebug
```

Install both APKs:

```powershell
adb -s emulator-5554 install -r tv\build\outputs\apk\debug\tv-debug.apk
adb -s 23129634 install -r mobile\build\outputs\apk\debug\mobile-debug.apk
```

Launch both apps:

```powershell
adb -s emulator-5554 shell am force-stop com.smartcast.tv
adb -s emulator-5554 shell monkey -p com.smartcast.tv -c android.intent.category.LAUNCHER 1

adb -s 23129634 shell am force-stop com.smartcast.mobile
adb -s 23129634 shell am start -n com.smartcast.mobile/.MainActivity
```

## ADB Bridge Used For Phone To TV Emulator Testing

When testing a physical phone against the Android TV emulator, use these forwards:

```powershell
adb -s emulator-5554 forward tcp:9090 tcp:9090
adb -s 23129634 reverse tcp:9090 tcp:9090
adb -s 23129634 forward tcp:18080 tcp:8080
```

Meaning:

- TV receiver runs on emulator port `9090`.
- Phone talks to `127.0.0.1:9090` through `adb reverse`.
- Phone stream server runs on phone port `8080`.
- Emulator reads that stream through host/phone bridge at `http://10.0.2.2:18080/...`.

In the mobile app, the default TV address is:

```text
127.0.0.1:9090
```

For real TV testing on the same Wi-Fi, the app should use the TV LAN IP, for example:

```text
192.168.1.x:9090
```

Then video stream URLs should use the phone Wi-Fi IP and port `8080`.

## What Is Implemented

### Mobile App

Current responsibilities:

- Compose UI controller.
- Manual video file selection with Android Storage Access Framework.
- Auto video discovery using `MediaStore`.
- Video picker screen with thumbnails.
- Local HTTP server for selected video streaming.
- Cast commands to TV receiver.

Important details:

- `VideoLibraryScanner.scan(...)` queries `MediaStore.Video.Media.EXTERNAL_CONTENT_URI`.
- It returns up to 100 videos currently.
- `Choose from videos` opens a separate selection screen.
- Each video item shows:
  - thumbnail via `ContentResolver.loadThumbnail(...)` on Android Q+
  - file name
  - file size
- Selecting one video sets that single video in `VideoStreamServer`.
- `Select video file` still exists as manual fallback through SAF.
- `Cast selected video` sends the selected video's stream URL to TV.

Permissions in `mobile/src/main/AndroidManifest.xml`:

- `INTERNET`
- `ACCESS_NETWORK_STATE`
- `READ_EXTERNAL_STORAGE` up to SDK 32
- `READ_MEDIA_VIDEO` for Android 13+

### Mobile Streaming Server

File:

```text
mobile/src/main/java/com/smartcast/mobile/VideoStreamServer.kt
```

Behavior:

- Runs NanoHTTPD on port `8080`.
- Serves only the currently selected video.
- Supports basic HTTP range requests.
- Falls back to chunked response if Android cannot report a known size.
- Route is flexible enough for URLs like:

```text
http://phone-ip:8080/video/file.mp4
http://10.0.2.2:18080/video/file.mp4
```

The path name is mostly for ExoPlayer/container sniffing. The server currently ignores the specific path and streams the selected video.

### Mobile Cast Client

File:

```text
mobile/src/main/java/com/smartcast/mobile/CastControlClient.kt
```

Behavior:

- Uses OkHttp WebSocket client.
- WebSocket had reliability issues with NanoWSD during phone-to-emulator testing, commonly `EOFException`.
- A practical HTTP fallback was added and is currently used for commands.
- Commands are POSTed to:

```text
http://host:port/control
```

Supported command JSON examples:

```json
{"action":"hello"}
{"action":"play","url":"http://10.0.2.2:18080/video/movie.mp4","title":"movie.mp4"}
{"action":"pause"}
{"action":"resume"}
{"action":"stop"}
{"action":"seekBy","deltaMs":10000}
```

### TV App

Current responsibilities:

- Android TV Compose screen.
- NanoWSD/NanoHTTPD control server on port `9090`.
- Media3 ExoPlayer playback.
- On-screen receiver status.
- Player overlay status when video view is active.

Files:

```text
tv/src/main/java/com/smartcast/tv/CastControlServer.kt
tv/src/main/java/com/smartcast/tv/MainActivity.kt
```

Control server supports:

- WebSocket `/control`
- HTTP POST `/control`

Playback commands currently supported:

- `hello`
- `play`
- `pause`
- `resume`
- `stop`
- `seekBy`

Important fix already made:

- ExoPlayer must only be accessed on the main thread. Earlier, reading player state from NanoHTTPD worker thread caused WebSocket/connection failures.

TV status overlay currently shows:

- `Mobile connected`
- `Playing: title`
- `Buffering`
- `Ready / playing`
- `Playback error: ...`

## Problems Found During Testing

### 1. WebSocket Was Unstable With Phone + Emulator Bridge

Symptom:

- Mobile showed `Failed: EOFException`.
- TV sometimes showed connected/disconnected.

Cause/factors:

- NanoWSD + OkHttp over the `adb reverse` bridge was not reliable in this setup.
- Also, an ExoPlayer wrong-thread access crashed the command handler earlier.

Current workaround:

- Keep WebSocket code.
- Use HTTP POST fallback for actual commands.

Recommended next step:

- For MVP, consider simplifying control to HTTP polling/POST first.
- Later replace with a more robust WebSocket server library or Ktor server on TV if real-time status is needed.

### 2. Video Playback Reached `Playing` But Sometimes Did Not Render

Symptom:

- Commands were received.
- TV displayed `Playing`.
- Video did not visibly play.

Mitigations already added:

- TV overlay now shows ExoPlayer playback state and errors.
- Video URL now includes the file name/extension.
- Stream server handles unknown file size with chunked streaming.

Still needs testing:

- Real TV device.
- Different videos/codecs.
- Confirm whether failures are from:
  - stream URL not reachable
  - HTTP range behavior
  - unsupported codec
  - emulator decoder limitations

### 3. Emulator Networking Is Not The Same As Real TV

For emulator tests:

```text
http://10.0.2.2:18080/video/file.mp4
```

For real TV tests:

```text
http://PHONE_WIFI_IP:8080/video/file.mp4
```

The real TV must be on the same local network as the phone.

## How Testing Was Done

### Build Test

```powershell
gradle :mobile:assembleDebug :tv:assembleDebug
```

This was run repeatedly after changes.

### Install/Launch Test

```powershell
adb -s emulator-5554 install -r tv\build\outputs\apk\debug\tv-debug.apk
adb -s 23129634 install -r mobile\build\outputs\apk\debug\mobile-debug.apk
adb -s emulator-5554 shell monkey -p com.smartcast.tv -c android.intent.category.LAUNCHER 1
adb -s 23129634 shell am start -n com.smartcast.mobile/.MainActivity
```

### UI Inspection

Used:

```powershell
adb -s 23129634 shell uiautomator dump /sdcard/window.xml
adb -s 23129634 shell cat /sdcard/window.xml

adb -s emulator-5554 shell uiautomator dump /sdcard/window.xml
adb -s emulator-5554 shell cat /sdcard/window.xml
```

This verified that buttons/screens/status text appeared.

### Logcat Debugging

TV logs:

```powershell
adb -s emulator-5554 logcat -d -t 800 | Select-String -Pattern "Playback error|ExoPlayer|MediaCodec|HttpDataSource|Source error|Playing:|SmartCast|Exception"
```

Mobile logs:

```powershell
adb -s 23129634 logcat -d -t 800 | Select-String -Pattern "smartcast|SmartCast|HTTP failed|Sending over HTTP|EOF|OkHttp|Exception|Video"
```

### Direct HTTP Command Test To TV

With emulator port forwarded:

```powershell
Invoke-RestMethod -Method Post -Uri http://127.0.0.1:9090/control -ContentType 'application/json' -Body '{"action":"hello"}'
```

Expected response:

```text
type       : status
state      : connected
message    : TV ready
positionMs : 0
durationMs : 0
```

### Manual Control Test

After launching both apps and setting bridges:

- Press `Connect`.
- Press `Pause`, `Play`, `+10`, `-10`, `Stop`.
- TV status should change accordingly.

At one point, pressing `Pause` from mobile changed TV to `Paused`, confirming command delivery.

## MVP Roadmap Status

### Phase 1

Implemented:

- Basic two-app Android project.
- TV receiver.
- Mobile controller.
- Manual TV address input.
- Basic command path.
- Basic playback command handling.
- Basic HTTP streaming server.
- Manual video selection.
- Auto video scan using MediaStore.
- Thumbnail video chooser screen.
- Basic remote controls: play, pause, stop, seek -10/+10.

Partially implemented / needs hardening:

- Actual video playback across multiple file types.
- Streaming reliability.
- Range request correctness for large files.
- Emulator vs real TV networking.
- Better error display and diagnostics.

Not implemented yet:

- Device discovery.
- Folder selection and folder-based indexing.
- Search.
- Sort by name/date/duration/size.
- Group by folder.
- Real TV testing.

### Phase 2

Not implemented yet:

- Queue.
- Playlist support.
- Subtitles.
- Resume watching.
- Progress bar / scrubber.
- Volume control.
- Audio track selection.

### Phase 3

Not implemented yet:

- LibVLC fallback.
- FFmpeg fallback.
- Smart transcoding.
- Watch history.
- Multi-TV support.

## Recommended Next Steps

1. Test on a real Android TV device.
   - Install `tv-debug.apk`.
   - Connect phone and TV to the same Wi-Fi.
   - Enter TV IP in mobile app as `TV_IP:9090`.
   - Choose a video and cast.

2. Improve video playback diagnostics.
   - Show the full stream URL in TV overlay temporarily.
   - Show HTTP status/errors from ExoPlayer.
   - Add simple request logging in `VideoStreamServer.serve(...)`.

3. Harden the stream server.
   - Improve `Range` parsing.
   - Handle suffix ranges like `bytes=-500`.
   - Handle open-ended ranges correctly.
   - Use better MIME type mapping from file extension when Android returns `video/*`.
   - Add HEAD support if ExoPlayer asks for it.

4. Improve the media browser.
   - Search field.
   - Sort controls.
   - Folder grouping.
   - Duration display.
   - Better layout for portrait and landscape.

5. Add device discovery.
   - Start simple with manual IP still available.
   - Then add mDNS/NSD discovery.
   - TV should advertise name + port.

6. Decide control layer direction.
   - For personal MVP, HTTP POST commands may be enough.
   - For live progress/status, either fix WebSocket with a more robust server or use polling.

## Known UX Notes

- Current mobile UI is functional but rough.
- On landscape phone, some controls fit better than portrait.
- The video list now has thumbnails, which is important because file names are often not descriptive.
- `Choose from videos` should be the main path.
- `Select video file` should remain as fallback for SAF/manual file picking.

## Glossary

- Control port: `9090`
- Stream port: `8080`
- Mobile package: `com.smartcast.mobile`
- TV package: `com.smartcast.tv`
- Emulator bridge stream URL: `http://10.0.2.2:18080/...`
- Real TV stream URL: `http://PHONE_WIFI_IP:8080/...`

