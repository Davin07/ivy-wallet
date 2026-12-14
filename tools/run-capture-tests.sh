#!/usr/bin/env bash
# Runs the capture unit tests and prints a success marker.
# Optional argument: a test class simple name inside com.ivy.capture.engine.
set -euo pipefail
cd "$(dirname "$0")/.."

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/data/home/ivy-build-davin/android-sdk}}"
export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"

CLASS="${1:-}"
if [ -n "$CLASS" ]; then
    ./gradlew :feature:capture:testDebugUnitTest \
        --tests "com.ivy.capture.engine.$CLASS" --console=plain
else
    ./gradlew :feature:capture:testDebugUnitTest --console=plain
fi

echo "CAPTURE_TESTS_OK"
