#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build downloads
maczip=${MAC_TOOLS:-build/mac.zip}
winzip=${WIN_TOOLS:-build/win.zip}
fetch() {
  if [[ ! -f "$1" ]]; then curl -fLsS --retry 2 "$2" -o "$1"; fi
  echo "$3  $1" | shasum -a 256 -c -
}
fetch "$maczip" https://dl.google.com/android/repository/platform-tools_r36.0.2-darwin.zip 106a5d31fad8c1c0c5a180d06f5779767d129d7d5edbe629005c11a85eec5b4b
fetch "$winzip" https://dl.google.com/android/repository/platform-tools-latest-windows.zip 89d108360a3bf2924d3bea837239edaccc22fd6ff5befd3787c4348a9fe4f09d
python3 icon.py
win=build/windows
mkdir -p "$win" build/resources
unzip -oqj "$winzip" platform-tools/adb.exe platform-tools/AdbWinApi.dll platform-tools/AdbWinUsbApi.dll -d build/resources
unzip -oqj "$winzip" platform-tools/NOTICE.txt -d "$win"
compiler=(mcs)
if [[ -n "${MONO_ROOT:-}" ]]; then compiler=("$MONO_ROOT/bin/mono" "$MONO_ROOT/lib/mono/4.5/mcs.exe"); fi
"${compiler[@]}" -target:winexe -optimize+ -platform:anycpu -win32icon:build/Helper.ico \
  -r:System.Windows.Forms -r:System.Drawing -r:System.Web.Extensions \
  -resource:build/resources/adb.exe,adb.exe -resource:build/resources/AdbWinApi.dll,AdbWinApi.dll \
  -resource:build/resources/AdbWinUsbApi.dll,AdbWinUsbApi.dll \
  "-out:$win/OmniQuest 安装卸载助手.exe" windows/*.cs
app="build/OmniQuest 安装卸载助手.app"
bin="$app/Contents/MacOS"
res="$app/Contents/Resources"
mkdir -p "$bin" "$res"
cp mac/Info.plist "$app/Contents/"
iconutil -c icns build/Helper.iconset -o "$res/Helper.icns"
unzip -oqj "$maczip" platform-tools/adb -d "$bin"
unzip -oqj "$maczip" platform-tools/NOTICE.txt -d "$res"
cp "$bin/adb" build/adb
for arch in arm64 x86_64; do
  swiftc -module-cache-path build/cache -target "$arch-apple-macos13" -O mac/*.swift -o "build/$arch"
done
lipo -create build/arm64 build/x86_64 -output "$bin/OmniQuestHelper"
codesign --force --sign - "$app"
codesign --verify --deep --strict "$app"
python3 package.py
(cd downloads && shasum -a 256 *.zip > SHA256SUMS)
