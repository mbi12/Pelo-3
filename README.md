# Pelo-3

Droid, ported to run on a **Huawei P40** (Android 11 / EMUI 11, API 30, arm64-v8a).

The source came from `droid-main.zip` in Google Drive (Drive file id
`1JHcSPNYyVV8F3yevNftd6QNGQRYJqEBu`) and lives in [`droid/`](droid/).
Upstream Droid requires Android 14+; the `p40` flavor in `droid/` lowers it to
Android 11 and guards every API 31+ call site.

See [`droid/P40-README.md`](droid/P40-README.md) for what changed, the
EMUI 11 prerequisite, and how to build and install:

```sh
cd droid
scripts/build-p40.sh   # needs JDK 17 + Android SDK
scripts/install-p40.sh # adb install the arm64-v8a APK
```
