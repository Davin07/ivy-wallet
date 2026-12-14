#!/usr/bin/env bash
# Builds the signed release APK and proves the capture plumbing is inside it.
# Runs the Gradle build (Android SDK required); used by the capture-fix gate.
set -euo pipefail
cd "$(dirname "$0")/.."

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/data/home/ivy-build-davin/android-sdk}}"
export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"

if [ ! -f keystore.properties ]; then
    echo "keystore.properties is missing: the release build would be unsigned" >&2
    exit 1
fi

./gradlew :app:assembleRelease --console=plain -q

APK=app/build/outputs/apk/release/app-release.apk
[ -f "$APK" ] || { echo "release APK not produced" >&2; exit 1; }

BUILD_TOOLS=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
AAPT="$BUILD_TOOLS/aapt"
APKSIGNER="$BUILD_TOOLS/apksigner"

"$AAPT" dump permissions "$APK" | grep "android.permission.RECEIVE_SMS" > /dev/null \
    || { echo "RECEIVE_SMS missing from the manifest" >&2; exit 1; }

"$AAPT" dump xmltree "$APK" AndroidManifest.xml \
    | grep "com.ivy.capture.engine.SmsReceiver" > /dev/null \
    || { echo "SmsReceiver missing from the manifest" >&2; exit 1; }

"$APKSIGNER" verify --print-certs "$APK" | grep "CN=Ivy Plus" > /dev/null \
    || { echo "APK is not signed with the Ivy Plus key" >&2; exit 1; }

du -h "$APK"
echo "APK_OK"
