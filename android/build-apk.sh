#!/bin/sh
# Builds irremote.apk without Gradle/Android Studio, straight from the SDK
# command-line tools. Mirrors the yama-remo build flow, but uses d8 (modern
# build-tools dropped dx) and targets Android 9 (API 28).
#
# Needs an Android SDK with: platforms/android-28 and a build-tools/<ver>
# (34.0.0 tested). Point to it with ANDROID_SDK_ROOT or ANDROID_HOME, e.g.
#   ANDROID_SDK_ROOT=$HOME/android-sdk android/build-apk.sh
set -e
cd "$(dirname "$0")"

SDK=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/android-sdk}}
[ -d "$SDK" ] || { echo "Android SDK not found at $SDK (set ANDROID_SDK_ROOT)"; exit 1; }
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
PLATFORM="$SDK/platforms/android-28/android.jar"
[ -f "$PLATFORM" ] || { echo "Missing $PLATFORM (install platforms;android-28)"; exit 1; }

AAPT="$BT/aapt"
D8="$BT/d8"
ZIPALIGN="$BT/zipalign"
APKSIGNER="$BT/apksigner"

# Minimum API from the manifest (keeps d8 desugaring + signing scheme in step so
# the APK installs on old devices, e.g. budget Android projectors).
MIN_SDK=$(sed -n 's/.*android:minSdkVersion="\([0-9]*\)".*/\1/p' AndroidManifest.xml)
[ -n "$MIN_SDK" ] || MIN_SDK=28

OUT=build
rm -rf "$OUT" && mkdir -p "$OUT/gen" "$OUT/obj" "$OUT/dex"

# 1. Resources -> R.java
"$AAPT" package -f -m -J "$OUT/gen" -M AndroidManifest.xml -S res -I "$PLATFORM"

# 2. Compile Java (app sources + generated R) against the API 28 platform
javac -nowarn -Xlint:-options -source 8 -target 8 -encoding UTF-8 \
      -bootclasspath "$PLATFORM" -d "$OUT/obj" \
      $(find src "$OUT/gen" -name '*.java')

# 3. Dex with d8
"$D8" --release --min-api "$MIN_SDK" --lib "$PLATFORM" \
      --output "$OUT/dex" $(find "$OUT/obj" -name '*.class')

# 4. Package unsigned APK (resources + manifest), then add classes.dex
"$AAPT" package -f -M AndroidManifest.xml -S res -I "$PLATFORM" -F "$OUT/unsigned.apk"
(cd "$OUT/dex" && "$AAPT" add "../unsigned.apk" classes.dex >/dev/null)

# 5. Align
"$ZIPALIGN" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

# 6. Sign. Debug key kept in the repo on purpose so every build updates the
#    installed app in place (Android rejects updates signed with another key).
if [ ! -f debug.keystore ]; then
    keytool -genkeypair -keystore debug.keystore -storepass android \
        -keypass android -alias irremote -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=irremote debug" >/dev/null 2>&1
fi
"$APKSIGNER" sign --ks debug.keystore --ks-pass pass:android --ks-key-alias irremote \
    --min-sdk-version "$MIN_SDK" --out irremote.apk "$OUT/aligned.apk"
"$APKSIGNER" verify --min-sdk-version "$MIN_SDK" irremote.apk

# 7. Keep a per-version copy (used later by the self-updater / version.json)
VN=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)
mkdir -p releases
cp irremote.apk "releases/irremote-$VN.apk"
echo "Built irremote.apk (v$VN)"
ls -l irremote.apk
