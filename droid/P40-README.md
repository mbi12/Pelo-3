# Droid for the Huawei P40

This is the upstream Droid source (from `droid-main.zip` in Google Drive,
file id `1JHcSPNYyVV8F3yevNftd6QNGQRYJqEBu`) ported to run on a **Huawei P40**.

The P40 is a Kirin 990 phone: **arm64-v8a**, **Android 11 / EMUI 11 (API 30)** at
most, no Google Play Services. Upstream Droid requires **Android 14+ (API 34)**,
so the upstream APK refuses to install on it. This port does not change what
Droid does — it lowers the floor and guards the newer APIs.

## What changed (and only this)

| Area | Change |
| --- | --- |
| `app/build.gradle.kts` | New `p40` product flavor: `minSdk 29` (Android 10 — the floor for the `dataSync` foreground-service type), `targetSdk 30`, `versionName 0.11-p40`, `applicationIdSuffix .p40` (so it cannot clobber a modern install). The `modern` flavor keeps the upstream `minSdk 34 / targetSdk 37` configuration untouched. |
| `app/src/p40/AndroidManifest.xml` | Flavor overlay: foreground services use `dataSync` (valid since API 29) instead of the Android 14+ `specialUse` type; `dataExtractionRules` (API 31+) is dropped. |
| `AgentService.kt` / `PairingService.kt` | `foregroundServiceType()` helper picks `dataSync` on pre-Android 14 / every P40 build, `specialUse` otherwise. |
| `DroidApp.kt`, `AssistService.kt`, `MainActivity.kt`, `PageView.kt` | API 33+ typed `getParcelable*` / `getParcelableArrayList` / `ResolveInfoFlags` / 3-argument `registerReceiver` calls guarded with the pre-Android 13 untyped equivalents (the typed overloads do not exist on Android 11 and would crash with `NoSuchMethodError`). |
| `Later.kt` | `canScheduleExactAlarms` / `setExactAndAllowWhileIdle` (API 31+) guarded; on Android 11 exact alarms are unrestricted. |
| `MainActivity.kt`, `SetupScreen.kt` | `POST_NOTIFICATIONS` is only requested on Android 13+; on Android 11 it is an install-time permission. |
| `app/src/main/cpp/Application.mk` | `APP_PLATFORM android-34` → `android-29`, so `libturn.so` loads on Android 11. |
| `scripts/` | `build-p40.sh` / `install-p40.sh` build and sideload the arm64-v8a P40 APK. |

No Play Services / Firebase dependency exists in the source (checked), so the
P40's lack of Google Mobile Services does not block this build.

## Before you install — read this

1. **Update the phone to EMUI 11 (Android 11) first.** EMUI 10 / Android 10
   has no Wireless debugging, which is how Droid starts its helper without
   root. On Android 11 the pairing flow in Setup works as upstream describes.
   (The root path still works; the APK itself needs API 30 either way.)
2. **Install the arm64-v8a APK only.** The Kirin 990 is `arm64-v8a`; the
   `x86_64` split is for emulators and will not run on the phone.
3. **No Google Play Store involved.** Sideload the APK (allow "install unknown
   apps" for your browser/file manager), or `adb install` with
   `scripts/install-p40.sh`. This is a debug build unless you sign a release
   with your own `keystore.properties`, as upstream does.
4. **Storage:** upstream needs about 350 MB for the app and about 600 MB more
   for voice models (downloaded on Wi-Fi). The P40's 256 GB is fine.
5. Long-press-power assistant (`AssistService`) may not be routed to by EMUI;
   the in-app chat and Setup entry points work regardless.

## Building

Needs JDK 17 and the Android SDK (NDK `30.0.16248370`, platform
`android-37` — the `compileSdk` is unchanged, only `minSdk`/`targetSdk`
move). From this directory:

```sh
scripts/build-p40.sh            # debug APK
scripts/install-p40.sh          # adb install the newest arm64-v8a build
```

Output: `app/build/outputs/apk/p40/debug/app-p40-arm64-v8a-debug.apk`
(`.../release/...` for a signed release).

## Verification status

- Python setup-script tests: `python3 -m unittest discover -s app/src/test/python -v`
  (all pass; the Android/JVM unit tests need the SDK).
- Source audit: every API 31+ call site in `app/src/main/java` is now behind
  an `SDK_INT` guard or uses a compile-time constant. A second pass fixed a
  real P40-only bug the first pass introduced (an empty permission request
  when both guarded permissions are absent) and moved the deprecation
  suppressions to function level.
- **Built and tested (compile + unit tests), not yet run on a device:**
  GitHub Actions run `51153971833` (`Build P40 APK`) reported
  `BUILD SUCCESSFUL` with `testP40DebugUnitTest` passing and `lintP40Debug`
  run; the resulting arm64-v8a APK was uploaded to Google Drive as
  `droid-p40-arm64-v8a-debug-fixed.apk` (67,118,756 bytes,
  anyone-with-the-link). The build itself failed loudly if a bundled
  library required more than API 30. The APK was verified byte-for-byte
  off-device: valid zip/dex checksums, `resources.arsc` parses, binary
  manifest is `com.adetkov.droid.p40` with minSdk/targetSdk 30, both
  foreground services declare `dataSync` only (no API-34 `specialUse`
  bit — an earlier build leaked it via manifest OR-merging), v1
  `MANIFEST.MF` digests and the v2 chunked content digest both verify.
  "Runs flawlessly" is still **not** guaranteed — only that the install
  blockers and the known API 31+ crashes are addressed, and that it
  compiles and passes its unit tests. Install it, run through Setup
  (Developer options → Wireless debugging), and try a task before relying
  on it. Expect EMUI-specific quirks the upstream authors never tested on
  a P40 — e.g. the hidden display runs as the shell user through hidden
  APIs, and EMUI may not route the long-press-power assistant to Droid
  (the in-app entry points work regardless).
