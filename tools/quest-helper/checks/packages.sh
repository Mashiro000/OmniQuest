#!/bin/bash
# Run only against a disposable local emulator. Never issues a device command without -s.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=$1
[[ "$serial" =~ ^emulator-[0-9]+$ ]] || exit 2
sdk=$ANDROID_HOME
tools="$sdk/build-tools/36.0.0"
adb() { "$sdk/platform-tools/adb" -s "$serial" "$@"; }
[[ $(adb shell getprop ro.kernel.qemu) = 1 ]] || exit 2
pkg=org.omniquest.qa.catalog
if adb shell pm path "$pkg" | grep -q '^package:'; then echo "Test package already exists"; exit 2; fi
tmp=$(mktemp -d "$PWD"/build/pkg-check.XXXXXX)
dex="/data/local/tmp/oq-$(uuidgen).dex"
staged="/data/local/tmp/oq-$(uuidgen)"
trap 'adb shell "rm -f $dex $staged.apk $staged.zip"; rm -rf "$tmp"' EXIT
adb push verifier/QuestVerifier.dex "$dex"
adb shell "chmod 444 $dex"
cd "$tmp"
keytool -genkeypair -alias sample -keystore key.jks -storepass testing -keypass testing -keyalg RSA -keysize 2048 -dname CN=CompanionTest -validity 2 >/dev/null 2>&1
apk() {
    echo "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" package=\"$pkg\" android:versionCode=\"1\" android:versionName=\"1.0\" $2><uses-sdk android:minSdkVersion=\"29\" android:targetSdkVersion=\"34\"/><application android:hasCode=\"false\" android:label=\"测试助手\" android:icon=\"@android:drawable/ic_menu_camera\"/></manifest>" > manifest.xml
    "$tools/aapt2" link -I "$sdk/platforms/android-35/android.jar" --manifest manifest.xml -o "$1"
    "$tools/apksigner" sign --ks key.jks --ks-pass pass:testing "$1"
}
apk base.apk ""
apk split.apk 'split="config.en"'
run() { adb shell "CLASSPATH=$dex app_process /system/bin QuestPackages $*"; }
show() { adb shell "CLASSPATH=$dex app_process /system/bin QuestCatalog one $pkg" | tee record.json; }
remove() {
    updated=$(python3 -c 'import json;print(json.loads(open("record.json").read().split("OQ_JSON ")[1])["items"][0]["updated"])')
    run uninstall 0 "$pkg" "$updated" | grep OQ_UNINSTALLED
}
adb push base.apk "$staged.apk"
run check 0 "$staged.apk" | grep OQ_CHECK
run install 0 "$staged.apk" | grep OQ_INSTALLED
show
if run uninstall 0 "$pkg" 1; then exit 3; fi
if run uninstall 0 android 1; then exit 3; fi
remove
mkdir -p "Android/obb/$pkg"
echo "test expansion" > "Android/obb/$pkg/main.1.$pkg.obb"
zip -q -r group.apks base.apk split.apk Android
adb push group.apks "$staged.zip"
run install 0 "$staged.zip" | tee /dev/stderr | grep "OQ_INSTALLED .* 2 1"
show
adb shell pm path "$pkg" | grep split
adb shell cat "/sdcard/Android/obb/$pkg/main.1.$pkg.obb" | grep 'test expansion'
if run install 0 "$staged.zip"; then exit 3; fi
remove
python3 - <<'PY'
import zipfile
with zipfile.ZipFile('invalid.zip','w') as z:
    z.writestr('../escaped.apk', b'bad')
PY
adb push invalid.zip "$staged.zip"
if run check 0 "$staged.zip"; then exit 3; fi
echo "Package checks passed"
