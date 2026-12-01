#!/usr/bin/env bash
set -euo pipefail
: "${ANDROID_HOME:?Verified Android SDK required}"
apk=$1
aapt="$ANDROID_HOME/build-tools/36.0.0/aapt"
printf '%s  %s\n' 0970293a644951c4b5b349ee9aea61ddeecafc0443af85f5a2afdf4720519700 android/app/src/main/res/mipmap-nodpi/notify_launcher.png | sha256sum -c -
badging=$("$aapt" dump badging "$apk")
printf '%s\n' "$badging" | grep -qx "application-label:'NTFY'"
xml=$("$aapt" dump xmltree "$apk" AndroidManifest.xml)
printf '%s\n' "$xml" | grep -E 'android:icon\('
printf '%s\n' "$xml" | grep -E 'android:roundIcon\('
python3 - "$apk" "$badging" <<'PY'
import sys, re, struct, zipfile
paths = set(re.findall(r"^application-icon-\d+:'([^']+)'", sys.argv[2], re.M))
assert paths, "Missing launcher metadata"
with zipfile.ZipFile(sys.argv[1]) as apk:
    for path in paths:
        payload = apk.read(path)
        assert payload[:8] == b"\x89PNG\r\n\x1a\n"
        assert struct.unpack(">II", payload[16:24]) == (512,512)
print("PASS packaged official Notify launcher icon metadata and dimensions")
PY
