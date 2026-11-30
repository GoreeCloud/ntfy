#!/usr/bin/env bash
# Owner-local test signing only. Never send this key to CI or use it for release.
set -euo pipefail
umask 077
[[ $# == 2 ]] || { echo "Usage: sign-preview.sh input.apk output.apk" >&2; exit 2; }
input=$1 output=$2
[[ -f "$input" && ! -e "$output" ]] || { echo "Missing input or existing output" >&2; exit 2; }
: "${ANDROID_HOME:?Set ANDROID_HOME to the verified Android SDK}"
: "${JAVA_HOME:?Set JAVA_HOME to a verified full JDK}"
sdk="$ANDROID_HOME/build-tools/36.0.0"
test -x "$sdk/apksigner" && test -x "$sdk/aapt" && test -x "$JAVA_HOME/bin/keytool"
"$sdk/apksigner" verify "$input"
package=$("$sdk/aapt" dump badging "$input" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
[[ "$package" == com.goreecloud.notify.preview ]] || { echo "Refusing non-preview package" >&2; exit 2; }
keydir="$HOME/.local/share/goreecloud/notify-preview-signing"
mkdir -p "$keydir"
[[ ! -L "$keydir" && $(stat -c %u "$keydir") == "$(id -u)" && $(stat -c %a "$keydir") == 700 ]] ||
    { echo "Signing directory must be owner-only" >&2; exit 2; }
# Serialize initialization. A partial key set is an error, never silently replace it.
exec 9>"$keydir/.lock"
flock -x 9
key="$keydir/preview.p12"
pass="$keydir/password"
if [[ ! -e "$key" && ! -e "$pass" ]]; then
    openssl rand -hex 32 > "$pass"
    "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$key" -storetype PKCS12 \
        -storepass:file "$pass" -alias notify-preview -keyalg RSA -keysize 3072 \
        -validity 3650 -dname "CN=GoreeCloud Notify Local Preview" >/dev/null
fi
for f in "$key" "$pass"; do
    [[ -f "$f" && ! -L "$f" && $(stat -c %u "$f") == "$(id -u)" && $(stat -c %a "$f") == 600 ]] ||
        { echo "Incomplete or unsafe signing files; preserve and investigate" >&2; exit 2; }
done
tmp=$(mktemp -d -- "$(dirname "$output")/.preview-sign.XXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
"$sdk/apksigner" sign --ks "$key" --ks-key-alias notify-preview \
    --ks-pass "file:$pass" --key-pass "file:$pass" --out "$tmp/signed.apk" "$input"
"$sdk/apksigner" verify --print-certs "$tmp/signed.apk"
# Atomic no-clobber publication on the same filesystem.
ln -- "$tmp/signed.apk" "$output"
sha256sum -- "$output"
