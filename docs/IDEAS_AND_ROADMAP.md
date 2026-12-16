# Iris — Feature Ideas & Modular Roadmap

> **Rule:** Every new feature idea is logged here inside the appropriate module. **Do NOT implement future modules automatically**—the user chooses which module or specific item to build next.

**Status Legend:** `[x]` Done · `[~]` In Progress · `[ ]` Planned / Idea

---

## Module 1 — Core Glasses & Voice Bridge (MVP)
*Goal: Reliable end-to-end loop between Ray-Ban Meta Gen 2, Samsung S26 Ultra, and Gemini on Windows.*

- [x] **M1.1** Android project scaffold with Meta DAT SDK `1.1.1` (`mwdat-core`, `mwdat-camera`, `mwdat-mockdevice`)
- [x] **M1.2** Meta AI app registration flow + MockDeviceKit test toggle
- [x] **M1.3** On-demand camera photo capture with EXIF rotation fix, JPEG scaling, and 20s idle sleep
- [x] **M1.4** Bluetooth SCO/HFP mic routing + Android `SpeechRecognizer` (`Tap to Talk`, `Wake Word`, `Always Listen`)
- [x] **M1.5** Android `TextToSpeech` playback + tap-to-stop interrupt + audio chimes
- [x] **M1.6** Samsung Pocket Mode (`IrisForegroundService` with `connectedDevice|microphone` + wake lock)
- [x] **M1.7** WebSocket client with Home LAN + Away Tailscale host fallback (`IrisBridgeClient`)
- [x] **M1.8** Lightweight Windows Node.js Gemini test bridge (`bridge-server/`)
- [x] **M1.9** Deploy & verify on physical Samsung S26 Ultra + Ray-Ban Meta Gen 2 hardware (Wireless ADB install, Wi-Fi bridge, text, voice, and Glasses Connected verified)

---

## Module 2 — Hands-Free Glasses UX & Hardware Inputs
*Goal: True eyes-free operation without touching the S26 Ultra.*

