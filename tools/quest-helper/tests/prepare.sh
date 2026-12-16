#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
bt="$sdk/build-tools/36.0.0"
mkdir -p build
"$bt/aapt2" link -I "$sdk/platforms/android-35/android.jar" --manifest tests/AndroidManifest.xml -o build/fixture.apk
"$bt/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --ks-key-alias androiddebugkey build/fixture.apk
swiftc -module-cache-path build/cache -D HELPER_TEST mac/Bridge.swift tests/Smoke.swift -o build/test
swiftc -module-cache-path build/cache mac/Bridge.swift tests/Smoke.swift -o build/check
