# Huawei P40 Compatibility & Build Guide

`apps/stage-pocket` is the Capacitor mobile app for AIRI and is compatible with the **Huawei P40** (EMUI 10.1+ / HarmonyOS, Android 10 / API 29, Kirin 990 5G, Mali-G76 MP16).

## Why it works on Huawei P40
- **No Google Mobile Services (GMS) required**: `google-services.json` is optional and only applied if present.
- **API 26+ support**: `minSdkVersion` is `26` (Android 8.0), which covers EMUI 10.1+ and HarmonyOS.
- **Direct APK distribution**: `capacitor.config.ts` is configured with `releaseType: 'APK'` and `signingType: 'apksigner'`, so the APK can be sideloaded without Google Play.
- **Hardware-accelerated rendering & audio**:
  - `AndroidManifest.xml` enables `android:hardwareAccelerated="true"`, `android:largeHeap="true"`, and `ACCESS_NETWORK_STATE`.
  - `MainActivity.kt` configures the WebView with `LAYER_TYPE_HARDWARE`, `domStorageEnabled = true`, `databaseEnabled = true`, `mediaPlaybackRequiresUserGesture = false`, and `LOAD_DEFAULT` caching for smooth Live2D/Three.js/WebGL and TTS playback.
  - `app/build.gradle.kts` includes `arm64-v8a` (native for Kirin 990 5G) and `armeabi-v7a`.

## Building the APK
Requires Node.js 22+, `pnpm`, Java 21, and the Android SDK (API 36).

```bash
# 1. Install workspace dependencies
pnpm install

# 2. Build the web bundle for stage-pocket
pnpm -F @proj-airi/stage-pocket build

# 3. Sync web assets into the Android project
cd apps/stage-pocket
npx cap sync android

# 4. Build the debug or release APK
cd android
./gradlew assembleDebug
# Or for a signed release APK:
# ./gradlew assembleRelease
```

The APK will be generated under:
- Debug: `apps/stage-pocket/android/app/build/outputs/apk/debug/app-debug.apk`
- Release: `apps/stage-pocket/android/app/build/outputs/apk/release/app-release.apk`

## Installing & Running Well on Huawei P40
1. Transfer the APK to the device and install it (allow installs from your file manager/browser if prompted).
2. On EMUI/HarmonyOS, keep the WebView updated via Huawei AppGallery (**Huawei System WebView**) for best WebGL/WASM performance.
3. For uninterrupted background voice/WebSocket connections:
   - Go to **Settings > Battery > App launch** → find **AIRI** → toggle off **Manage automatically** and enable **Auto-launch**, **Secondary launch**, and **Run in background**.
