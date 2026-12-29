# Working rules for this repo

## Android IR Remote app (`android/`)

A native Android universal-remote app for a Galaxy Note 3 on LineageOS
(Android 9 / API 28), package `com.umilan.irremote`. Built Gradle-free from the
SDK command-line tools, in the spirit of `umilan/yama-remo`.

### Build
`android/build-apk.sh` compiles with `javac`, dexes with `d8`, packages with
`aapt`, aligns and signs with the repo's committed `android/debug.keystore`.
Requires `ANDROID_SDK_ROOT` with `platforms/android-28` and `build-tools`
(**35.0.0+** — older R8 in 34.0.0 crashes on anonymous classes compiled by
JDK 21). Output: `android/irremote.apk`, copied to
`android/releases/irremote-<versionName>.apk`.

### Versioning
Every feature or fix ships as a new version:
1. Bump `android/AndroidManifest.xml`:
   - `android:versionCode` +1 (a self-updater only offers a higher versionCode).
   - `android:versionName`: feature → minor (1.0 → 1.1); fix → patch (1.1 → 1.1.1).
2. Run `android/build-apk.sh`, then commit the sources, `android/irremote.apk`
   and the new `android/releases/irremote-<versionName>.apk`.

### Self-update (planned, mirror yama-remo)
To be added once IR firing is validated on the device: a committed
`android/version.json` pointing at the per-version APK by commit id on jsDelivr,
plus an `Updater` that checks it and opens the system installer. Adapt for
Android 9: use `HttpsURLConnection` (no Android-4.x TLS shims needed), a
`FileProvider` + `REQUEST_INSTALL_PACKAGES` for the install intent (`file://`
URIs are forbidden on API 24+).

### Signing
`android/debug.keystore` is committed on purpose so every build can update the
installed app in place. Do not regenerate it.
