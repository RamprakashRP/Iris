# Iris — System Architecture

Iris (**Project 1**) is intentionally built as a decoupled **hardware I/O bridge** so your wearable hardware and audio/camera plumbing stay completely separate from **Project 2** (your Personal AI Agent with long-term memory, tools, and approval gates).

## High-Level Data Flow

```text
+-----------------------+       Bluetooth (DAT + SCO/A2DP)       +----------------------------+
| Ray-Ban Meta Gen 2    | <====================================> | Samsung S26 Ultra (Iris)   |
| - Camera (on-demand)  |                                        | - WearablesManager (DAT)   |
| - Mic & Speakers      |                                        | - IrisAudioController      |
+-----------------------+                                        | - IrisForegroundService    |
                                                                 | - IrisBridgeClient (WS)    |
                                                                 +-------------+--------------+
                                                                               |
                                                           LAN Wi-Fi / Tailscale WebSocket
                                                                 ws://<host>:8765/ws
                                                                               |
                                                                               v
                                                                 +----------------------------+
                                                                 | Backend Server             |
                                                                 | - Current: bridge-server/  |
                                                                 |   (Gemini test bridge)     |
                                                                 | - Future: Project 2 Agent  |
                                                                 +----------------------------+
```

## Android App Components (`android/app/src/main/java/com/ramprakash/iris/`)

| Component | Responsibility |
|---|---|
| `MainActivity.kt` | Requests Android runtime permissions (`BLUETOOTH_CONNECT`, `RECORD_AUDIO`, `POST_NOTIFICATIONS`) and handles `Wearables.RequestPermissionContract` for glasses camera access. |
| `wearables/WearablesManager.kt` | Initializes Meta DAT `1.1.1`, tracks registration & device compatibility, provides `MockDeviceKit` toggle, runs `DeviceSession` -> `Camera` (`compressVideo = true`) on demand, fixes EXIF orientation on captured photos, compresses JPEG (max `1024px`, `82%`), and auto-shuts down the camera after 20s idle. |
| `audio/IrisAudioController.kt` | Routes Bluetooth SCO when glasses are active, drives `SpeechRecognizer` (`Push-to-Talk`, `Wake Word`, `Always Listen`), plays notification chimes, and speaks replies with Android `TextToSpeech` (with instant stop/interrupt). |
| `service/IrisForegroundService.kt` | Runs a `connectedDevice\|microphone` foreground service with partial wake lock so Iris stays alive when the Samsung S26 Ultra is locked in a pocket. |
| `network/IrisBridgeClient.kt` | OkHttp WebSocket client with Home LAN + Away Tailscale host alternation, URL sanitization, Bearer token header, and auto-reconnect. |
| `ui/IrisViewModel.kt` & `IrisScreen.kt` | Coordinates state flows, vision-keyword detection (`"this"`, `"look"`, `"read"`, etc.), settings persistence, and Jetpack Compose Material 3 UI. |

## WebSocket Protocol (`v1`)

Endpoint: `ws://<host>:<port>/ws`  
Auth Header: `Authorization: Bearer <token>`

### Client -> Server (`query` / `capture`)
```json
{
  "type": "query",
  "id": "uuid",
  "text": "What am I looking at?",
  "mimeType": "image/jpeg",
  "imageBase64": "<optional base64 JPEG>",
  "timestamp": 1797246000000
}
```
```json
{
  "type": "capture",
  "id": "uuid",
  "text": "Note to self: check router password",
  "mimeType": "image/jpeg",
  "imageBase64": "<optional base64 JPEG>",
  "timestamp": 1797246000000
}
```

### Server -> Client (`reply` / `error`)
```json
{
  "type": "reply",
  "id": "uuid",
  "text": "You are looking at a mechanical keyboard on your desk."
}
```
```json
{
  "type": "error",
  "id": "uuid",
  "message": "Human-readable error message"
}
```

## Module 2 Design Notes
- **Hardware Button Triggers (`mwdat-inputs`):** `WearablesManager` attaches `InputsConfiguration(CAPTURE_BUTTON, CAPTOUCH, ACTION_BUTTON)` once `DeviceSessionState.STARTED` is reached, mapping `DOUBLE_PRESS` (or two `SHORT_PRESS` events within 420ms) to `TALK_WITH_VISION`, single `SHORT_PRESS` to `TALK`, and `Back`/`Button` to `INTERRUPT`. Capability denial in Developer Center degrades gracefully.
- **Native 16kHz PCM Audio (`AudioCodec.PCM`):** Optional `audioStream` collector runs on `Dispatchers.IO` before `stream.start()` and cancels before `camera.close()`, feeding `IrisAudioController`'s local VAD gate.
- **Silent Local VAD + Follow-Up Window:** `IrisAudioController` uses an adaptive RMS noise-floor VAD thread (`16kHz` mono) in `WAKE_WORD` and `CONTINUOUS` modes so `SpeechRecognizer` only starts on speech onset (eliminating idle restart beeps), and re-opens the mic when a spoken reply ends with `?`.
- **Why Compressed Camera Stream + 20s Idle Sleep?** Meta's Android DAT SDK pauses uncompressed (`compressVideo = false`) streams when backgrounded; compressed streams survive lock screen, while 20s idle sleep preserves Gen 2 battery.
