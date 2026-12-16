---
name: build-and-deploy-iris
description: >-
  Use this skill when building the Iris Android APK on Windows, deploying it to the
  Samsung S26 Ultra over adb, inspecting device logs, or launching the Windows bridge server.
---

# Build and Deploy Iris

## Prerequisites Check

Ensure environment variables are loaded in PowerShell:
- `JAVA_HOME`: `C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot`
- `ANDROID_HOME`: `C:\Users\rampr\AppData\Local\Android\Sdk`

## 1. Build Debug APK

```powershell
$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot"
$env:ANDROID_HOME = "C:\Users\rampr\AppData\Local\Android\Sdk"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
cd android
.\gradlew.bat assembleDebug --no-daemon
```

Expected output: `android/app/build/outputs/apk/debug/app-debug.apk`.

## 2. Deploy to Samsung S26 Ultra via ADB

1. Confirm device is visible and authorized (`device`, not `unauthorized`):
   ```powershell
   adb devices
   ```
2. Install APK (target `--user 0` so Samsung Secure Folder / Dual Apps does not create a duplicate icon):
   ```powershell
   adb install -r --user 0 app\build\outputs\apk\debug\app-debug.apk
   ```
3. (Optional) Watch live Iris logs:
   ```powershell
   adb logcat -s WearablesManager IrisAudioController IrisBridgeClient IrisForegroundService
   ```

## 3. Start Bridge Server (Windows)

```powershell
cd bridge-server
node --check server.mjs
npm start
```

Verify health endpoint: `http://localhost:8765/health` returns `{"ok":true,...}`.
