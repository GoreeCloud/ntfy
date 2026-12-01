#!/usr/bin/env bash
set -euo pipefail
: "${ANDROID_HOME:?Verified Android SDK required}"
apk=$1
aapt="$ANDROID_HOME/build-tools/36.0.0/aapt"
printf '%s  %s\n' 0970293a644951c4b5b349ee9aea61ddeecafc0443af85f5a2afdf4720519700 android/app/src/main/res/mipmap-nodpi/notify_launcher.png | sha256sum -c -
badging=$("$aapt" dump badging "$apk")
if printf '%s\n' "$badging" | grep -q "^package: name='com.goreecloud.notify.preview'"; then
  printf '%s  %s\n' 6cccb8bebe0bf8bb72d63cb6b7bfb099622bd9ee82c6fbdd6dacb0d77cb06602 android/app/src/debug/res/mipmap-nodpi/notify_launcher.png | sha256sum -c -
fi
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
print("PASS packaged launcher icon metadata and dimensions")
PY
