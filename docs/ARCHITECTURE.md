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
| `MainActivity.kt` | Requests Android runtime permissions (`BLUETOOTH_CONNECT`, `RECORD_AUDIO`, `POST_NOTIFICATIONS`), refreshes Samsung One UI health state on resume, and handles `Wearables.RequestPermissionContract` for glasses camera access. |
| `runtime/IrisRuntime.kt` | Process-scoped singleton initialized by `IrisApplication` owning `WearablesManager`, `IrisBridgeClient`, `IrisAudioController`, and the single `masterEnabled` switch so Iris survives Recents swipe-close (`M5.5`). |
| `service/IrisForegroundService.kt` | `START_STICKY` (`connectedDevice\|microphone` with `connectedDevice` background-wake fallback) service keeping Iris alive while UI/Recents or glasses are active; shuts down on `onTaskRemoved` if no glasses are connected (`M5.5`). |
| `service/GlassesBluetoothReceiver.kt` | Listens for Meta / Ray-Ban Bluetooth ACL + Headset/A2DP connect/disconnect events to wake Iris when glasses connect and put Iris to standby sleep when closed & disconnected. |
| `service/IrisCompanionService.kt` | Android `CompanionDeviceService` supporting 1-tap `Link BT Auto-Wake` association for OS-sanctioned Android 14+ background wake on glasses connect. |
| `service/IrisTileService.kt` | Samsung Quick Settings tile (`Iris Glasses`) toggling `Active` vs `Stock Mode` from anywhere on the phone (`M5.5`). |
| `service/SystemHealthHelper.kt` | Checks One UI Unrestricted battery status & permissions with 1-tap Settings shortcuts (`M5.4`). |
| `diagnostics/IrisDiagnostics.kt` | Thread-safe in-memory ring buffer + `256 KB` rotating disk logs under `filesDir/logs/iris.log` (`M5.3`). |
| `wearables/WearablesManager.kt` | Initializes Meta DAT `1.1.1`, tracks registration & device compatibility, provides `MockDeviceKit` toggle, runs `DeviceSession` -> `Camera` (`compressVideo = true`) on demand, fixes EXIF orientation, adaptively scales/compresses JPEG (`768px@70%` vs `1280px@85%`), runs continuous ~1fps Live video streaming (`I420 -> NV21 -> JPEG` with `capturePhoto` fallback), and auto-shuts down after 20s idle. |
| `audio/IrisAudioController.kt` | Routes Bluetooth SCO when glasses are active, drives epoch/session-guarded direct-mic `SpeechRecognizer` (`Tap / Button`, `Hey Iris`, `Hands-Free`), plays glasses chimes, speaks via Android `TextToSpeech` or Cloud TTS `MediaPlayer` (`audio/wav`, `audio/mpeg`), and coordinates raw WAV (`M4.1`) & Live duplex (`M4.2`) modes. |
| `audio/DirectAudioRecorder.kt` | Captures `16kHz` mono PCM audio with RMS silence auto-stop (`1.3s` tail) and encodes a standard RIFF WAV clip for Gemini multimodal audio input (`M4.1`). |
| `audio/LiveDuplexAudioEngine.kt` | Full-duplex `16kHz` mic capture (with `AcousticEchoCanceler` + `NoiseSuppressor`) and streaming `24kHz` `AudioTrack` speaker playback with instant barge-in `flush()` (`M4.2`). |
| `audio/LocalFastPath.kt` | Deterministic zero-token device command router handling `stop`, `repeat`, `time`, `date`, `battery`, `timer`, and `alarm` intents locally in ~1ms before WebSocket dispatch. |
| `service/IrisForegroundService.kt` | Replaced above — see runtime/service entries. |
| `network/IrisBridgeClient.kt` | OkHttp WebSocket client with Home LAN + Away Tailscale host alternation, `ConnectivityManager.NetworkCallback` TCP re-probe on Wi-Fi/5G handoff (`M5.1`), URL sanitization, optional `wss://` TLS (`M5.2`), and Bearer auth. |
| `ui/IrisViewModel.kt`, `IrisScreen.kt` & `GlassesSceneCard.kt` | Coordinates state flows, local fast-path interception, vision-keyword detection + adaptive quality profiles, offline Three.js WebGL2 PBR 3D Ray-Ban Meta stage (`assets/glasses_stage.html` served via `WebViewAssetLoader`), quick-prompt chips, and AMOLED Compose UI. |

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
  "visionProfile": "768px@70%",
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
  "text": "You are looking at a mechanical keyboard on your desk.",
  "meta": {
    "tier": "lite",
    "model": "gemini-3.5-flash-lite",
    "totalTokens": 248,
    "latencyMs": 612
  }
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
- **Native 16kHz PCM Audio (`AudioCodec.PCM`):** Optional `audioStream` collector runs on `Dispatchers.IO` before `stream.start()` and cancels before `camera.close()`, keeping PCM telemetry decoupled from direct-mic `SpeechRecognizer` so full spoken queries never truncate.
- **Follow-Up Window & Quick Capture:** Re-opens the mic cleanly after `?` replies when Auto Follow-Up is enabled, and writes *"Note to self: ..."* / *"Save this"* captures under `bridge-server/captures/`.
- **Why Compressed Camera Stream + 20s Idle Sleep?** Meta's Android DAT SDK pauses uncompressed (`compressVideo = false`) streams when backgrounded; compressed streams survive lock screen, while 20s idle sleep preserves Gen 2 battery.

