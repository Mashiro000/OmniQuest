#!/bin/bash
set -eu
cd "$(dirname "$0")/../.."
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
jar="$sdk/platforms/android-36/android.jar"
out=$(mktemp -d)
javac -source 8 -target 8 -classpath "$jar" -d "$out" tools/phone-files/PhoneFiles.java
"$sdk/build-tools/36.0.0/d8" --min-api 28 --lib "$jar" --output "$out" "$out"/*.class
cp "$out/classes.dex" app/src/main/assets/phone-file-daemon.dex
