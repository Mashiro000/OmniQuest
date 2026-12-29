#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
android="$sdk/platforms/android-35/android.jar"
mkdir -p build/verifier
work=$(mktemp -d build/verifier/dex.XXXXXX)
trap 'rm -rf "$work"' EXIT
javac --release 11 -encoding UTF-8 -cp "$android" -d "$work" verifier/*.java
"$sdk/build-tools/36.0.0/d8" --lib "$android" --min-api 29 --output "$work" "$work"/*.class
cp "$work/classes.dex" verifier/QuestVerifier.dex
