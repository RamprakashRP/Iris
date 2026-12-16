# Iris — Decisions & Change Log

> Living engineering log tracking every prompt milestone, technical change, and the **rationale ("why")** behind every model, SDK, and architectural decision.

---

## Log Entry #40 — Authentic Ray-Ban Meta Clamshell Leather Case & Lightweight Interactive Compose UI
**Date:** 2026-12-16  
**Trigger:** User requested making the 3D charging case look like an authentic Ray-Ban Meta case and making all buttons, slides, transitions, and animations much more interactive and reactive without making the app heavy.

### Changes Made
- **`glasses_stage.html`:**
  - Replaced the flat capsule box with an authentic triangular-wedge **Ray-Ban Meta Gen 2 pebbled saddle-leather clamshell case**: curved wrap-around front overlap flap, 128×128 procedural leather grain/bump map (`makeLeatherTextures`), debossed `Ray-Ban META` crest (`makeCaseCrestTexture`), flush brushed-chrome circular clasp ring + central status LED dot, molded dark charcoal interior tray (`y = 0.125`), and standing center MagSafe nose-bridge post with 3 gold pogo pins.
  - Switched `animate()` from constant-rate linear stepping to critically damped **spring velocity physics** (`stageVel`), added **inertial touch drag momentum** (`dragVelYaw` / `dragVelPitch`), and added a **tap halo shockwave** (`tapPulse`).
- **`GlassesSceneCard.kt` & `IrisScreen.kt`:**
  - Added reusable lightweight `rememberPressBounce()` (`animateFloatAsState` spring press-scale `0.94f`) + `LocalHapticFeedback` across `Talk`, `Talk + See`, `Stop`, `Live Audio`, `Live + Video`, `Setup / Hide`, `Demo`, `Dismiss`, Quick-Action `AssistChip`s, `ListenMode` `FilterChip`s, and `Send`.
  - Added `AnimatedVisibility` (spring expand/fade) for `Setup` settings cards, error dismiss banner, `Demo` chip bar, `Stop` button, snapshot preview card, and Diagnostics log panel; `AnimatedContent` transitions for `statusLabel`, `Listening...`/`Talk`, Live buttons row, and header status; `animateColorAsState` dynamic status borders/dots; `ReactiveWaveformBars` synced to live mic/RMS energy; and `Modifier.animateItem()` on chat bubbles.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Procedural Leather Wedge Case + Pure Compose Springs** | `128×128` procedural canvas leather + Compose `spring` / `AnimatedVisibility` / `HapticFeedback` | Multi-megabyte external case `.glb` + heavy Lottie/Rive libraries | Delivers tactile Ray-Ban clamshell realism, inertial 3D gestures, and bouncy haptic responsiveness with near-zero APK size, RAM, or battery overhead. |

---

## Log Entry #39 — Subtle Parabolic Smile Sculpt & Tailored `0.468x` Wayfarer Fit
**Date:** 2026-12-16  
**Trigger:** User liked the `LeePerrySmith.glb` human bust and asked for a friendlier smiling expression plus 5–10% smaller Wayfarer sizing for a tighter facial fit.

### Changes Made
- **`glasses_stage.html`:**
  - Applied a vertex-space closed-lip smile sculpt on `LeePerrySmith.glb` (`pos.needsUpdate = true` + `computeVertexNormals()`): parabolic upward corner arc (`(adx / 0.44)^1.65`) along `y = 0.64`, relaxation of resting downward corner creases (`frownSoften`), and subtle cheekbone lift (`cheekW`).
  - Reduced `Wearing` frame scale by ~7.3% (`0.505 -> 0.468`, seated at `wearY = 0.348, wearZ = 0.114`) and added a subtle `0.052 rad` (~3°) outward temple-hinge splay when worn (`wearSplay`) so the front frame sits snugly inside the brow width while both temples clear the temples cleanly and hook onto the 3D ears.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Vertex Parabolic Smile + `0.052 rad` Temple Splay** | Runtime `BufferAttribute` parabolic mouth-corner curl + `0.468x` scale + `~3°` temple splay | Leaving frames wide (`0.505x`) or aggressive jaw deformation | Achieves a tighter, natural Ray-Ban fit across the brow without temple-cheek clipping, and softens the scanned head's stern expression into a friendly closed-lip smile without uncanny mesh tearing. |

---

## Log Entry #38 — Replace Procedural Head with Downloaded 3D Human Scan (`LeePerrySmith.glb`) & Measure-Fit Wayfarer Placement
**Date:** 2026-12-16  
**Trigger:** User requested downloading a real 3D human model first to eliminate procedural sphere anatomy flaws, then seating the Wayfarer glasses accurately onto the face.

