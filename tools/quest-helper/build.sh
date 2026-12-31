#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"

mkdir -p build downloads resources/adb resources/icons

maczip=${MAC_TOOLS:-build/mac.zip}
fetch() {
  if [[ ! -f "$1" ]]; then curl -fLsS --retry 2 "$2" -o "$1"; fi
  echo "$3  $1" | shasum -a 256 -c -
}

# Prepare bundled macOS universal ADB (arm64 + x86_64) & NOTICE.txt
if [[ ! -x "resources/adb/adb" || ! -f "resources/NOTICE.txt" ]]; then
  if [[ -f "build/adb" && -f "build/windows/NOTICE.txt" ]]; then
    cp build/adb resources/adb/adb
    cp build/windows/NOTICE.txt resources/NOTICE.txt
  else
    fetch "$maczip" \
      https://dl.google.com/android/repository/platform-tools_r36.0.2-darwin.zip \
      106a5d31fad8c1c0c5a180d06f5779767d129d7d5edbe629005c11a85eec5b4b
    unzip -oqj "$maczip" platform-tools/adb -d resources/adb
    unzip -oqj "$maczip" platform-tools/NOTICE.txt -d resources
  fi
fi
chmod +x resources/adb/adb

python3 icon.py
python3 artwork.py

# Build bundled native CoreAudio virtual microphone driver (OmniQuestMic.driver, Universal arm64 + x86_64)
SDK_PATH="$(xcrun --sdk macosx --show-sdk-path)"
DRIVER_BUNDLE="build/OmniQuestMic.driver"
rm -rf "$DRIVER_BUNDLE"
mkdir -p "$DRIVER_BUNDLE/Contents/MacOS"
for arch in arm64 x86_64; do
  xcrun clang -isysroot "$SDK_PATH" -target "${arch}-apple-macos13.0" \
    -O2 -bundle -fPIC -framework CoreAudio -framework CoreFoundation \
    macos/AudioDriver/OmniQuestMic.c -o "build/OmniQuestMic-$arch"
done
xcrun lipo -create "build/OmniQuestMic-arm64" "build/OmniQuestMic-x86_64" \
  -output "$DRIVER_BUNDLE/Contents/MacOS/OmniQuestMic"
cp "macos/AudioDriver/Info.plist" "$DRIVER_BUNDLE/Contents/Info.plist"

# Build native SwiftUI macOS Universal binary (Apple Silicon + Intel)
BIN_SRC="build/OmniQuestCompanion"
for arch in arm64 x86_64; do
  xcrun swiftc -sdk "$SDK_PATH" -target "${arch}-apple-macosx13.0" \
    -parse-as-library -O -whole-module-optimization -module-name OmniQuestCompanion \
    macos/Sources/OmniQuestCompanion/*.swift -o "$BIN_SRC-$arch"
done
xcrun lipo -create "$BIN_SRC-arm64" "$BIN_SRC-x86_64" -output "$BIN_SRC"

stage=$(mktemp -d build/companion.XXXXXX)
trap 'rm -rf "$stage"' EXIT
# Only the ZIP entry uses .app. Staging must never register a second Launch Services application.
APP_BUNDLE="$stage/Companion.noindex"
mkdir -p "$APP_BUNDLE/Contents/MacOS" "$APP_BUNDLE/Contents/Resources/adb"

cp "$BIN_SRC" "$APP_BUNDLE/Contents/MacOS/OmniQuestCompanion"
chmod +x "$APP_BUNDLE/Contents/MacOS/OmniQuestCompanion"
strip -x "$APP_BUNDLE/Contents/MacOS/OmniQuestCompanion" || true

cp -R "$DRIVER_BUNDLE" "$APP_BUNDLE/Contents/Resources/OmniQuestMic.driver"

cp "resources/adb/adb" "$APP_BUNDLE/Contents/Resources/adb/adb"
chmod +x "$APP_BUNDLE/Contents/Resources/adb/adb"
cp -R "build/artwork" "$APP_BUNDLE/Contents/Resources/artwork"
cp "resources/NOTICE.txt" "$APP_BUNDLE/Contents/Resources/NOTICE.txt"
cp "verifier/QuestVerifier.dex" "$APP_BUNDLE/Contents/Resources/QuestVerifier.dex"
if [[ -f "resources/icons/icon.icns" ]]; then
  cp "resources/icons/icon.icns" "$APP_BUNDLE/Contents/Resources/icon.icns"
fi

cat > "$APP_BUNDLE/Contents/Info.plist" << 'EOF'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key>
  <string>OmniQuest 小帮手</string>
  <key>CFBundleDisplayName</key>
  <string>OmniQuest 小帮手</string>
  <key>CFBundleIdentifier</key>
  <string>com.mashiro.omniquest.companion</string>
  <key>CFBundleVersion</key>
  <string>2.0.0</string>
  <key>CFBundleShortVersionString</key>
  <string>2.0.0</string>
  <key>CFBundlePackageType</key>
  <string>APPL</string>
  <key>CFBundleExecutable</key>
  <string>OmniQuestCompanion</string>
  <key>CFBundleIconFile</key>
  <string>icon</string>
  <key>LSMinimumSystemVersion</key>
  <string>13.0</string>
  <key>NSHighResolutionCapable</key>
  <true/>
  <key>NSLocalNetworkUsageDescription</key>
  <string>用于在局域网内自动发现并连接 Meta Quest 头显。</string>
  <key>NSPhotoLibraryAddUsageDescription</key>
  <string>用于在您主动选择导入时，将 Quest 截图和录屏保存到 macOS 照片图库。</string>
  <key>NSBonjourServices</key>
  <array>
    <string>_omniquest-pc._tcp</string>
  </array>
</dict>
</plist>
EOF

SIGN_IDENTITY="${CODESIGN_IDENTITY:-}"
if [[ -z "$SIGN_IDENTITY" ]]; then
  SIGN_IDENTITY="$(security find-identity -v -p codesigning 2>/dev/null | awk -F'"' '/Developer ID Application|Apple Development|OmniQuest Local Signing/{print $2; exit}')"
fi
if [[ -n "$SIGN_IDENTITY" ]]; then
  echo "Signing with stable identity: $SIGN_IDENTITY"
  codesign --force --deep --sign "$SIGN_IDENTITY" "$APP_BUNDLE"
else
  echo "Warning: No persistent codesigning certificate found; using ad-hoc signing (macOS TCC permissions will need to be removed with '-' and re-added after overwrite)."
  codesign --force --deep --sign - "$APP_BUNDLE"
fi
codesign --verify --deep --strict "$APP_BUNDLE"

python3 package.py --macos-app "$APP_BUNDLE"
(cd downloads && shasum -a 256 *.zip > SHA256SUMS)
echo "Build complete: downloads/OmniQuest-Companion-macOS.zip"
