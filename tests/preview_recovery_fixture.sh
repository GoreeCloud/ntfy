#!/usr/bin/env bash
# Synthetic isolated keys only; no owner key, backup service or device.
set -euo pipefail
umask 077
root=$(cd "$(dirname "$0")/.." && pwd)
input=$(realpath -- "$1")
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -m 700 "$tmp/home" "$tmp/wrong"
HOME="$tmp/home" "$root/tools/sign-preview.sh" "$input" "$tmp/trusted.apk" >/dev/null
source="$tmp/home/.local/share/goreecloud/notify-preview-signing"
mkdir -m 700 "$tmp/restored"
install -m 600 "$source/preview.p12" "$source/password" "$tmp/restored/"
"$root/tools/verify-preview-recovery.sh" "$tmp/trusted.apk" "$tmp/restored"
chmod 644 "$tmp/restored/password"
if "$root/tools/verify-preview-recovery.sh" "$tmp/trusted.apk" "$tmp/restored"; then exit 6; fi
chmod 600 "$tmp/restored/password"
mkdir -m 700 "$tmp/wrong-home"
HOME="$tmp/wrong-home" "$root/tools/sign-preview.sh" "$input" "$tmp/wrong.apk" >/dev/null
if "$root/tools/verify-preview-recovery.sh" "$tmp/trusted.apk" "$tmp/wrong-home/.local/share/goreecloud/notify-preview-signing"; then exit 7; fi
echo 'PASS synthetic recovery, unsafe permissions and wrong identity rejection'