- [x] **M2.1** **Glasses Hardware Button Triggers (`mwdat-inputs`):** Single-press capture button to talk, double-press to talk *with* vision snapshot (requires `Inputs` capability approval in Meta Developer Center).
- [x] **M2.2** **Glasses Native Audio Stream (`AudioCodec.PCM` via `camera.stream.audioStream`):** Investigate capturing 16kHz PCM directly from `StreamConfiguration` (as in Meta's `BirdSpotter` sample) to avoid Bluetooth SCO/HFP switching hiccups when phone is locked.
- [x] **M2.3** **Follow-Up Conversation Window:** If Iris's spoken reply ends with a question (`?`), automatically re-open the mic for ~5 seconds without requiring a wake word or button press.
- [x] **M2.4** **Offline Wake-Word Engine:** Replace continuous Android `SpeechRecognizer` loop (which beeps/drains battery and relies on Google speech service) with a lightweight local wake-word / voice-activity detector so mic audio only streams to STT after `"Hey Iris"` (or speech onset) is heard.
- [x] **M2.5** **Quick Capture Voice Shortcuts:** Commands like *"Save this"*, *"Note to self: ..."* that snap a photo + transcribe straight into notes.

---

## Module 3 — Inference Cost & Latency Optimization
*Goal: Minimize Gemini API token usage and cost while keeping responses fast.*

- [x] **M3.1** **Local Deterministic Fast-Path (Zero Tokens):** Handle device/trivial commands locally on phone or Node bridge (e.g., *"stop"*, *"repeat that"*, *"what time is it"*, *"battery status"*, timer/alarm intents, or direct Home Assistant Assist commands) without calling Gemini.
- [x] **M3.2** **Tiered Model Router:** Classify query complexity and route simple commands/chitchat to `gemini-3.5-flash-lite` (cheapest/fastest) and escalate vision-heavy/complex reasoning to `gemini-3.5-flash` / `gemini-3.8-flash` / `gemini-4-hydrogen` only when needed.
- [x] **M3.3** **Adaptive Image Resolution & Compression:** Send `768px` @ `70%` JPEG for general scene questions ("what is this?") and only use `1024px–1280px` @ `85%` when text-reading keywords (`"read"`, `"menu"`, `"label"`, `"code"`, `"sign"`) are detected.
- [x] **M3.4** **Output Token Budgeting:** Enforce strict `maxOutputTokens` + concise spoken-style prompting so answers stay brief and cheap.
- [x] **M3.5** **Context Summarization & Gemini Context Caching:** Compress rolling chat history into a tiny summary instead of sending raw turns, and use Gemini Context Caching for large static personal profiles in Project 2.
- [x] **M3.6** **Usage & Cost Telemetry Dashboard:** Track per-query input/output/image tokens and estimated daily cost on the bridge server.

---

## Module 4 — Audio Quality & Gemini Multimodal Live
*Goal: Upgrade voice accuracy and naturalness beyond standard Android STT/TTS.*

- [x] **M4.1** **Raw Audio Direct-to-Gemini Fallback:** For ambiguous commands or noisy environments (or an optional "High Accuracy" toggle), send short recorded PCM/AAC audio clips straight to Gemini's multimodal audio input—eliminating STT transcription errors on names/accents.
- [x] **M4.2** **Gemini Live Bidirectional Streaming & Continuous Video Mode:** Add a real-time WebSocket mode using **Gemini Live API** (native audio + continuous ~1fps live video frames from glasses) so Iris sees continuously in real time rather than only single snapshots (e.g., cooking, troubleshooting hardware, walking navigation).
- [x] **M4.3** **Pluggable Cloud TTS:** Optional toggle in bridge/app for streaming ElevenLabs / Google Cloud TTS / Gemini audio replies instead of Android TTS.
- [x] **M4.4** **Conversational Persona, Phrasing & Expressive Voice:** Customize how Iris talks to you—tone, phrasing style, warmth, pacing, and emotional expression across both LLM response styling and expressive TTS / Gemini native audio delivery.

---

## Module 5 — Reliability, Security & Diagnostics
*Goal: Make Iris rock-solid all day on Samsung S26 Ultra.*

- [x] **M5.1** **Auto-Reconnect on Network Handoff:** Listen to Android `ConnectivityManager.NetworkCallback` so switching between home Wi-Fi and 5G/Tailscale triggers instant WebSocket re-probe (`home` vs `away`) without waiting for ping timeout.
- [x] **M5.2** **TLS (`wss://`) or Tailscale-Only Binding:** Restrict bridge server bind to LAN/Tailscale interfaces and support `wss://` when outside Tailscale.
- [x] **M5.3** **On-Device Rolling Diagnostics Log + Export:** Store rotating connection/DAT/audio logs in app files for fast debugging via `adb` or UI viewer.
- [x] **M5.4** **Samsung One UI Battery & Permission Health Check:** In-app card detecting if `IGNORE_BATTERY_OPTIMIZATIONS` / Unrestricted battery is set on S26 Ultra with a 1-tap settings shortcut.
- [x] **M5.5** **True App-Closed Background Mode + In-App Master Toggle:** Move `WearablesManager`, `IrisAudioController`, and `IrisBridgeClient` ownership out of `IrisViewModel` into `IrisForegroundService` (`START_STICKY`) so Iris keeps working even after swiping the Iris UI closed from Recents, controlled by a single master on/off toggle inside Iris (plus a quick Stop action in the persistent notification / Samsung Quick Settings tile) to immediately return glasses to normal stock behavior.

---

## Module 6 — Interactive UI, App Polish & 3D Ray-Ban Meta Visualizer
*Goal: Make Iris visually alive, tactile, cleanly branded, and crystal clear about glasses state.*

- [x] **M6.1** **Button Audit & Error Dismiss Fix:** Fix `Dismiss` so it clears errors across `bannerError`, `WearablesManager`, `IrisAudioController`, and `IrisBridgeClient`, and audit every toggle, chip, notification action, and button handler.
- [x] **M6.2** **Custom Iris Adaptive Launcher Icon:** Replace the basic monochrome eye vector with a layered cyan/obsidian Iris smart-glasses aperture logo + Android 13+ `<monochrome>` One UI themed icon support.
- [x] **M6.3** **Single-User APK Install Hygiene (Dual-App Fix):** Target `--user 0` cleanly in deploy scripts/docs so Samsung Multi-User / Secure Folder (`user 150`) does not mirror a duplicate Iris launcher icon.
- [x] **M6.4** **Animated 3D-Style Ray-Ban Meta Visualizer (`GlassesSceneCard`):** Interactive Compose `Canvas` 3D perspective scene smoothly animating transitions across all 3 physical states (**Wearing on Mannequin Head** <-> **Flying Off / Unfolded Glasses** <-> **Docking Inside Charging Case** and reverse) driven by live DAT/Bluetooth/Audio state, plus interactive state scrubber/preview.
- [x] **M6.5** **Lively UI & Quick Interactions:** Live animated audio equalizer bars, glowing status chips, 1-tap quick-prompt chips (*"What am I looking at?"*, *"Read this"*, *"Weather"*, *"Check battery"*, *"Note to self"*), and Clear Chat button.

---

## Module 7 — Project 2 Integration (Personal AI Agent Bridge)
*Goal: Connect Iris (Project 1) cleanly to your separate Personal AI Agent (Project 2).*

- [ ] **M7.1** **Unified Agent Protocol v2:** Extend WebSocket schema with `sessionId`, `deviceId: "glasses"`, `approvalRequired`, and streaming text/audio chunks.
- [ ] **M7.2** **Action Approval Gate on Phone/Glasses:** Sensitive actions requested by voice (sending emails, deleting files, payments, running PC commands) pause and request either a voice confirmation code or a Samsung push-notification tap before Project 2 executes them.
- [ ] **M7.3** **Home Visual Reference Memory:** Walk around rooms taking reference photos (*"this is my desk lamp"*) so Project 2 resolves *"turn off that lamp"* accurately.
- [ ] **M7.4** **Location Context & Live Tools (Weather / Web / Calendar):** Pass optional phone city/GPS context (when permitted) and wire live weather/web/calendar tools in Project 2 so queries like *"What is the weather?"* answer with real-time local data instead of asking for your location.
