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

XML_TREE="$("$AAPT" dump xmltree "$APK" AndroidManifest.xml)"
RECEIVER_BLOCK="$(printf '%s\n' "$XML_TREE" | awk '
    function flush() {
        if (in_receiver && matches) printf "%s", block
        in_receiver = 0
        matches = 0
        block = ""
    }
    /^      E: receiver/ {
        flush()
        in_receiver = 1
        block = $0 ORS
        if ($0 ~ /com\.ivy\.capture\.engine\.SmsReceiver/) matches = 1
        next
    }
    in_receiver && /^ {0,5}[EA]: / { flush(); next }
    in_receiver {
        block = block $0 ORS
        if ($0 ~ /com\.ivy\.capture\.engine\.SmsReceiver/) matches = 1
    }
    END { flush() }')"

[ -n "$RECEIVER_BLOCK" ] \
    || { echo "SmsReceiver missing from the manifest" >&2; exit 1; }

printf '%s\n' "$RECEIVER_BLOCK" | grep -q "android:exported.*0xffffffff" \
    || { echo "SmsReceiver is not exported; the telephony process cannot deliver SMS_RECEIVED" >&2; exit 1; }

printf '%s\n' "$RECEIVER_BLOCK" | grep -q "android:permission.*android.permission.BROADCAST_SMS" \
    || { echo "SmsReceiver is missing the BROADCAST_SMS permission guard" >&2; exit 1; }

printf '%s\n' "$RECEIVER_BLOCK" | grep -q "android.provider.Telephony.SMS_RECEIVED" \
    || { echo "SmsReceiver is missing the SMS_RECEIVED intent filter" >&2; exit 1; }

if printf '%s\n' "$RECEIVER_BLOCK" | grep -q "android:priority"; then
    echo "SmsReceiver declares a priority; an ordered SMS_RECEIVED broadcast would hold the default SMS app behind it" >&2
    exit 1
fi

"$APKSIGNER" verify --print-certs "$APK" | grep "CN=Ivy Plus" > /dev/null \
    || { echo "APK is not signed with the Ivy Plus key" >&2; exit 1; }

du -h "$APK"
echo "APK_OK"
