# IR Remote (Android) — `com.umilan.irremote`

A native Android universal-remote app for a **Galaxy Note 3 running LineageOS
(Android 9 / API 28)**, using the phone's built-in IR blaster via
`ConsumerIrManager`. Built Gradle-free, straight from the SDK command-line
tools (same spirit as the `yama-remo` kiosk app).

## Status

| Version | What it does |
|---|---|
| **1.0** | **IR self-test** — reports `hasIrEmitter()` + carrier ranges and fires test IR so you can confirm the LineageOS build can actually drive the emitter. |
| _planned_ | Universal-remote UI (code database + manual/Pronto entry), then jsDelivr self-update (`version.json` + `Updater`) like yama-remo, so new versions install over the air — no SD-card shuffling. |

> **Why a self-test first?** On LineageOS, Samsung IR often breaks because the
> ROM ships without the Samsung IR HAL. If `hasIrEmitter()` is `false`, no app
> can transmit — a ROM/driver issue, not a code issue. v1.0 confirms the LED
> fires before we build the full remote.

## Seeing the (invisible) IR

IR is ~940 nm, invisible to the eye. **Point another phone's camera at the top
edge of the Note 3 while sending** — a working emitter flashes purple/white on
that camera. (Front cameras see it best.) The "Samsung TV POWER" button may
also toggle a nearby Samsung TV.

## Build

Requires an Android SDK with `platforms/android-28` and `build-tools` (35.0.0
tested — needed so R8/d8 handles classes compiled by JDK 21). JDK 17+ present.

```bash
export ANDROID_SDK_ROOT=$HOME/android-sdk   # wherever your SDK lives
android/build-apk.sh
# -> android/irremote.apk  (also copied to android/releases/irremote-<ver>.apk)
```

## Install on the Note 3

The debug keystore (`android/debug.keystore`) is committed on purpose so every
build updates the installed app in place (Android rejects updates signed with a
different key).

- **adb:** `adb install -r android/irremote.apk`
- **Sideload:** copy the APK to the phone and open it (enable "install unknown
  apps" for your file manager). The self-updater (planned) will remove the need
  to copy files manually.

min SDK 28 (Android 9) · target SDK 28 · no external dependencies · package `com.umilan.irremote`.
