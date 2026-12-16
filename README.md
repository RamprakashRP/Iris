<h1 align="center">IRIS</h1>

<p align="center">
  <b>Hands-free eyes &amp; ears bridge for Ray-Ban Meta Gen 2 on Samsung / Android &amp; Windows</b>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Platform-Samsung_Android_%2B_Windows-0EA5E9?style=flat-square" alt="Platform" />
  <img src="https://img.shields.io/badge/Meta_DAT_SDK-1.1.1-0668E1?style=flat-square" alt="Meta DAT SDK" />
  <img src="https://img.shields.io/badge/AI_Backend-Gemini_%2F_Project_2-34D399?style=flat-square" alt="AI Backend" />
  <img src="https://img.shields.io/badge/License-MIT-F59E0B?style=flat-square" alt="License" />
</p>

---

**Iris** is **Project 1** of a two-project personal AI system:

1. **Iris (this repository):** The lightweight Android + Windows hardware bridge connecting your **Ray-Ban Meta Gen 2** glasses and **Samsung S26 Ultra** to any AI backend over WebSocket.
2. **Personal AI Agent (Project 2 — separate repository):** Your long-term personal brain (memory, calendar, email, PC/home automation, safety approval gates) that Iris plugs into.

```text
Ray-Ban Meta Gen 2 ──Bluetooth──▶ Samsung S26 Ultra (Iris APK) ──Wi-Fi / Tailscale──▶ Windows Gemini Bridge / Project 2
  (cam + mic + spk)                (DAT SDK + STT/TTS + FGS)                            (LLM + Vision + Tools)
```

---

## Features (Modules 1 – 6)

- **100% Windows + Android Native:** No Mac, no Xcode, no iPhone, and no 7-day Apple sideload expiry.
- **Meta Wearables DAT SDK `1.1.1`:** Uses Maven Central artifacts (`mwdat-core`, `mwdat-camera`, `mwdat-inputs`, `mwdat-mockdevice`) with Developer Mode support.
- **3D-Style Animated Ray-Ban Meta Visualizer & Custom Adaptive Icon (`M6.2` / `M6.4` / `M6.5`):** Interactive Compose Canvas visualizer smoothly animating **Mannequin Wearing** <-> **Flying Off / Removed** <-> **Charging Case Dock** (and reverse) driven by live DAT/Bluetooth state, plus quick-action prompt chips, clear chat, and One UI themed icon support.
- **Battery-Smart App-Closed Mode + Single Master Toggle (`M5.5`):** Keeps searching & listening anytime Iris is open or kept in Recent Tabs. When swiped closed from Recents, Iris **completely shuts down** if glasses aren't connected — then wakes automatically via Bluetooth / Companion Device (`GlassesBluetoothReceiver` + `IrisCompanionService`) when Ray-Ban Meta powers on and connects (`Auto-Sleep When Glasses Off`), returning glasses immediately to stock whenever the **Master Switch**, notification **Stop (Stock Mode)**, or **`Iris Glasses`** Quick Settings tile is toggled OFF.
- **Instant Wi-Fi / 5G / Tailscale Handoff & Security (`M5.1` / `M5.2`):** `ConnectivityManager.NetworkCallback` re-probes Home vs. Away endpoints on network transitions without waiting for ping timeout, with optional TLS (`wss://`) and LAN/Tailscale-only bridge binding (`auto-private` / `tailscale-only`).
- **Samsung One UI Health Check & Rotating Logs (`M5.3` / `M5.4`):** In-app card detecting `IGNORE_BATTERY_OPTIMIZATIONS` / Unrestricted battery status with 1-tap Settings shortcut, plus `256 KB` rotating diagnostics logs (`Copy` / `Share`).
- **Hands-Free Hardware Inputs (`M2.1`):** Optional glasses capture button triggers (single-press = Talk, double-press = Talk + See, Back/Button = Interrupt) via `mwdat-inputs`.
- **Gemini Live Bidirectional Audio & ~1fps Continuous Video (`M4.2`):** Real-time duplex voice (`16kHz` PCM up / `24kHz` PCM down with AEC & barge-in interrupt) + ~1fps glasses video stream via `gemini-2.5-flash-native-audio-latest`.
- **High-Accuracy Direct Audio Fallback (`M4.1`):** Optional toggle streams raw 16kHz mono WAV straight to Gemini multimodal audio input, bypassing Android STT mishearings.
- **Pluggable Expressive Cloud TTS & Personas (`M4.3` / `M4.4`):** Choose Android TTS, **Gemini Cloud TTS** (`gemini-3.8-flash-lite-tts`), or **ElevenLabs** (`eleven_flash_v2_5`) with selectable voices (`Aoede`, `Kore`, `Puck`, `Fenrir`, `Charon`, `Leda`), personas (`Natural Warm`, `Concise Direct`, `Witty Companion`, `Calm Coach`), speech pace slider, and custom phrasing notes.
- **Zero-Token Fast-Path & Adaptive Vision (`M3.1` / `M3.3`):** `stop`, `repeat`, time/date, phone battery, timers, alarms, and live **Open-Meteo** weather run in `0` tokens, while glasses photos scale adaptively (`768px@70%` default vs `1280px@85%` for reading/OCR).
- **Tiered Model Router, Token Budgeting & Caching (`M3.2` / `M3.4` / `M3.5`):** Defaults to `gemini-3.5-flash-lite` (`thinkingLevel: "MINIMAL"`, `140` max output tokens), escalates complex/OCR queries to `gemini-3.5-flash`, compresses rolling chat history into a compact digest, and supports Gemini Context Caching.
- **Live Telemetry Dashboard (`M3.6`):** Real-time token/cost/latency dashboard at `http://localhost:8765/` and `/api/telemetry`.
- **Follow-Up Window & Quick Capture (`M2.3` / `M2.5`):** Auto re-opens mic after `?` replies and saves *"Note to self: ..."* / *"Save this"* captures under `bridge-server/captures/`.
- **Samsung Pocket Mode & OLED UI:** `IrisForegroundService` (`connectedDevice|microphone`) keeps Iris alive in your pocket, with pure `#000000` AMOLED UI and server auto-connect.
- **Home + Away Connectivity:** Alternates automatically between your Windows LAN IP and optional Tailscale host.
- **Mock Glasses Mode:** Built-in `MockDeviceKit` toggle to test without physical glasses.

