#!/usr/bin/env bash
set -euo pipefail
source_dir="$(cd "$(dirname "$0")" && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
javac --release 8 -cp "$sdk/platforms/android-36/android.jar" -d "$tmp" "$source_dir/Main.java"
"$sdk/build-tools/36.0.0/d8" --min-api 28 --lib "$sdk/platforms/android-36/android.jar" \
  --output "$tmp" "$tmp/com/omniquest/iconhelper/Main.class"
cp "$tmp/classes.dex" "${1:-$source_dir/../../src/main/assets/phone-icon-dumper.dex}"
