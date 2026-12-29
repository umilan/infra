#!/bin/sh
# Publishes a new Android version in two commits on main (mirrors yama-remo):
#   1. sources + APK (version.json still announces the previous version)
#   2. version.json pointing at the APK by this commit's id on jsDelivr
# A jsDelivr URL with a commit id never goes stale, unlike @main (cached hours).
# Usage: ANDROID_SDK_ROOT=... android/release.sh "commit message"
# (after bumping versionCode/versionName in AndroidManifest.xml)
set -e
cd "$(dirname "$0")/.."
MSG=${1:?commit message}
TRAILER="Co-Authored-By: Claude Opus 4.8 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01RXigPvjCjt7e7DAdFEMPhU"

android/build-apk.sh >/dev/null
VN=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' android/AndroidManifest.xml)
VC=$(sed -n 's/.*android:versionCode="\([0-9]*\)".*/\1/p' android/AndroidManifest.xml)

# keep only the newest KEEP release APKs in the tree; older stay reachable via git history
KEEP=10
ls android/releases/irremote-*.apk | sed 's/.*irremote-\(.*\)\.apk/\1/' | sort -t. -k1,1n -k2,2n -k3,3n \
    | head -n -$KEEP | while read v; do git rm -q --cached "android/releases/irremote-$v.apk" 2>/dev/null || true; rm -f "android/releases/irremote-$v.apk"; done

git add -A android CLAUDE.md
git reset -q android/version.json 2>/dev/null || true   # announce only after the APK commit exists
git commit -q -m "$MSG

$TRAILER"
SHA=$(git rev-parse HEAD)
printf '{"versionCode": %s, "versionName": "%s", "apk": "https://cdn.jsdelivr.net/gh/umilan/infra@%s/android/releases/irremote-%s.apk"}\n' \
    "$VC" "$VN" "$SHA" "$VN" > android/version.json
git add android/version.json
git commit -q -m "Announce Android v$VN

$TRAILER"
git push -q origin main
echo "Released v$VN (code $VC)"
cat android/version.json
