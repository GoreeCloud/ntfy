#!/usr/bin/env bash
set -euo pipefail
umask 077
unsigned=$1
preview=$2
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
sdk="$ANDROID_HOME/build-tools/36.0.0"
printf '%s\n' synthetic-release-qualification >"$tmp/password"
"$JAVA_HOME/bin/keytool" -genkeypair -alias fixture -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=Disposable Notify release fixture' -storetype PKCS12 -keystore "$tmp/key.p12" -storepass:file "$tmp/password" -noprompt >/dev/null 2>&1
"$sdk/apksigner" sign --ks "$tmp/key.p12" --ks-key-alias fixture --ks-pass "file:$tmp/password" --out "$tmp/release.apk" "$unsigned"
cert=$("$sdk/apksigner" verify --print-certs "$tmp/release.apk" | awk '/^Signer #[0-9]+ certificate SHA-256 digest: /{print $NF}')
hash=$(sha256sum "$tmp/release.apk" | awk '{print $1}')
verify="$root/tools/verify-android-release.sh"
"$verify" "$tmp/release.apk" "$hash" "$cert" 0
if "$verify" "$tmp/release.apk" "$hash" "$cert" 1; then exit 1; fi
if "$verify" "$tmp/release.apk" "$(printf '%064d' 0)" "$cert" 0; then exit 1; fi
if "$verify" "$tmp/release.apk" "$hash" "$(printf '%064d' 0)" 0; then exit 1; fi
"$sdk/apksigner" sign --ks "$tmp/key.p12" --ks-key-alias fixture --ks-pass "file:$tmp/password" --out "$tmp/preview.apk" "$preview"
preview_hash=$(sha256sum "$tmp/preview.apk" | awk '{print $1}')
if "$verify" "$tmp/preview.apk" "$preview_hash" "$cert" 0; then exit 1; fi
echo 'PASS synthetic release admission and wrong version, digest, signer and Preview rejection'