### Changes Made
- **Bundled 3D Assets (`android/app/src/main/assets/`):**
  - Added Three.js r187 `GLTFLoader.js`, `BufferGeometryUtils.js`, `SkeletonUtils.js` (rewritten to local relative imports so zero CDN/network dependency is needed inside Android `WebViewAssetLoader`).
  - Added [`LeePerrySmith.glb`](https://github.com/mrdoob/three.js/tree/dev/examples/models/gltf/LeePerrySmith) (`405 KB` 3D human head + neck + shoulders scan by Lee Perry-Smith / Infinite-Realities, CC-BY 3.0) and `LeePerrySmith_License.txt`.
- **`glasses_stage.html`:**
  - Inspected `POSITION` vertex bounds of `LeePerrySmith.glb` (`temple halfWidth = 1.581`, `ears = -1.897 / +1.723` -> center `-0.087`, `bridge y = 1.60`, `noseTip = 1.10`) and centered/scaled the bust at `0.38x` (`position = (+0.033, -0.26, -0.82)`) in dark matte architectural slate (`0x2c3648`, `roughness: 0.80`), switching off transparency once faded in (`smoothWear >= 0.995`) for clean opaque depth buffering.
  - Extended `armProfile` length (`1.64..2.08`) to realistic eyewear temple-to-ear proportions while remaining compact when folded inside the charging case.
  - Seated the Wayfarer frames at `wearY = 0.342`, `wearZ = 0.11`, `glassesScale = 0.505` with portrait camera `(1.52, 0.88, 7.15)` so the keyhole bridge rests directly on the nose and both temple hooks drape cleanly behind the scanned 3D ears.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **3D Laser-Scanned Human Bust** | Locally bundled `LeePerrySmith.glb` (`GLTFLoader`) in matte dark slate | Procedural deformed sphere / remote CDN asset | Real anatomical ears, brow, lips, nose bridge, jawline, and collarbones eliminate uncanny procedural spheres while loading in ~80 ms offline via `WebViewAssetLoader`. |

---

## Log Entry #37 — Sculpted Human Bust Anatomy & Exact `0.69x` Wayfarer Fit
**Date:** 2026-12-16  
**Trigger:** User reported the transition animation worked well, but the human bust proportions and glasses fit on the face looked awkward ("dumb").

### Changes Made
- **`glasses_stage.html`:**
  - Adjusted portrait framing to `camera.position = (1.68, 0.92, 7.55)` with `stageYaw = -0.09` when `Wearing` (~18° net 3/4 portrait) instead of an oblique ~40° profile, preventing the far lens from overhanging off the edge of the head silhouette.
  - Re-proportioned the monolithic architectural bust (`0x263244`, `roughness: 0.87`) with adult head temple width (`±0.85`), 50/50 vertical eye line (`headMesh.position = (0, 0.20, -0.66)`, `0.85 × 0.96 × 0.68`), contoured brow ridge, eye orbits, zygomatic cheekbones, nose bridge + tip, lip ledge, crisp jawline taper, proportional anatomical neck (`r = 0.52`), and ears at `(±0.84, 0.24, -0.86)`.
  - Scaled `Wearing` Wayfarer frames down from `0.77` to **`0.69`** at `(wearY = 0.23, wearZ = 0.025)` with darker piano-black acetate (`0x0f141c`) so the keyhole bridge sits naturally on the nose and both temple arms sweep snugly along the cheeks over the ears.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Monolithic Architectural Bust + `0.69x` Wayfarers at 18°** | Continuous matte slate bust (`±0.85` temple width, `r = 0.52` neck) + `0.69x` glasses + ~18° 3/4 portrait | Separate dark hair-cap sphere (`hairMesh`) / `0.77x` oversized frames at ~40° | Eliminates oversized-sunglasses overhang and bowl-cap seams, seating the Wayfarers organically on the nose and ears at true eyewear proportions. |

---

## Log Entry #36 — Refine 3D Studio Camera Framing, Bust Proportions, and Case-Clearance Choreography
**Date:** 2026-12-16  
**Trigger:** Visual screenshot inspection on S26 Ultra showed the charging case & side temples zoomed too closely (`z = 5.15`), temples clipping slightly outside head ears, and the metallic bust sphere overpowering the glasses.

### Changes Made
- **`glasses_stage.html`:**
  - Pulled studio camera back (`fov = 30°`, `position = (2.25, 1.38, 7.65)`) and scaled the leather charging case to `0.82` (`dockY = -0.92`, tucked scale `0.62`) so the closed/open case, folded glasses, full 360° turn, and wearing bust all fit comfortably inside the card margins without cropping or looking oversized.
  - Resculpted the mannequin bust in matte slate charcoal (`0x253042`, `roughness: 0.90`) with slimmer facial silhouette (`0.78 x 1.08 x 0.92`), brow/orbit/cheekbone planes, contoured nose bridge at `z ≈ -0.02`, recessed chin, ears raised to `y = 0.21` beneath the temple bends, and open beveled shoulder plinth stopping cleanly at `y = -1.765` above the `y = -1.78` floor (eliminating shoulder-floor WebGL z-fighting).
  - Tailored `Wearing` placement (`wearY = 0.22`, `wearZ = 0.06`, `glassesScale = 0.77`) so the Wayfarer bridge sits directly on the nose and both side temples pass naturally over the ears.
  - Staged case lid opening (`caseT 0.02..0.32`), clean lift above the cradle (`0.15..0.80`), `360°` spin (`0.20..0.92`), and temple folding (`0.18..0.85`) without intersecting the case lid, verified visually on Samsung S26 Ultra (`screencap`).

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Matte Bust + Pulled-Back Studio Camera** | Matte slate sculptural bust (`roughness: 0.90`, open plinth above floor) + `z = 7.65` framing + `0.82x` case | Glossy egg sphere at `z = 5.15` + coplanar shoulder cap at `y = -1.72` | Eliminates WebGL z-fighting on the base, seats Wayfarer bridge & temples anatomically onto nose/ears, keeps piano-black frames as hero, and prevents case over-zoom. |

---

## Log Entry #35 — Fix Blank WebView 3D Viewport (`NaN` Camera Aspect / Hardware Layer) & Studio Lighting Contrast
**Date:** 2026-12-16  
**Trigger:** Three.js stage appeared blank on S26 Ultra; Chromium logs confirmed Three.js loaded, exposing a `0x0` initial `AndroidView(WebView)` layout causing `camera.aspect = NaN` plus missing `MATCH_PARENT` LayoutParams and dark-on-dark frame contrast.

### Changes Made
- **`glasses_stage.html`:**
  - Replaced `window.innerWidth / window.innerHeight` initialization with `Math.max(1, ...)` guards, `ResizeObserver`, and client-size resync inside `animate()` so `PerspectiveCamera.aspect` never turns `NaN`.
  - Switched `THREE.Clock` -> `performance.now()` and `PCFSoftShadowMap` -> `PCFShadowMap` for Three.js r183 compatibility.
  - Enhanced studio HDRI softboxes, glossy Wayfarer rim contrast (`0x1b222c`), camel-leather sheen (`0x734427`), and sculpted bust illumination (`0x2c384d`).
- **`GlassesSceneCard.kt`:**
  - Set `ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)`, `View.LAYER_TYPE_HARDWARE`, and `WebChromeClient` (`IrisWebGL` logs) on `WebView`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **`ResizeObserver` + Safe `initW/H` Guard** | Dynamic WebView size polling & `MATCH_PARENT` hardware layer | Single `load` `window.innerWidth` read | Compose `AndroidView` mounts `WebView` at `0x0` before measure pass completes; `0/0` poisoned Three.js's projection matrix with `NaN`. |

---

## Log Entry #34 — Realistic Three.js WebGL2 PBR 3D Ray-Ban Meta Studio Stage
**Date:** 2026-12-16  
**Trigger:** User requested replacing the stylized 2D/3D vector bust & glasses with a realistic, Meta-app-grade 3D Ray-Ban Meta + leather charging case + sculptural mannequin bust (with true side temples, `360°` spin, and hinged arm folding into/out of the box).

### Changes Made
- Bundled offline Three.js (`android/app/src/main/assets/three.core.js`, `three.module.js`) + `androidx.webkit:webkit:1.12.1` (`WebViewAssetLoader`) in `android/app/build.gradle.kts`.
- Created `android/app/src/main/assets/glasses_stage.html`:
  - Procedural softbox studio HDRI (`PMREMGenerator`) for glossy piano-black Wayfarer clearcoat acetate, dark tinted polarized lenses, chrome hinge rivets, camera bezel & privacy LED lighting, and shadow-casting studio pedestal.
  - Articulated 3D Wayfarer frames with independent left/right Z-staggered hinge pivots (`-1.54` / `+1.49 rad` staggered arm folding), chunky Meta temples with silver accents & ear hooks, hinged camel-espresso pebble-leather charging case with glowing pill LED, and sculpted matte-obsidian anatomical studio head bust.
  - Interactive pointer-drag 360° inspection + automatic hardware-driven transitions across `In Case (0)` ↔ `Out / Unworn (1)` (`360°` spin + simultaneous temple fold/unfold) ↔ `Wearing (2)`.
- Rewrote `GlassesSceneCard.kt` to drive `window.irisStage.update(...)` cleanly from live `DonState`, `HingeState`, `ChargingState`, and `btAudioConnected`, keeping optional `Demo` chips tucked behind a collapsible pill.
- Synchronized `docs/ARCHITECTURE.md`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Offline Three.js WebGL2 + `WebViewAssetLoader`** | Bundled Three.js PBR studio scene (`glasses_stage.html`) | Flat 2D `Canvas` or unbundled online CDN | Delivers genuine PBR clearcoat acetate reflections, real 3D side temples, hinged folding, and studio shadows cleanly at 60fps completely offline inside the APK. |

---

## Log Entry #33 — True 3D Ray-Ban Meta Projection, 360° Hinged Fold, DAT Live Sensor Detection & Session Timeout Fix
**Date:** 2026-12-16  
**Trigger:** User requested live auto-detection across In Case / Out / Wearing, sharper Anime-Editorial 3D styling showing side temples and Ray-Ban Meta details with a 360° rotating hinged fold into/out of the case, eliminating `"Glasses session timed out"` false popups, and investigating Samsung showing 2 installed copies (`User 95 DUAL_APP` / `User 150 Secure Folder`).

### Changes Made
- **`WearablesManager.kt` & `IrisRuntime.kt`:**
  - Read real hardware metadata (`DonState`, `HingeState`, `ChargingState`, `LinkState`, and `batteryLevel`) from `Wearables.devicesMetadata` into `GlassesStatus`.
  - Gated `startButtonSession()` so sessions only spin up when glasses are genuinely active/worn (`btAudioConnected || donState == DONNED || mockEnabled`), and suppressed idle `"Glasses session timed out"` alerts when glasses are sitting unused/in case.
- **`GlassesSceneCard.kt`:**
  - Replaced flat 2D shapes with real 3D Euler projection (`rotate3D` + `project3D` + Z-sorted painter's order) rendering Wayfarer frame geometry, camera/LED modules, and hinged folding side temples.
  - Added full `360°` Y-axis rotation paired with hinged arm folding (`88°`/`84°`) on **Removed <-> Charging Case** transitions, flying cleanly onto a sharp 3/4 anime-editorial portrait when **Wearing**.
  - Kept live DAT + BT auto-detection as default (`AUTO LIVE`), with collapsible optional `Demo` preview chips and battery badge (`batteryPercent`).
- **Dual-App Investigation:** Confirmed Samsung `UserInfo{95:DUAL_APP}` and `UserInfo{150:Secure Folder}` existed on device alongside `User 0`; targeted `--user 0` on install and cleaned `user 95` if present.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **3D Euler Vertex Renderer** | Pure Compose `Canvas` `Vec3` projection + Z depth-sort | Flat 2D paths or external GLTF engine | Enables genuine side temple visibility, hinged folding kinematics, and smooth `360°` spin between box and hand at 60fps with zero extra APK size. |
| **Hardware-Gated Session Start** | Trigger DAT button session on `DONNED` / BT audio & suppress idle timeout banners | Polling `createSession` continuously while doffed | Stops nuisance `"Glasses session timed out"` popups while the glasses rest folded inside their charging case. |

---

## Log Entry #32 — Fix Charging-Case Standby Sleep & Notification Dismissal (`hasActiveDevice` Latch)
**Date:** 2026-12-16  
**Trigger:** User placed glasses in the charging box and saw Iris's `"Iris active with Ray-Ban Meta"` notification remain visible; on-device `iris.log` confirmed `ACL_DISCONNECTED` + Headset/A2DP disconnects fired immediately, yet `evaluateStandbySleepNow()` kept staying active.

### Changes Made
- **`IrisRuntime.kt`:**
  - Stopped trusting DAT's cached `hasActiveDevice` alone when keeping background service alive: `evaluateStandbySleepNow()` now requires an active Bluetooth audio link (`IrisBluetoothHelper.isAnyGlassesAudioConnected`) or `mockEnabled`. Once glasses BT disconnects inside the case, `IrisForegroundService` (and its notification) shuts down immediately — and when UI is also closed/swiped away, `sleepToStandby()` tears down DAT + WebSocket + service completely after a 2.5s debounce.
  - Opening the UI while glasses are in the case no longer forces the `"Iris active"` persistent notification until glasses actually connect via Bluetooth.
- **`GlassesBluetoothReceiver.kt`:**
  - Scoped `isAnyGlassesAudioConnected()` strictly to `AudioManager.GET_DEVICES_OUTPUTS` matching Ray-Ban / Meta / Oakley / remembered MAC addresses, removing the global `HEADSET`/`A2DP` profile check that caused false positives when unrelated earbuds or watches were paired.
- **`GlassesSceneCard.kt`:**
  - Tied `liveStage` to `btAudioConnected` alongside `hasActiveDevice` so the 3D glasses immediately fly back into the charging case when docked in the box.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Bluetooth Audio Gate for Active State** | Require live `AudioManager` BT route (`A2DP`/`SCO`) for background active state & Wearing 3D stage | Trusting Meta DAT `activeDeviceFlow()` alone | On-device logs proved Meta DAT keeps `activeDeviceFlow()` non-null even after Ray-Ban Meta drops `ACL` & `HEADSET`/`A2DP` inside the charging case; `AudioManager` tracks physical case/wear state accurately. |

---

## Log Entry #31 — Module 6: Interactive UI, Error Dismiss Fix, Custom Iris Icon & 3D Glasses Visualizer (`M6.1`–`M6.5`)
**Date:** 2026-12-16  
**Trigger:** User reported error banner Dismiss not clearing errors, Samsung showing 2 installed copies (`user 150` Secure Folder / multi-user ADB install), requested a sleeker app logo, a lively 3D-animated Ray-Ban Meta visualizer (**Mannequin Wearing <-> Flying / Removed <-> In Case**, reversible), interactive quick actions, and moved Project 2 Integration to Module 7.

### Changes Made
- **M6.1 Button Audit & Error Dismiss Fix (`WearablesManager.kt`, `IrisAudioController.kt`, `IrisBridgeClient.kt`, `IrisRuntime.kt`, `IrisScreen.kt`):**
  - Added `clearError()` to all three subsystem managers and invoked all of them from `IrisRuntime.clearError()` so Dismiss always clears the active banner regardless of source.
  - Gated `VoiceActionCard` controls cleanly on `masterEnabled` and replaced deprecated `LocalClipboardManager` with native `ClipboardManager` + Toast feedback on Log Copy.
- **M6.2 Custom Adaptive Icon (`ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`, `ic_launcher.xml`, `colors.xml`):**
  - Redesigned Iris's launcher icon with Wayfarer smart-glasses silhouette framing glowing cyan camera & emerald AI aperture lenses, plus `<monochrome>` layer for Samsung One UI icon theming.
- **M6.3 Single-User Install Hygiene (`build-and-deploy-iris/SKILL.md`):**
  - Diagnosed `adb install -r` mirroring across Samsung multi-user (`user 150` Secure Folder); updated deploy command to `adb install -r --user 0`.
- **M6.4 & M6.5 3D Glasses Visualizer & Interactive UI (`GlassesSceneCard.kt`, `IrisScreen.kt`, `IrisViewModel.kt`):**
  - Built `GlassesSceneCard` using Compose `Canvas` 3D-perspective shading + spring animations interpolating smoothly between **In Charging Case (`0f`)** <-> **Removed / Flying (`1f`)** <-> **Wearing on Mannequin Head (`2f`)** with glowing camera LED, acoustic voice arcs, and `Auto (Live)` / manual preview chips.
  - Added 1-tap quick-prompt `AssistChip`s (`What do I see?`, `Read Text`, `Weather`, `Battery`, `Quick Note`) and `Clear` chat action.
- Moved Project 2 Integration from Module 6 to **Module 7** in `docs/IDEAS_AND_ROADMAP.md`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Compose Canvas 3D-Perspective Visualizer** | Native GPU-accelerated Compose `Canvas` (`0f <-> 1f <-> 2f` spring curve) | External `.glb`/SceneView ~15 MB NDK dependency | Zero APK bloat, 60fps spring-interpolated transitions between mannequin/floating/case states, and real-time reactive camera LED & voice wave coupling. |
| **Root-Cause Error Clear** | Clear `WearablesManager`, `IrisAudioController`, `IrisBridgeClient`, and `bannerError` together | Clearing only `bannerError` in ViewModel | Banner displays `bannerError ?: glasses.lastError ?: audio.error ?: bridge.lastError`; clearing only `bannerError` left hardware/network errors stuck on screen. |

---

## Log Entry #30 — Battery-Smart Bluetooth Wake & Auto-Sleep Standby (`M5.5` Refinement)
**Date:** 2026-12-16  
**Trigger:** User requested that Iris **not** stay running forever in the background when not manually opened: keep searching/running whenever `MainActivity` is open or kept in Recent Tabs, shut off completely when swiped closed and glasses are disconnected, and automatically wake up when Ray-Ban Meta connects over Bluetooth (or Companion Device Manager).

### Changes Made
- Added `android/app/src/main/java/com/ramprakash/iris/service/GlassesBluetoothReceiver.kt` (`IrisBluetoothHelper` + `GlassesBluetoothReceiver`) watching `ACL_CONNECTED`, `ACL_DISCONNECTED`, `BluetoothHeadset`, and `BluetoothA2dp` connection state changes for Ray-Ban / Meta / Oakley / remembered MAC addresses.
- Added `android/app/src/main/java/com/ramprakash/iris/service/IrisCompanionService.kt` (`CompanionDeviceService` + `REQUEST_COMPANION_RUN_IN_BACKGROUND` / `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND` in `AndroidManifest.xml`) so users can optionally link glasses for Android 14+ background FGS exemption via **Link BT Auto-Wake**.
- Updated `IrisForegroundService.kt` (`onTaskRemoved` + safe Android 14+ `connectedDevice` background-wake fallback / tap notification), `IrisRuntime.kt` (`isUiTaskAlive`, `autoWakeOnBluetooth`, `evaluateStandbySleepNow`, 3s disconnect debounce, `sleepToStandby`, `wakeFromStandby`), `MainActivity.kt`, `IrisViewModel.kt`, and `IrisScreen.kt`.
- Updated `README.md` and `docs/ARCHITECTURE.md`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Event-Driven Sleep/Wake** | Shut down DAT + WS + FGS on swipe-close/BT disconnect; wake on BT connect (`ACL` / `Profile` / `CDM`) | Forever-running `START_STICKY` FGS polling DAT | Eliminates all idle battery drain when glasses sit in the charging case while still keeping full search active whenever the app is open or sitting in Recents. |
| **Android 14+ Background FGS Fallback** | `connectedDevice\|microphone` -> fallback `connectedDevice` -> tap notification | Unconditional `startForeground(microphone)` | Prevents `ForegroundServiceStartNotAllowedException` if One UI denies background microphone FGS before `CompanionDeviceManager` association is granted. |

---

## Log Entry #29 — Module 5: Reliability, Security & True App-Closed Background Mode (M5.1 – M5.5)
**Date:** 2026-12-16  
**Trigger:** User requested starting **Module 5** to harden network handoffs, bridge TLS/interface security, on-device logs, Samsung One UI battery health, and app-closed background operation with a single master stock-mode toggle.

### Changes Made
- **M5.1 Instant Network Handoff (`IrisBridgeClient.kt`):**
  - Added `ConnectivityManager.NetworkCallback` observing Wi-Fi <-> 5G/VPN transitions, immediately probing Home vs. Away TCP reachability and reconnecting WebSocket without waiting for a 20s ping timeout.
- **M5.2 TLS (`wss://`) & Interface Binding (`bridge-server/security.mjs`, `server.mjs`, `.env.example`, `IrisScreen.kt`):**
  - Enforced `IRIS_INTERFACE_MODE` (`auto-private` loopback + RFC1918 + Tailscale `100.64.0.0/10`, `tailscale-only`, or `all`) across HTTP & WebSocket connections.
  - Added optional HTTPS/`wss://` support (`IRIS_TLS_CERT`, `IRIS_TLS_KEY`) plus `Use TLS (wss://)` switch in Android Setup.
- **M5.3 On-Device Rolling Diagnostics Log (`IrisDiagnostics.kt`, `IrisScreen.kt`):**
  - Added thread-safe ring buffer + rotating `256 KB` disk logs (`filesDir/logs/iris.log` / `iris.log.1`) with an expandable UI viewer, Clipboard copy, and system Share export.
- **M5.4 Samsung One UI Battery & Permission Health (`SystemHealthHelper.kt`, `AndroidManifest.xml`, `MainActivity.kt`):**
  - Added `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` and an in-app Health Card checking Unrestricted battery, Microphone, Bluetooth Connect, and Notifications with 1-tap Samsung Settings shortcuts refreshed on `onResume()`.
- **M5.5 App-Closed Background Runtime + Master Toggle (`IrisRuntime.kt`, `IrisApplication.kt`, `IrisForegroundService.kt`, `IrisTileService.kt`, `IrisViewModel.kt`):**
  - Moved `WearablesManager`, `IrisBridgeClient`, and `IrisAudioController` lifecycle into `IrisRuntime` owned by `IrisApplication` (`onCleared()` in `IrisViewModel` no longer tears down glasses/bridge when swiped from Recents).
  - Added single Master Switch (`Iris Active` vs `Stock Mode`) in header, `Stop (Stock Mode)` notification action in `IrisForegroundService`, and `IrisTileService` Samsung Quick Settings tile to immediately disconnect and restore normal glasses behavior.
- Synchronized `README.md`, `docs/ARCHITECTURE.md`, and `docs/IDEAS_AND_ROADMAP.md`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Process-Scoped `IrisRuntime`** | Owned by `IrisApplication` + kept awake by `START_STICKY` `IrisForegroundService` | Owning SDK/WebSocket inside `IrisViewModel` | Swiping Iris from Recents calls `ViewModel.onCleared()`; decoupling runtime from UI lets glasses buttons, wake word, and bridge survive UI dismissal. |
| **FGS Permission Guard** | Only call `startForegroundService(microphone\|connectedDevice)` after Mic + BT granted | Unconditional start in `Application.onCreate()` | Prevents Android 14+ `SecurityException` on cold launch before runtime permissions are granted. |
| **Private-By-Default Interface Filter** | `auto-private` (`RFC1918 + Tailscale 100.64/10 + loopback`) + optional `wss://` | Unfiltered `0.0.0.0` bind | Blocks accidental public exposure on untrusted networks while letting Wi-Fi LAN and Tailscale connect seamlessly. |

---

## Log Entry #28 — Opt-In Inference Guardrails & Project 1 / Project 2 Persona Boundary
**Date:** 2026-12-16  
**Trigger:** Architectural review of Module 4 cost exposure (`M4.1` direct audio, `M4.2` Gemini Live continuous video/audio, `M4.3` Cloud TTS value vs. Android TTS) and `M4.4` ownership once Project 2 (Personal AI Agent) is connected.

### Decisions & Rationale
| Topic | Decision | Why |
|---|---|---|
| **M4.1 Direct Audio (`directAudioEnabled`)** | Keep **OFF by default (`false`)**; strictly opt-in toggle | Sending raw `16 kHz` WAV audio bypasses free Android `SpeechRecognizer` and local `0`-token `LocalFastPath`, costing ~25–32 audio tokens/sec. Reserve only for noisy rooms, accents, or hard-to-spell names. |
| **M4.2 Gemini Live (`liveActive` / `liveWithVideo`)** | Strictly manual/explicit opt-in (`Live Audio` / `Live + Video` buttons) | Continuous `1fps` JPEG frames (~258 image tokens/sec) plus duplex native audio consume quota rapidly; should never start automatically on launch or wake word. |
| **M4.3 Cloud TTS Purpose (`ttsProvider`)** | Keep **Android TTS (`0` cost) default**; Cloud TTS optional | Android TTS is free and fast, while `Gemini Cloud TTS` (`gemini-3.8-flash-lite-tts`) / `ElevenLabs` provide noticeably warmer, more human phrasing over A2DP without needing full Gemini Live streaming. |
| **M4.4 Persona Ownership (Project 1 vs. Project 2)** | **Project 2 owns core personality & memory**; Iris (`P1`) stays thin | Iris (`bridge-server/persona.mjs`) only bridges phrasing presets until Project 2 is wired up; once Project 2 connects, Project 2 owns prompt persona/tone while Iris retains only hardware audio pace (`speechRate`) and TTS/speaker delivery. |

---

## Log Entry #27 — Module 4: Audio Quality, Cloud TTS, Personas & Gemini Live Multimodal Streaming (M4.1 – M4.4)
**Date:** 2026-12-16  
**Trigger:** User requested starting **Module 4** to add direct multimodal audio fallback, Gemini Live bidirectional streaming (~1fps video + native duplex voice), pluggable Cloud TTS, and customizable conversational persona/phrasing.

### Changes Made
- **M4.1 Raw Audio Direct-to-Gemini Fallback (`DirectAudioRecorder.kt`, `IrisAudioController.kt`, `server.mjs`):**
  - Added an adaptive RMS silence-detecting `16kHz` mono WAV recorder and in-app `High-Accuracy Direct Audio` toggle; sends `audioBase64` (`audio/wav`) inline directly to Gemini alongside optional glasses photos.
- **M4.2 Gemini Live Bidirectional Audio & Continuous ~1fps Video (`bridge-server/live.mjs`, `LiveDuplexAudioEngine.kt`, `WearablesManager.kt`, `IrisBridgeClient.kt`):**
  - Added `GeminiLiveSession` proxying `BidiGenerateContent` WebSocket (`gemini-2.5-flash-native-audio-latest`) with `inputAudioTranscription`, `outputAudioTranscription`, instant barge-in `live_interrupted`, and live telemetry logging.
  - Added `LiveDuplexAudioEngine` streaming `16kHz` PCM mic audio with `AcousticEchoCanceler` + `NoiseSuppressor` upstream and `24kHz` PCM playback downstream with instant `AudioTrack.flush()` on interruption.
  - Added `WearablesManager.startLiveVideoLoop()` extracting ~1fps `640px` JPEGs from `Stream.videoStream` (I420 -> NV21 -> JPEG, with compressed `capturePhoto()` fallback).
- **M4.3 Pluggable Cloud TTS (`bridge-server/tts.mjs`, `IrisAudioController.kt`):**
  - Added `Android TTS`, `Gemini Cloud TTS` (`gemini-3.8-flash-lite-tts` with `gemini-3.1-flash-tts-preview` fallback + automatic 44-byte RIFF WAV header wrapping for raw `audio/l16`), and optional `ElevenLabs` (`eleven_flash_v2_5`).
  - Added `playEncodedSpeech()` in `IrisAudioController.kt` clearing SCO for A2DP stereo playback via `MediaPlayer` with speed scaling and Android TTS fallback.
- **M4.4 Conversational Persona, Phrasing & Expressive Voice (`bridge-server/persona.mjs`, `IrisViewModel.kt`, `IrisScreen.kt`):**
  - Added persisted persona presets (`Natural Warm`, `Concise Direct`, `Witty Companion`, `Calm Coach`), prebuilt Gemini voice selector (`Aoede`, `Kore`, `Puck`, `Fenrir`, `Charon`, `Leda`), custom phrasing instruction field, and speech pace slider synchronized across both turn-based and Live modes.
- Synchronized `README.md`, `docs/ARCHITECTURE.md`, `bridge-server/.env.example`, and `bridge-server/telemetry.mjs`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Gemini Live Native Audio Model** | `gemini-2.5-flash-native-audio-latest` via `BidiGenerateContent` | REST turn-by-turn polling | Live API model probe confirmed `setupComplete`, `outputTranscription`, and streaming `24kHz` PCM with native barge-in interruption and zero STT middleman. |
| **Default Cloud TTS Engine** | `gemini-3.8-flash-lite-tts` (plus optional ElevenLabs) | ElevenLabs-only paid requirement | Probed directly on user's Gemini key (`200 audio/wav`), so expressive Cloud TTS works immediately with zero extra accounts/billing while keeping ElevenLabs pluggable. |
| **I420 Uncompressed Video + Fallback** | Uncompressed `videoStream` I420->NV21->JPEG (`~1fps`) with `capturePhoto()` fallback | Only `capturePhoto()` loop | `videoStream` captures silent shutter-free frames on active Live sessions while compressed `capturePhoto()` ensures graceful resilience across firmware/power states. |

---

## Log Entry #26 — Zero-Token Live Weather Resolver (`Open-Meteo` + IP Geo)
**Date:** 2026-12-15  
**Trigger:** User asked *"what's the temperature in Waterloo"* and *"what is the temperature"*, and Gemini responded that it lacks live weather/location data; testing Gemini `google_search` grounding returned `HTTP 429 RESOURCE_EXHAUSTED` on the free tier.

### Changes Made
- Added `tryLiveWeatherFastPath()` in `bridge-server/optimizer.mjs`:
  - Detects weather/temperature/forecast questions (`hasImage = false`), extracts an optional city (`"in Waterloo"`), or falls back to `IRIS_DEFAULT_CITY` / 30-minute cached `ip-api.com` geo.
  - Ranks Open-Meteo geocoding matches by user country preference first (resolving `"Waterloo"` to `Waterloo, Ontario` in Canada instead of Waterloo, IA), then fetches real-time conditions + high/low via Open-Meteo Forecast API with `0` Gemini tokens.
- Wired live weather hits into `bridge-server/server.mjs` and logged them to `TelemetryStore` (`tier: "fast-path"`, `model: "open-meteo"`).
- Documented `IRIS_DEFAULT_CITY`, `IRIS_DEFAULT_COUNTRY`, and `IRIS_TEMP_UNIT` in `bridge-server/.env.example` and `docs/ARCHITECTURE.md`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Open-Meteo + Country-Biased Geocode** | Free Open-Meteo REST + `ip-api` fallback | Gemini `google_search` grounding | Grounding hit `HTTP 429` free-tier quota limits, whereas Open-Meteo needs no key, uses `0` Gemini tokens, responds in ~200 ms, and disambiguates cities like `Waterloo, Ontario` accurately. |

---

## Log Entry #25 — Report On-Phone Fast-Path Hits to Bridge Telemetry Dashboard
**Date:** 2026-12-15  
**Trigger:** User tested local fast-path commands while watching `http://localhost:8765/` and saw no activity on the dashboard (`telemetry` counters stayed at `0`).

### Changes Made
- Updated `android/app/src/main/java/com/ramprakash/iris/network/IrisBridgeClient.kt` and `IrisViewModel.kt`:
  - Added `sendFastPathTelemetry()` (`type: "telemetry"`) whenever `LocalFastPath` handles an on-device command, so zero-token hits (`phone-local`) appear live in `http://localhost:8765/`.
- Updated `android/app/src/main/java/com/ramprakash/iris/audio/LocalFastPath.kt`:
  - Added extra natural phrasing variants for time and battery checks (`"what is the time"`, `"check the battery"`, `"what's my battery"`).
- Updated `bridge-server/server.mjs`:
  - Handled incoming `"telemetry"` WebSocket messages and recorded them under `tier: "fast-path"` in `TelemetryStore`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Async Telemetry Forwarding** | Best-effort WebSocket `type: "telemetry"` notification after local execution | Local-only logging or forcing fast-path through server | Keeps ~1 ms offline responsiveness on-phone while still surfacing zero-token savings live on `http://localhost:8765/`. |

---

## Log Entry #24 — Module 3: Inference Cost & Latency Optimization (M3.1 – M3.6)
**Date:** 2026-12-15  
**Trigger:** User requested starting **Module 3** to cut Gemini API token usage, lower vision payload sizes, keep responses crisp, and add a live cost/token telemetry dashboard.

### Changes Made
- **M3.1 Local Deterministic Fast-Path (`LocalFastPath.kt`, `bridge-server/optimizer.mjs`):**
  - On-phone zero-token router in `android/app/src/main/java/com/ramprakash/iris/audio/LocalFastPath.kt` handles `stop`/`cancel`, `repeat that`, `what time is it`, `what date is it`, `battery status` (`BatteryManager`), timers (`AlarmClock.ACTION_SET_TIMER`), and alarms (`AlarmClock.ACTION_SET_ALARM`, plus `SET_ALARM` permission in `AndroidManifest.xml`) in ~1ms before WebSocket dispatch.
  - Bridge-side fast-path (`tryBridgeFastPath`) handles clock, date, repeat, `clear history`, and spoken `"usage stats"` queries at `0` Gemini tokens.
- **M3.2 Tiered Model Router & M3.4 Output Token Budgeting (`bridge-server/optimizer.mjs`, `bridge-server/server.mjs`, `bridge-server/.env.example`):**
  - Default queries route to `gemini-3.5-flash-lite` (`thinkingLevel: "MINIMAL"`, `IRIS_MAX_OUTPUT_TOKENS_LITE = 140`).
  - Dense OCR (`1280px@85%` or `"read"`, `"menu"`, `"label"`, `"receipt"`, etc.) and complex multi-step prompts (`>= 24` words or `"explain"`, `"compare"`, `"calculate"`, `"debug"`, etc.) escalate to `GEMINI_SMART_MODEL` (`gemini-3.5-flash`, `IRIS_MAX_OUTPUT_TOKENS_SMART = 360`), with automatic fallback to Lite/`gemini-3.1-flash-lite` on `404`/`429`/`503`.
- **M3.3 Adaptive Image Resolution & Compression (`WearablesManager.kt`, `IrisViewModel.kt`, `IrisBridgeClient.kt`):**
  - Replaced static `1024px@82%` snapshots with `VisionQualityProfile.STANDARD` (`768px@70%`) for general visual queries and `VisionQualityProfile.HIGH_DETAIL` (`1280px@85%`) when reading/text/detail keywords match; reports `visionProfile` over WebSocket.
- **M3.5 Context Summarization & Gemini Context Caching (`RollingContextManager`, `ContextCacheManager`):**
  - Keeps only the last `4` turns verbatim while deterministically folding older turns into a <= 700-char conversation digest.
  - Supports Gemini `/v1beta/cachedContents` automatic caching (`TTL 1h`) when static system instructions + `profile.txt` exceed Gemini's ~1,200-token minimum cache threshold, staying safely inline below threshold.
- **M3.6 Usage & Cost Telemetry Dashboard (`bridge-server/telemetry.mjs`, `IrisScreen.kt`):**
  - Parses `usageMetadata`, logs daily/lifetime token counts, fast-path hits, tier splits, latency, and estimated USD cost into gitignored `bridge-server/telemetry.json`.
  - Serves an auto-refreshing dark dashboard at `http://localhost:8765/` and JSON at `/api/telemetry`, plus sends `meta` (`tier`, `model`, `totalTokens`, `latencyMs`) back to Android chat bubbles (`Iris · lite · 248 tok · 612ms`).
- Synchronized `README.md`, `docs/ARCHITECTURE.md`, and `.gitignore`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **On-Phone + Bridge Fast-Path** | Local Kotlin intent checks first, bridge fast-path second | LLM tool calls for clock/battery/timers | Device intents cost `0` API tokens, run offline in ~1ms, and open Samsung Clock timers/alarms natively via `AlarmClock`. |
| **Adaptive Vision Profiles** | `768px@70%` default / `1280px@85%` OCR trigger | Always `1024px@82%` or always `1280px` | Cuts typical JPEG bytes & upload/decode latency by ~45–55% for everyday scenes while keeping crisp text readability when `"read"`/`"menu"`/`"label"` is spoken. |
| **Deterministic History Digest + Optional Cache** | Zero-token rolling digest (`4` verbatim turns) + threshold-guarded `cachedContents` | Unbounded turn list or forced `cachedContents` call | Prevents linear context bloat without extra summarizer calls, and avoids HTTP 400 cache errors until a large Project 2 profile (`>= 1200` tokens) is attached. |

---

## Log Entry #23 — Module 2 Milestone Verified & Completed (Hands-Free Glasses UX & Hardware Inputs)
**Date:** 2026-12-15  
**Trigger:** Field verification on Samsung Galaxy S26 Ultra (`SM_S948W`) + Ray-Ban Meta Gen 2 confirmed all Module 2 capabilities working end-to-end (Stop button fix across all 3 modes, 1-breath & 2-step `"Hey Iris"`, glasses speaker chimes, follow-up window, quick captures, and hardware input triggers).

### Milestone Summary (Module 2 — M2.1 through M2.5)
- **M2.1:** Meta DAT SDK `1.1.1` hardware button triggers (`mwdat-inputs` single-press talk, double-press talk with vision snapshot).
- **M2.2:** Glasses native audio stream / telemetry plumbing (`AudioCodec.PCM` / SCO routing).
- **M2.3:** Auto follow-up conversation window when spoken replies end with `?`.
- **M2.4:** Reliable epoch- and session-guarded `"Hey Iris"` (1-breath & 2-step) and Hands-Free continuous SpeechRecognizer loops without `ERROR_CLIENT (5)` loops.
- **M2.5:** Quick capture voice shortcuts (`"Save this"`, `"Note to self: ..."`) saving photos & notes into `bridge-server/captures/`.

### Active Model & SDK Specs
- **Primary LLM:** `gemini-3.5-flash-lite` (`thinkingConfig.thinkingLevel = "MINIMAL"`, ~0.6s typical latency)
- **Fallback LLM:** `gemini-3.1-flash-lite`
- **Meta Wearables DAT SDK:** `1.1.1` (`mwdat-core`, `mwdat-camera`, `mwdat-inputs`, `mwdat-mockdevice`)
- **Android Target:** `minSdk = 31`, `compileSdk = 36`, `targetSdk = 36`, `versionName = "0.1.0"`

---

## Log Entry #22 — Stop ERROR_CLIENT Retry Loop, 1-Breath Wake Aliases & Glasses Chimes
**Date:** 2026-12-15  
**Trigger:** Field testing found 3 issues: (1) tapping Stop (`interrupt()`) in all 3 modes stopped briefly then restarted listening in an infinite `ERROR_CLIENT (5)` loop, (2) 1-breath `"Hey Iris, what is your name?"` transcribed over BT HFP as `"yeah it is what is your name"` and failed wake matching, and (3) detection chimes were silent inside the Ray-Ban Meta glasses speakers.

### Changes Made
- Updated `android/app/src/main/java/com/ramprakash/iris/audio/IrisAudioController.kt`:
  - Added `recognizerSessionId` + `userCancelled` guards evaluated at the top of every `RecognitionListener` callback (`isStale()`), and detached `onReadyForSpeech` from resetting `clientErrorRetries` so cancelling/stopping `SpeechRecognizer` never triggers stale `ERROR_CLIENT (5)` retries or restarts.
  - Destroyed/rebound `SpeechRecognizer` cleanly inside `stopListening()` and `speak()` and released Bluetooth SCO (`clearAudioRoute()`) on stop when not speaking.
  - Rewrote `matchWakeWord()` with a start-anchored regex matching punctuation variants (`"Hey, Iris, ..."`), phonetic BT HFP wake variants (`"yeah it is"`, `"hey it is"`, `"hey sire"`, etc.), and `"iris ..."` prefixes so **both** 1-breath (`"Hey Iris, what is your name?"`) and 2-step (`"Hey Iris"` -> pause -> question) work seamlessly.
  - Updated `playTone()` to route chimes over `AudioManager.STREAM_VOICE_CALL` (when BT HFP SCO is connected) or `AudioManager.STREAM_MUSIC` (when on A2DP/media) at volume `95` *after* `routeGlassesScoIfAvailable()` settles, using `TONE_PROP_BEEP2` on 2-step wake detection and `TONE_PROP_ACK` on query dispatch.
- Updated `android/app/src/main/java/com/ramprakash/iris/ui/IrisViewModel.kt`:
  - `interrupt()` now also resets `listenMode` back to `ListenMode.PUSH_TO_TALK` so tapping Stop completely exits continuous modes.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Session-Scoped Listener ID** | `recognizerSessionId` + `userCancelled` checked on every callback | Reading global `listenEpoch` inside `onError` | Samsung `SpeechRecognizer.cancel()` emits async `ERROR_CLIENT (5)` after `stopListening()` returns; session-scoped cancellation ensures cancelled recognizers cannot retry or re-arm listening. |
| **BT Stream-Aware Chimes** | `STREAM_VOICE_CALL` (SCO) / `STREAM_MUSIC` (A2DP) post-route at vol `95` | `STREAM_NOTIFICATION` pre-route at vol `60` | Samsung One UI + Ray-Ban Meta HFP does not route `STREAM_NOTIFICATION` tones into glasses earpieces during SCO communication mode; switching streams after SCO opens makes chimes clearly audible in the glasses. |

---

## Log Entry #21 — Replace Pipe/AudioRecord Handoff with Epoch-Guarded Direct SpeechRecognizer
**Date:** 2026-12-15  
**Trigger:** Field testing found 3 issues: `Tap / Button` unexpectedly auto-listened (`Auto Follow-Up` default + unguarded callbacks), `Hey Iris` showed partial text then ignored/restarted, and `Hands-Free` chopped `"what is 8+8"` to `"what"`/`"what's in"`.

### Changes Made
- Rewrote `android/app/src/main/java/com/ramprakash/iris/audio/IrisAudioController.kt`:
  - Removed the `AudioRecord` / `EXTRA_AUDIO_SOURCE` pipe that caused premature `onEndOfSpeech()` mid-sentence cutoffs.
  - Switched all 3 modes (`Tap / Button`, `Hey Iris`, `Hands-Free`) to direct-mic `SpeechRecognizer` with `MIN_INPUT_MS = 2500L`, `SILENCE_MS = 2200L`, and `EXTRA_BIASING_STRINGS`.
  - Added `listenEpoch` guard on every delayed restart and TTS completion callback so switching to `Tap / Button` or tapping `Stop` never leaves a stale listening loop alive.
  - Added `"hey sire"`, `"hey cyrus"`, `"sire"`, `"cyrus"` start-anchored wake aliases and clearer `"Say ... first"` feedback.
- Updated `android/app/src/main/java/com/ramprakash/iris/ui/IrisViewModel.kt`:
  - Changed `autoFollowUpEnabled` default to `false` so `Tap / Button` strictly only listens when tapped (user can opt into Auto Follow-Up via toggle).

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Direct-Mic SpeechRecognizer** | Direct mic with `MIN_INPUT_MS = 2500L` + `SILENCE_MS = 2200L` | `AudioRecord` + `EXTRA_AUDIO_SOURCE` pipe | Samsung `SpeechRecognizer` fired premature `onEndOfSpeech()` on pipe buffering, chopping `"what is 8+8"` to `"what"` and clipping wake words. Direct mic captures full sentences cleanly with zero handoff loss. |
| **Epoch-Guarded Lifecycle** | `listenEpoch` token + `autoFollowUpEnabled = false` default | Unversioned `postDelayed` callbacks | Ensures `Tap / Button` never auto-starts listening unless the user taps Talk or explicitly enables Auto Follow-Up. |

---

## Log Entry #20 — 16x Latency Fix (`thinkingLevel: "MINIMAL"`) & SCO-to-A2DP TTS Settle Delay
**Date:** 2026-12-14  
**Trigger:** User reported all modes showed recognized text with apparent "no output"; live timing benchmark showed `gemini-3.5-flash-lite` spent `10,049 ms` in default thinking mode for `"hi"` (dropping to `599 ms` with `thinkingLevel: "MINIMAL"`), and Bluetooth SCO -> A2DP switching had `0ms` settle delay before `tts.speak()`.

### Changes Made
- Updated `bridge-server/server.mjs`:
  - Enabled `thinkingConfig: { thinkingLevel: "MINIMAL" }` for Gemini 3.5+ models (cutting latency from ~10s to ~0.6s).
  - Added `AbortSignal.timeout(15_000)` and per-request latency logging.
- Updated `android/app/src/main/java/com/ramprakash/iris/audio/IrisAudioController.kt`:
  - Added a `260ms` settle delay after releasing Bluetooth SCO before `tts.speak()` so Samsung A2DP doesn't swallow spoken replies, plus TTS lifecycle logs.
- Updated `android/app/src/main/java/com/ramprakash/iris/ui/IrisViewModel.kt`:
  - Cleared `isSending` if the WebSocket disconnects mid-request so `"Thinking..."` cannot get stuck.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Gemini 3.5 Thinking Budget** | `thinkingLevel: "MINIMAL"` | Default thinking (`~10s` per query) or `thinkingBudget: 0` (HTTP 400 on 3.5) | `thinkingBudget: 0` returns HTTP 400 on `gemini-3.5-flash-lite`, whereas `thinkingLevel: "MINIMAL"` cut live latency from `10,049 ms` to `599 ms`. |
| **SCO -> A2DP TTS Delay** | `260ms` post-clear settle before `tts.speak()` | Immediate `tts.speak()` (`0ms`) | Gives Samsung Bluetooth stack time to switch from HFP call audio back to A2DP media before speaking. |

---

## Log Entry #19 — Fix 3x Pre-Roll Speed & Add `EXTRA_BIASING_STRINGS` for `"Hey Iris"`
**Date:** 2026-12-14  
**Trigger:** `adb logcat` showed full sentences completing (`"yes what's 12 * 8"`), because `Thread.sleep(10L)` streamed 30ms pre-roll frames at 3x speed and distorted `"Hey Iris"` into `"yes"`/`"Harris"`.

### Changes Made
- Updated `android/app/src/main/java/com/ramprakash/iris/audio/IrisAudioController.kt`:
  - Paced `preRoll` pipe writes at `26ms` per `30ms` frame (~1x real time) instead of `10ms`.
  - Added `RecognizerIntent.EXTRA_BIASING_STRINGS` (`["Hey Iris", "Iris", wakeWord]`) on Android 13+.
  - Added a brief 1.8s `"Ignored (say ...): ..."` feedback status when a wake word isn't matched.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Pre-Roll Pacing** | `26ms` per `30ms` frame (~1x real time) | `10ms` (3x fast-forward) | Android's `EXTRA_AUDIO_SOURCE` expects real-time pacing; 3x speed squished `"Hey Iris"` into a 200ms syllable that STT heard as `"yes"`. |
| **STT Acoustic Biasing** | `EXTRA_BIASING_STRINGS` (`"Hey Iris"`, `"Iris"`) | Accepting `"yes"` (high false-trigger risk) | Directly improves `"Hey Iris"` recognition accuracy on S26 Ultra without false-triggering on normal conversation. |

---

## Log Entry #18 — Async Pipe Writer & Start-Anchored Wake Aliases (`"Harris"` / `"Iris"`)
**Date:** 2026-12-14  
**Trigger:** `adb logcat` revealed two causes of mid-sentence cutoffs and missed wake words: `Thread.sleep` during pre-roll stalled `AudioRecord.read()`, and Google STT transcribed `"Hey Iris"` as `"Harris"` or `"Iris ..."`.

### Changes Made
- Updated `android/app/src/main/java/com/ramprakash/iris/audio/IrisAudioController.kt`:
  - Offloaded pre-roll + live PCM pipe writes to a `LinkedBlockingQueue` + `IrisPipeWriter` thread so `AudioRecord.read()` never drops frames.
  - Increased silence timeout (`EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS = 2200L`) to avoid cutting off mid-sentence pauses.
  - Anchored wake matching near the start of utterances and added `"hey harris"` + start-of-utterance `^(?:iris|harris|aries)\b` matching (opening a follow-up window if spoken alone).

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Async Pipe Writer** | `LinkedBlockingQueue` + `IrisPipeWriter` thread | Sleeping on the `AudioRecord.read()` thread | Blocking `AudioRecord` for 220ms dropped live speech frames and caused bursty audio that made `SpeechRecognizer` cut off mid-sentence. |
| **Start-Anchored Phonetic Aliases** | Match `^(iris\|harris\|aries)` only at utterance start | Matching anywhere / strict `"hey iris"` only | Google STT frequently transcribes `"Hey Iris"` as `"Harris"` or `"Iris"`; anchoring to utterance start catches real wake triggers without false-triggering on movie dialogue. |

---

## Log Entry #17 — Fix False Vision Triggers ("what is...") & Tighten Wake-Word Sensitivity
**Date:** 2026-12-14  
**Trigger:** Asking *"what is the weather"* accidentally captured a photo, background movie dialogue triggered wake/VAD, and Gemini asked for location due to no weather/GPS tool yet.

### Changes Made
- Updated `android/app/src/main/java/com/ramprakash/iris/ui/IrisViewModel.kt`:
  - Replaced overly broad substring matching (`"what is"`, `"this"`, `"that"`, `"show"`, `"look"`) with word-boundary visual phrases (`VISION_PHRASE_PATTERNS`, e.g., `"what is this"`, `"what am i looking at"`, `"look at this"`, `"read this"`).
- Updated `android/app/src/main/java/com/ramprakash/iris/audio/IrisAudioController.kt`:
  - Removed bare `"iris"` from default wake candidates (requiring greeting prefix like `"hey iris"` / `"hi iris"` / `"ok iris"`).
  - Raised `MIN_RMS_THRESHOLD` to `780.0` and `SPEECH_ONSET_FRAMES` to `5` to reduce false triggers from TV/movie dialogue.
- Logged **M6.4** (*Location Context & Live Tools*) in `docs/IDEAS_AND_ROADMAP.md`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Vision Intent Matching** | Word-boundary visual phrases (`"what is this"`, `"look at that"`) | Broad single keywords (`"what is"`, `"show"`, `"this"`) | `"what is"` matched non-visual queries like *"what is the weather"*, wasting glasses battery and adding latency. |
| **Wake-Word Precision** | Require greeting prefix + higher VAD floor (`780.0`, 5 frames) | Matching bare `"iris"` at lower RMS | Prevents ambient TV/movie speech from false-triggering camera/LLM calls. |

---

## Log Entry #16 — Fix Pipe Premature Read-Close & Rescue Partial Transcripts on Speech End
**Date:** 2026-12-14  
**Trigger:** User saw blue partial text (`"Hearing: ..."`) disappear on sentence completion without triggering a query.

### Changes Made
- Updated `android/app/src/main/java/com/ramprakash/iris/audio/IrisAudioController.kt`:
  - Split `finishPipeWriteOnly()` (called on `onEndOfSpeech` to signal EOF) from `closePipeResources()` (called only on `onResults`/`onError` so `readFd` is never closed before final recognition results arrive).
  - Cached `lastPartialTranscript` to rescue transcripts if `onResults` arrives empty or `ERROR_NO_MATCH`/`ERROR_SPEECH_TIMEOUT` fires immediately after partial results.
  - Added phonetic wake variants (`"hey ires"`, `"hey iries"`, `"high iris"`) and `Log.d` diagnostics for `onResults`/`onError`/wake matching.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Pipe FD Teardown Timing** | Close `writeStream` on `onEndOfSpeech`; close `readFd` only on `onResults`/`onError` | Closing both FDs in `onEndOfSpeech` | Closing `readFd` in `onEndOfSpeech` tore down the audio pipe before `SpeechRecognizer` finished emitting final results, causing partial blue text to vanish with no query sent. |

---

## Log Entry #15 — Fix VAD + Wake Word Pre-Roll Clipping (`EXTRA_AUDIO_SOURCE` Pipe)
**Date:** 2026-12-14  
**Trigger:** User tested `VAD + Hey Iris` and observed the VAD meter detect voice and vanish without running the query (because `"Hey Iris"` was spoken during the VAD handoff gap before `SpeechRecognizer` opened).

### Changes Made
- Updated `android/app/src/main/java/com/ramprakash/iris/audio/IrisAudioController.kt`:
  - Added a `~660ms` PCM ring buffer (`preRollFrames`) inside local VAD.
  - On API 33+, streams the pre-roll + live `AudioRecord` PCM into `SpeechRecognizer` via `RecognizerIntent.EXTRA_AUDIO_SOURCE` (`ParcelFileDescriptor.createPipe()`), with automatic fallback to direct mic if unsupported.
  - Added flexible wake-word matching (`"hey iris"`, `"hi iris"`, `"ok iris"`, `"iris"`, etc.) and a wake-only follow-up prompt window when the user says just `"Hey Iris"` and pauses.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Wake-Word Pre-Roll Delivery** | `EXTRA_AUDIO_SOURCE` PCM pipe with ~660ms ring buffer + direct-mic fallback | Keeping 140ms mic handoff gap | Without pre-roll, the `"Hey Iris"` wake phrase is already finished before `SpeechRecognizer` opens, causing wake-word filtering to drop the request. Streaming pre-roll via pipe preserves the wake phrase with zero missed syllables. |

---

## Log Entry #14 — Fix Speech Error 5 (`ERROR_CLIENT`), Expand Capture Triggers & Log Persona Idea (M4.4)
**Date:** 2026-12-14  
**Trigger:** Field testing revealed `Speech error code: 5` (`ERROR_CLIENT`), `"Test Capture"` hitting Gemini (which told the user to say `"Hey Meta"`), and user feedback requesting live video streaming clarification + expressive AI persona/emotion (`M4.4`).

### Changes Made
- Updated `android/app/src/main/java/com/ramprakash/iris/audio/IrisAudioController.kt`:
  - Added a 140ms audio HAL settle delay after stopping VAD `AudioRecord` / switching Bluetooth SCO before starting `SpeechRecognizer`.
  - Automatically destroys and recreates `SpeechRecognizer` on `ERROR_CLIENT (5)` / `ERROR_RECOGNIZER_BUSY (8)`, retrying once in single-shot mode or recovering cleanly in VAD loop.
- Updated `android/app/src/main/java/com/ramprakash/iris/ui/IrisViewModel.kt` and `bridge-server/server.mjs`:
  - Expanded quick-capture phrases (`"test capture"`, `"save photo"`, `"save note"`, `"quick note"`, `"capture photo"`) and attached a glasses photo whenever `"capture"`/`"photo"`/`"this"` is spoken.
  - Updated `SYSTEM_PROMPT` so Gemini knows Iris handles vision snapshots directly and never tells the user to say `"Hey Meta"`.
- Updated `docs/IDEAS_AND_ROADMAP.md`:
  - Added **M4.4** (*Conversational Persona, Phrasing & Expressive Voice*) and clarified continuous live video streaming under **M4.2**.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Speech `ERROR_CLIENT (5)` Mitigation** | 140ms AudioRecord/SCO settle + recognizer destroy/retry | Leaving raw `SpeechRecognizer` error unrecovered | Samsung One UI's speech client throws `ERROR_CLIENT (5)` if `SpeechRecognizer.startListening` collides with `AudioRecord.release()` or SCO routing transitions; resetting the client + brief settle eliminates hangs. |
| **Video Streaming Placement** | Keep Module 1/2 snapshot-on-demand; continuous video in `M4.2` (Gemini Live) | Streaming raw frames to REST `generateContent` | Streaming continuous frames to stateless REST would burn free-tier RPM/tokens in seconds; **M4.2** Gemini Live WebSocket is purpose-built for continuous ~1fps video + audio. |

---

## Log Entry #13 — Module 2 Complete (Hands-Free UX, Hardware Inputs, Local VAD & Quick Capture)
**Date:** 2026-12-14  
**Trigger:** User selected **Module 2** (`M2.1`–`M2.5`) to build hands-free glasses triggers, native PCM audio, follow-up listening, silent local VAD, and quick-capture notes.

### Changes Made
- Added `com.meta.wearable:mwdat-inputs:1.1.1` to `android/gradle/libs.versions.toml` and `android/app/build.gradle.kts`.
- Updated `android/app/src/main/java/com/ramprakash/iris/wearables/WearablesManager.kt` and `MainActivity.kt`:
  - **M2.1:** Attached `InputsConfiguration` (`CAPTURE_BUTTON`, `CAPTOUCH`, `ACTION_BUTTON`) on session start with 420ms double-press debouncing (`SHORT_PRESS` -> Talk, `DOUBLE_PRESS` / 2x short -> Talk + See, `Back`/`Button` -> Interrupt) and graceful fallback if Developer Center approval is absent.
  - **M2.2:** Added opt-in `AudioCodec.PCM(RATE_16000, 1)` collection (`audioStream` on `Dispatchers.IO`) with normalized RMS level meter.
- Updated `android/app/src/main/java/com/ramprakash/iris/audio/IrisAudioController.kt`:
  - **M2.3:** Auto-reopens the mic for a follow-up answer when Iris's spoken reply ends with `?`.
  - **M2.4:** Replaced the noisy continuous `SpeechRecognizer` restart loop with an offline adaptive-noise-floor RMS VAD thread (or M2.2 glasses PCM stream) that only starts `SpeechRecognizer` on sustained speech onset.
- Updated `IrisBridgeClient.kt`, `IrisViewModel.kt`, `IrisScreen.kt`, `.gitignore`, and `bridge-server/server.mjs`:
  - **M2.5:** Added quick-capture detection (*"save this"*, *"note to self: ..."*, etc.) and `type: "capture"` handling saving Markdown + JPEG files to `bridge-server/captures/` (git-ignored).
- Updated `README.md`, `docs/ARCHITECTURE.md`, and marked `M2.1`–`M2.5` `[x]` in `docs/IDEAS_AND_ROADMAP.md`.

### Active Module 2 Specs
- **Primary AI Model:** `gemini-3.5-flash-lite` (fallback: `gemini-3.1-flash-lite`, `maxOutputTokens: 256`)
- **Meta SDK:** `mwdat-core`, `mwdat-camera`, `mwdat-inputs`, `mwdat-mockdevice` `1.1.1`
- **Android Target:** `minSdk 31` / `compileSdk 36` / `targetSdk 36` on Samsung Galaxy S26 Ultra (`SM_S948W`)

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **M2.1 Double-Press Detection** | Handle both `CapturePressType.DOUBLE_PRESS` and 420ms 2x `SHORT_PRESS` | `DOUBLE_PRESS` only | Different glasses firmware versions decompose rapid double-presses either as `DOUBLE_PRESS` or two `SHORT_PRESS` events; supporting both guarantees reliability. |
| **M2.2 Opt-In PCM Audio** | Experimental toggle requesting `Permission.MICROPHONE` | Always forcing `AudioCodec.PCM` | `Audio Streaming` is experimental and requires Developer Center approval; keeping it opt-in prevents breaking standard `SpeechRecognizer` / SCO voice capture. |
| **M2.4 Offline VAD** | Adaptive RMS energy gate (`16kHz` mono) before `SpeechRecognizer` | Proprietary Porcupine SDK / continuous `SpeechRecognizer` loop | Zero third-party API keys or native `.so` bloat, zero idle Google Speech beeps, and works seamlessly with either `AudioRecord` or M2.2 glasses PCM frames. |
| **M2.5 Quick Capture Storage** | Local daily Markdown (`captures/YYYY-MM-DD.md`) + JPEG files | Sending every `"Note to self"` to Gemini | Zero LLM tokens for plain voice notes; only calls Gemini for a 1-line caption when saving a photo without spoken text. |

---

## Log Entry #12 — Log Idea M5.5 (Work Even When Iris UI Is Closed + Master Toggle)
**Date:** 2026-12-14  
**Trigger:** User requested a future feature so Iris continues working even when the Iris app UI is closed, controlled by a single toggle button inside Iris.

### Changes Made
- Added **M5.5** (*True App-Closed Background Mode + In-App Master Toggle*) under **Module 5** in `docs/IDEAS_AND_ROADMAP.md`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Roadmap Placement & Architecture Note** | Module 5 (`M5.5`) — Service-owned `WearablesManager` / `AudioController` / `BridgeClient` | Leaving ownership in `IrisViewModel` | Currently `IrisViewModel.onCleared()` tears down audio, WebSocket, and DAT when the Activity is closed/swiped; moving ownership into `IrisForegroundService` (`START_STICKY`) with an in-app master toggle + notification Stop action enables headless operation while preserving 1-tap return to stock glasses behavior. |

---

## Log Entry #11 — Module 1 Complete (Verified on Samsung S26 Ultra + Ray-Ban Meta Gen 2)
**Date:** 2026-12-14  
**Trigger:** User verified live text, voice, Wi-Fi server bridge (`Server (home)`), and `Glasses Connected` on Samsung Galaxy S26 Ultra (`SM_S948W`).

### Changes Made
- Marked **M1.9** complete (`[x]`) in `docs/IDEAS_AND_ROADMAP.md`, completing all of **Module 1 — Core Glasses & Voice Bridge (MVP)**.

### Active Module 1 Specs
- **Primary AI Model:** `gemini-3.5-flash-lite` (fallback: `gemini-3.1-flash-lite`, `maxOutputTokens: 256`)
- **Meta SDK:** Wearables Device Access Toolkit (`com.meta.wearable:mwdat-core`, `mwdat-camera`, `mwdat-mockdevice`) `1.1.1`
- **Android Target:** `minSdk 31` / `compileSdk 36` / `targetSdk 36`, Kotlin `2.2.21`, AGP `8.11.1`, Jetpack Compose BOM `2026.05.01`
- **Verified Hardware:** Samsung Galaxy S26 Ultra (`SM_S948W`) + Ray-Ban Meta Gen 2

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Non-Destructive Coexistence** | On-demand DAT sessions (20s camera idle sleep) + toggleable Pocket Mode | Permanent background camera/BT lock | Stopping Pocket Mode or closing Iris immediately restores 100% stock Meta Ray-Ban behavior (normal photo/video button, `"Hey Meta"`, music, calls) with zero permanent firmware changes. |

---

## Log Entry #10 — Pure OLED Dark UI & Auto-Connect on App Launch
**Date:** 2026-12-14  
**Trigger:** User requested a darker OLED-friendly UI (less grey), direct/automatic server connection on launch, and push of the DAT re-init fix (blocked earlier because S26 Ultra USB `adb` showed `offline`).

### Changes Made
- Updated `android/app/src/main/java/com/ramprakash/iris/ui/IrisViewModel.kt` to automatically call `connectServer()` on startup when a Home or Away host is already saved.
- Updated `android/app/src/main/java/com/ramprakash/iris/ui/IrisScreen.kt`:
  - Switched theme to pure OLED black (`#000000`) background, deep obsidian cards (`#080B10`), and subtle `1.dp` (`#181E29`) borders.
  - Added horizontal scrolling to the Listen Mode `FilterChip` row and replaced deprecated `Icons.Default.Send` with `Icons.AutoMirrored.Filled.Send`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Color Palette** | Pure `#000000` OLED black + `#080B10` cards | Slate grey `#0D1117` / `#161B22` | Looks sleeker on Samsung S26 Ultra's AMOLED display and saves OLED power when the screen is on. |
| **Server Auto-Connect** | Auto-connect in `IrisViewModel.init` when host is saved | Manual connect click every launch | Enables true "direct connect" hands-free workflow upon opening Iris. |

---

## Log Entry #9 — Wi-Fi Bridge Verified, Push-Every-Prompt Rule & DAT Re-Init Fix
**Date:** 2026-12-14  
**Trigger:** User confirmed `Server (home)` turned green over Wi-Fi after firewall/IP setup, updated Git rule so every prompt's minor commit is also pushed to `origin`, and reported `DAT init failed: Wearables has already initialised` + `Glasses disconnected` on phone.

### Changes Made
- **Wi-Fi Resolution Documented:** Wi-Fi `Socket closed` occurred because Windows switched to `10.0.0.106` on a `Public` network profile without an inbound TCP `8765` firewall rule; opening TCP `8765` (and using `10.0.0.106`) resolved it and turned `Server (home)` green.
- Updated `AGENTS.md` and `.agents/rules/workflow-governance.md` so **per-prompt minor commits are pushed to `origin`** as well as per-module major commits.
- Updated `android/app/src/main/java/com/ramprakash/iris/wearables/WearablesManager.kt`:
  - Added process-level `sdkInitializedInProcess` flag and `monitoringStarted` guard.
  - Handled `"already initiali..."` from `Wearables.initialize()` as initialized so `startMonitoring()` always attaches even if `MainActivity`/`IrisViewModel` is recreated.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **DAT Re-Initialization Guard** | Track `sdkInitializedInProcess` + treat `"already initiali"` as initialized | Moving `Wearables.initialize()` into `Application.onCreate()` | `Wearables` is a process-wide singleton while `MainActivity.onStart()` re-triggers permission callbacks on resume/recreation; treating already-initialized as success preserves the Android 12+ permission-first flow without blocking `startMonitoring()`. |
| **Git Push Cadence** | Push every per-prompt minor commit + major module commits | Local-only minor commits | Keeps remote `RamprakashRP/Iris` continuously backed up and synchronized with every prompt. |

---

## Log Entry #8 — Filter Link-Local IPs & Label Network Interfaces in Bridge Banner
**Date:** 2026-12-14  
**Trigger:** User hit `Socket closed` over Wi-Fi; diagnostics showed Windows Wi-Fi IP changed to `10.0.0.106` on a `Public` network profile without an inbound firewall rule for TCP `8765`, while link-local `169.254.*` interfaces cluttered discovery.

### Changes Made
- Updated `bridge-server/server.mjs` (`getLanIps`) to exclude `169.254.*` APIPA addresses and display interface names alongside active IPv4 addresses.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **LAN IP Display** | Label active non-APIPA IPv4 interfaces (`Wi-Fi: 10.0.0.106`) | Printing raw unlabelled IPs | Makes it immediately obvious which Wi-Fi IP to enter on the S26 Ultra if Windows switches networks or has VPN/virtual adapters. |

---

## Log Entry #7 — Fix Startup Crash (`WearablesException` on `AutoDeviceSelector`)
**Date:** 2026-12-14  
**Trigger:** App crashed immediately on launch on Samsung S26 Ultra (`com.meta.wearable.dat.core.types.WearablesException` in `WearablesManager.<init>`).

### Changes Made
- Updated `android/app/src/main/java/com/ramprakash/iris/wearables/WearablesManager.kt`:
  - Changed `deviceSelector` from eager `AutoDeviceSelector()` to `by lazy { AutoDeviceSelector() }`.
  - Updated `ensureInitialized()` to return `Boolean` and guarded all `Wearables` entry points (`startRegistration`, `startUnregistration`, `toggleMockGlasses`, `captureSnapshotJpeg`).

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **DAT Selector Initialization** | `by lazy { AutoDeviceSelector() }` + `ensureInitialized()` guard | Calling `Wearables.initialize()` in `Application.onCreate()` | `AutoDeviceSelector()` internally queries `Wearables.getInstance()`, which throws `WearablesException` if constructed before `Wearables.initialize()`. Keeping initialization after runtime `BLUETOOTH_CONNECT` permission grant while making `deviceSelector` lazy matches Meta's `CameraAccess` sample and prevents Android 12+ permission/startup crashes. |

---

## Log Entry #6 — Per-Prompt Minor Commits & Per-Module Major Push Rule
**Date:** 2026-12-14  
**Trigger:** User connected Samsung S26 Ultra (`R3GL70LYTVM`, currently `unauthorized` awaiting USB debugging prompt approval) and requested an agent governance rule for Git commits and pushes.

### Changes Made
- Updated `AGENTS.md` and `.agents/rules/workflow-governance.md` to enforce:
  - A **minor commit** on every prompt summarizing what changed.
  - A **major commit + `git push`** whenever a full module is completed, recording the active model/SDK specs.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Commit Cadence** | Minor local commit per prompt + Major commit & push per completed module (with model specs) | Ad-hoc commits or pushing half-finished prompts | Keeps granular undo/audit history locally for every prompt while ensuring GitHub `origin/main` receives clean, verified module milestones with exact model/SDK specs. |

---

## Log Entry #5 — Live Gemini API Key Verification & Model Upgrade (`gemini-3.5-flash-lite`)
**Date:** 2026-12-14  
**Trigger:** User provided Gemini API key (`AQ.*` format); live verification showed `gemini-2.5-flash` returned HTTP 404 for new keys with Google recommending `gemini-3.5-flash-lite`.

### Changes Made
- Created local `bridge-server/.env` (git-ignored, verified via `git check-ignore`).
- Updated `bridge-server/server.mjs` and `bridge-server/.env.example`:
  - Switched default `GEMINI_MODEL` from `gemini-2.5-flash` to `gemini-3.5-flash-lite`.
  - Moved API key from URL query string (`?key=...`) to the `x-goog-api-key` HTTP header.
  - Filtered out `thought` response parts (`!p.thought`) so internal reasoning tokens are never spoken aloud.
  - Added `generationConfig.maxOutputTokens: 256` to bound spoken reply latency and token cost.
  - Added automatic fallback to `GEMINI_FALLBACK_MODEL` (`gemini-3.1-flash-lite`) on HTTP 429/503 with clean human-readable error formatting.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Default Gemini Model** | `gemini-3.5-flash-lite` | `gemini-2.5-flash` (404 for new keys) / `gemini-3.5-flash` / `gemini-4-hydrogen` | `gemini-2.5-flash` is unavailable to new API keys; `gemini-3.5-flash-lite` returned `200 OK` in live testing and minimizes inference cost and latency for voice queries. |
| **API Key Transport** | `x-goog-api-key` header | `?key=` URL query parameter | Prevents the API key from appearing in URL logs while cleanly supporting `AQ.*` auth keys on `generativelanguage.googleapis.com`. |
| **Output Token Cap** | `maxOutputTokens: 256` | Unbounded output | Keeps glasses TTS replies crisp and cuts output token spend early. |

---

## Log Entry #4 — Governance, `.agents` Rules, Premium Repo Docs & Cost Strategy
**Date:** 2026-12-14  
**Trigger:** User requested persistent decision logging, modular idea tracking, `.agents` rules/skills, GitHub repo setup (`RamprakashRP/Iris`), and Gemini API cost optimization.

### Changes Made
- Created `docs/DECISIONS_AND_CHANGELOG.md` (this file) to record every prompt update and architectural decision.
- Created `docs/IDEAS_AND_ROADMAP.md` to capture all feature ideas grouped into discrete modules (`Module 1`–`Module 6`).
- Created workspace customization structure:
  - `AGENTS.md` (always-on root workspace governance)
  - `.agents/rules/` (`workflow-governance.md`, `documentation-standards.md`, `android-dat-standards.md`)
  - `.agents/skills/` (`build-and-deploy-iris/SKILL.md`, `log-decision-or-idea/SKILL.md`)
  - `.agents/mcp_config.json` (Meta Wearables DAT public docs MCP reference)
- Added premium repository files: `.gitattributes`, `LICENSE` (MIT), `CONTRIBUTING.md`, `docs/ARCHITECTURE.md`, and upgraded `README.md`.
- Initialized Git repository and connected `origin` to `https://github.com/RamprakashRP/Iris.git`.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Agent Governance** | `.agents/` rules + skills + root `AGENTS.md` | Single monolithic prompt file | Antigravity discovers `AGENTS.md` + `.agents/rules/` automatically while keeping skills (`SKILL.md`) progressively disclosed on demand to save context tokens. |
| **Execution Cadence** | Module-by-module gated workflow | Implementing all backlog ideas at once | Prevents scope creep, keeps each APK/server increment testable on real hardware, and gives the user explicit control over priorities. |
| **Gemini API Key Strategy** | Google AI Studio API Key (Free Tier initially) | Using consumer Gemini app quota (not possible) / immediate paid billing | Consumer Google One AI subscriptions and Google AI Studio API keys have separate quotas. Starting on the Free Tier + designing **Module 3 (Inference Cost Reduction)** keeps costs minimal from day one. |

---

## Log Entry #3 — Project 1 ("Iris") Scaffold & Verification on Windows
**Date:** 2026-12-14  
**Trigger:** User confirmed Meta Developer verification, selected project name **Iris**, confirmed Samsung S26 Ultra + Gemini focus, and approved installing CLI build tools.

### Changes Made
- Installed Windows build toolchain: **Microsoft OpenJDK 17**, **Android Platform-Tools (`adb`)**, **Google Android CLI (`android`)**, Android SDK platforms `35` & `36`, and build-tools `35.0.1` / `36.1.0`.
- Scaffolded `android/` (`com.ramprakash.iris`):
  - `WearablesManager.kt` — Meta DAT `1.1.1` session/camera lifecycle, `MockDeviceKit` support, EXIF orientation fix, JPEG compression, and 20-second idle camera shutdown.
  - `IrisAudioController.kt` — Bluetooth SCO/HFP routing, `SpeechRecognizer` (Push-to-Talk, Wake Word `"Hey Iris"`, Always Listen), chimes, and `TextToSpeech` with interrupt.
  - `IrisForegroundService.kt` — `connectedDevice|microphone` foreground service with partial wake lock for Samsung One UI pocket mode.
  - `IrisBridgeClient.kt` — OkHttp WebSocket client with Home LAN + Away Tailscale host fallback and auto-reconnect.
  - `IrisViewModel.kt`, `IrisScreen.kt`, `MainActivity.kt` — Jetpack Compose Material 3 dark UI + runtime/wearable permission handling.
- Scaffolded `bridge-server/`:
  - Node.js WebSocket + HTTP `/health` server (`server.mjs`) calling Gemini (`gemini-2.5-flash` by default) with inline JPEG support and auto-generated bearer token (`.bridge-token`).
- Verified `node --check bridge-server/server.mjs` (exit `0`) and `./gradlew.bat assembleDebug --no-daemon` (`BUILD SUCCESSFUL`, producing `app-debug.apk`).

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Android Build Environment** | JDK 17 + Google Android CLI + Gradle CLI | Full Android Studio IDE | Saves multi-GB IDE overhead; lets the AI agent edit Kotlin, compile APKs, and push via `adb` directly from PowerShell. |
| **Meta DAT SDK Version** | `com.meta.wearable:mwdat-*` `1.1.1` via Maven Central | Pre-1.0 SDK / GitHub Packages | Current official Meta release; Maven Central distribution requires no GitHub PAT. |
| **Camera Stream Mode** | `compressVideo = true`, on-demand `capturePhoto()` + 20s idle sleep | Raw stream (`compressVideo = false`) or always-on streaming | Meta's DAT SDK pauses raw streams when the app leaves the foreground, whereas compressed streams stay alive with the phone locked; auto-sleep after 20s preserves Ray-Ban Gen 2 battery. |
| **Voice Input / Output (v1)** | Android `SpeechRecognizer` + Android `TextToSpeech` | Cloud STT (Whisper/Deepgram) + Cloud TTS (ElevenLabs) | Zero API cost, instant local latency, works immediately; LLM (Gemini) tolerates minor STT errors while architecture keeps cloud audio / Gemini Live swappable later. |
| **Test Backend** | Lightweight Node.js + Gemini REST test bridge (`bridge-server/`) | Porting `visionclaude`'s Mac-only Bun/Claude Code channel | Node.js was already installed on Windows; keeps Project 1 decoupled so `ws://<host>:8765/ws` can point straight to Project 2 later. |
| **Initial Gemini Model** | `gemini-2.5-flash` | Pro / reasoning models | Lowest latency and free-tier friendly for conversational voice + single-frame vision queries. |

---

## Log Entry #2 — Platform Pivot to Windows + Samsung (Android)
**Date:** 2026-12-14  
**Trigger:** User clarified they use Windows + Samsung (no Mac/iPhone).

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **Mobile Platform** | Native Kotlin Android App (`meta-wearables-dat-android`) | `nathanbolda/visionclaude-glasses` or `mrdulasolutions/visionclaude` (`ios/`) | Both `visionclaude` repos have iOS/Xcode-only mobile apps. Native Android avoids Mac/Xcode dependency and eliminates Apple's 7-day free-account app expiration. |
| **Reference Reuse** | Use `meta-wearables-dat-android` (`CameraAccess`, `BirdSpotter`) + Gateway protocol concepts only | Forking `mrdulasolutions/visionclaude` directly | `mrdulasolutions/visionclaude` targets pre-1.0 iOS SDK and had known server security issues; building clean Kotlin + Node.js is safer and tailored to Samsung One UI. |

---

## Log Entry #1 — Two-Project Architecture Split
**Date:** 2026-12-14  
**Trigger:** User wanted a full Personal AI Assistant that knows everything about them and executes tasks, connected to Ray-Ban Meta Gen 2 glasses.

### Decisions & Rationale
| Decision | Chosen Option | Alternatives Considered | Why |
|---|---|---|---|
| **System Architecture** | **2 Separate Projects:** Project 1 (**Iris** — Hardware I/O Bridge) + Project 2 (**Personal AI Agent** — Brain, Memory & Tools) | Monolithic glasses+agent repo | Decouples wearable sensors/Bluetooth from long-term memory, tools, and security gates. Allows Project 2 to serve PC, phone chat, Telegram, and scheduled automations—not just glasses—and keeps hardware/LLM layers swappable. |
| **Meta Developer Verification** | Verified Developer Center org + linked Meta AI account | Unverified `MetaAppID = 0` Developer Mode | Starting December 9, 2026, Meta requires verified developer accounts and linked member accounts before Developer Mode unlocks in the Meta AI app. |
