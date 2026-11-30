#!/usr/bin/env bash
# Read-only qualification of a restored signing directory against a trusted Preview APK.
# Never generates, replaces, exports or logs the private key/password.
set -euo pipefail
umask 077
[[ $# == 2 ]] || { echo "Usage: verify-preview-recovery.sh trusted-preview.apk recovered-key-directory" >&2; exit 2; }
ref=$1
keydir=$2
: "${ANDROID_HOME:?Set ANDROID_HOME to a verified SDK}"
: "${JAVA_HOME:?Set JAVA_HOME to a verified JDK}"
sdk="$ANDROID_HOME/build-tools/36.0.0"
test -x "$sdk/apksigner" && test -x "$sdk/aapt" && test -x "$JAVA_HOME/bin/keytool"
test -f "$ref" && test ! -L "$ref"
[[ -d "$keydir" && ! -L "$keydir" && $(stat -c %u "$keydir") == "$(id -u)" && $(stat -c %a "$keydir") == 700 ]] || exit 3
for f in "$keydir/preview.p12" "$keydir/password"; do
  [[ -f "$f" && ! -L "$f" && $(stat -c %u "$f") == "$(id -u)" && $(stat -c %a "$f") == 600 ]] || exit 3
done
package=$("$sdk/aapt" dump badging "$ref" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
[[ "$package" == com.goreecloud.notify.preview ]] || exit 4
fingerprint() {
  "$sdk/apksigner" verify --print-certs "$1" | awk '/^Signer #[0-9]+ certificate SHA-256 digest: /{print $NF}'
}
expected=$(fingerprint "$ref")
[[ "$expected" =~ ^[a-f0-9]{64}$ ]] || exit 4
actual=$("$JAVA_HOME/bin/keytool" -exportcert -keystore "$keydir/preview.p12" -storetype PKCS12 \
  -storepass:file "$keydir/password" -alias notify-preview 2>/dev/null | sha256sum | awk '{print $1}')
[[ "$actual" == "$expected" ]] || { echo 'Recovery identity mismatch; do not use this key' >&2; exit 5; }
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
"$sdk/apksigner" sign --ks "$keydir/preview.p12" --ks-key-alias notify-preview \
  --ks-pass "file:$keydir/password" --out "$tmp/probe.apk" "$ref" >/dev/null
[[ "$(fingerprint "$tmp/probe.apk")" == "$expected" ]] || exit 5
echo 'PASS recovered Preview certificate and private signing operation match trusted APK'
