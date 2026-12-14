---
description: Standards for Meta Wearables DAT Android 1.1.1 integration, Samsung One UI reliability, and Kotlin/Node code quality.
---

# Android & Meta DAT Standards

1. **Meta Wearables DAT SDK (`1.1.1`):**
   - Never invoke `Wearables` APIs before `Wearables.initialize(context)` succeeds (and on Android 12+, after `BLUETOOTH_CONNECT` is granted).
   - Wait for `DeviceSessionState.STARTED` before calling `session.addCamera(...)`.
   - Keep `StreamConfiguration(compressVideo = true)` for background/pocket compatibility (Meta's DAT SDK pauses raw streams when backgrounded).
   - Use `.onSuccess { ... }.onFailure { error, _ -> ... }` instead of non-local returns inside `DatResult.fold` lambdas, and never call `getOrThrow()` on user-facing paths.

2. **Samsung S26 Ultra / Android Audio & Background:**
   - Keep `IrisForegroundService` typed as `connectedDevice|microphone` and honor the `startForeground()`-before-`stopSelf()` contract.
   - Keep Bluetooth SCO/HFP mic routing (`MODE_IN_COMMUNICATION`) separated from A2DP/TTS media playback so audio quality and camera streams do not collide.

3. **Build & Verification:**
   - Build APK with `.\gradlew.bat assembleDebug --no-daemon` using OpenJDK 17 and `ANDROID_HOME` configured.
   - Verify Node bridge changes with `node --check bridge-server/server.mjs`.