---

## Prerequisites

| Component | Requirement |
|---|---|
| **PC** | Windows 10/11, **OpenJDK 17**, **Android SDK** (`compileSdk 36`, `minSdk 31`), **Node.js 18+** |
| **Phone** | Android 12+ (tested target: **Samsung Galaxy S26 Ultra**), **Meta AI** app v300+ |
| **Glasses** | Ray-Ban Meta Gen 2 (firmware V130+) |
| **Meta Account** | Verified account at [wearables.developer.meta.com](https://wearables.developer.meta.com/) with your Meta AI email linked under **Team → Members** |
| **AI Key** | A free or paid **Gemini API Key** from [Google AI Studio](https://aistudio.google.com/) |

---

## Quick Start

### 1. Start the Windows Gemini Test Bridge

```powershell
cd bridge-server
npm install
copy .env.example .env   # Paste your GEMINI_API_KEY
npm start
```

The server prints your Windows **LAN IP**, **Port (`8765`)**, and auto-generated **Token** (saved in `bridge-server/.bridge-token`).

### 2. Build & Install Iris on Your Samsung S26 Ultra

Enable **USB Debugging** on your S26 Ultra, plug it into your PC via USB, and run:

```powershell
cd android
.\gradlew.bat installDebug --no-daemon
```

### 3. Configure Samsung One UI for Pocket Mode

1. Go to **Settings → Apps → Iris → Battery** and select **Unrestricted** (prevents One UI from sleeping the background service).
2. In Iris, open **Setup**, enter your Windows **LAN IP**, Port `8765`, and **Token**, then tap **Save & Connect**.
3. Tap **Connect via Meta AI** (with Developer Mode enabled in Meta AI) and enable **Pocket Mode**.

---

## Repository Structure

```text
.
├── .agents/                  # Workspace rules, skills, and Meta DAT docs MCP config
├── android/                  # Iris Kotlin + Jetpack Compose Android app (Meta DAT 1.1.1)
├── bridge-server/            # Lightweight Node.js WebSocket + Gemini test bridge
├── docs/
│   ├── ARCHITECTURE.md       # System diagram, component map, WebSocket protocol spec
│   ├── DECISIONS_AND_CHANGELOG.md  # Every update & "why" behind technical/model choices
│   └── IDEAS_AND_ROADMAP.md  # Module-by-module backlog (Modules 1–6)
├── AGENTS.md                 # Always-on agent governance rules
├── CONTRIBUTING.md           # Workflow and verification standards
└── LICENSE                   # MIT License
```

---

## Documentation

- [Architecture & WebSocket Spec](docs/ARCHITECTURE.md)
- [Decisions & Change Log](docs/DECISIONS_AND_CHANGELOG.md)
- [Ideas & Modular Roadmap](docs/IDEAS_AND_ROADMAP.md)
- [Contributing Guide](CONTRIBUTING.md)

---

## License

MIT — see [LICENSE](LICENSE).