## Module 3 Design Notes — Cost & Latency Optimization
- **Zero-Token Local Fast-Path (`LocalFastPath.kt` + `optimizer.mjs`):** `stop`, `repeat`, time/date, battery % status, timers, alarms, live weather/temperature (`Open-Meteo` + country-biased geocoding/IP geo fallback), and bridge usage queries resolve deterministically without calling Gemini.
- **Tiered Model Router & Output Budgeting (`optimizer.mjs`):** Routes routine queries to `gemini-3.5-flash-lite` (`maxOutputTokens: 140`) and escalates dense OCR (`1280px@85%`) or complex multi-step queries to `gemini-3.5-flash` (`maxOutputTokens: 360`), falling back seamlessly if a tier is unavailable or rate-limited.
- **Adaptive Vision Resolution (`WearablesManager.kt`):** Sends `768px@70%` JPEG by default for scenes and upgrades to `1280px@85%` only when detail/reading keywords match.
- **Rolling Digest & Context Caching (`RollingContextManager` / `ContextCacheManager`):** Keeps the last 4 turns verbatim while folding older turns into a compact text digest, and automatically activates Gemini `cachedContents` when `profile.txt` + instructions exceed ~1,200 tokens.
- **Telemetry Dashboard (`telemetry.mjs`):** Serves live per-query/daily token, cost, tier-mix, and latency analytics at `http://localhost:8765/` and `/api/telemetry`.

## Module 4 Design Notes — Audio Quality, Personas & Gemini Live
- **Direct Audio Multimodal Input (`DirectAudioRecorder.kt` / `server.mjs`):** Sends `16kHz` mono WAV inline data directly to Gemini when `High-Accuracy Direct Audio` is toggled on, bypassing local STT misrecognitions on names, accents, or ambient noise.
- **Gemini Live Duplex Streaming (`live.mjs` / `LiveDuplexAudioEngine.kt` / `WearablesManager.startLiveVideoLoop`):** Connects phone audio (`16kHz` PCM up / `24kHz` PCM down with AEC) and ~1fps glasses JPEG frames upstream to `gemini-2.5-flash-native-audio-latest` via `BidiGenerateContent`, streaming live captions and barge-in interrupts (`live_interrupted`).
- **Pluggable Cloud TTS (`tts.mjs`):** Supports `gemini-3.8-flash-lite-tts` (`audio/wav` + automatic RIFF header wrapping for raw `audio/l16` fallback models) and optional ElevenLabs (`eleven_flash_v2_5`), played over A2DP stereo glasses speakers via `MediaPlayer`.
- **Conversational Persona & Phrasing (`persona.mjs`):** Shared presets (`Natural Warm`, `Concise Direct`, `Witty Companion`, `Calm Coach`), speech pace control, voice choice (`Aoede`/`Kore`/`Puck`/`Fenrir`/`Charon`/`Leda`), and custom style prompt synchronized across both turn-based and Gemini Live sessions.

## Module 5 Design Notes — Reliability, Security & App-Closed Mode
- **Process-Scoped Runtime (`IrisRuntime.kt`):** Decouples wearable/audio/WebSocket lifetimes from `IrisViewModel.onCleared()`, allowing Iris to keep working after swiping the UI from Recents while providing one authoritative `masterEnabled` toggle (in-app switch, notification action, and Quick Settings tile) to return glasses cleanly to stock behavior.
- **Instant Network Handoff (`IrisBridgeClient.kt`):** `ConnectivityManager.NetworkCallback` listens for transport switches (Wi-Fi <-> 5G/VPN), probes TCP reachability (`1.2s`) on Home vs. Away hosts, and immediately swaps WebSocket endpoints.
- **TLS & Interface Guard (`bridge-server/security.mjs`):** Enforces `auto-private` (loopback + RFC1918 + Tailscale `100.64.0.0/10`) or `tailscale-only` IP filtering on both HTTP and WebSocket upgrades, and switches seamlessly to `https`/`wss://` when `IRIS_TLS_CERT` and `IRIS_TLS_KEY` are configured.
- **One UI Health & Rotating Logs (`SystemHealthHelper.kt`, `IrisDiagnostics.kt`):** Surfaces Unrestricted battery status with 1-tap Android Settings launch and maintains dual-file `256 KB` rotating logs exportable via clipboard or system Share sheet.
