#!/usr/bin/env bash
# Two isolated GPG homes; only synthetic signing/recovery keys are generated.
set -euo pipefail
umask 077
root=$(cd "$(dirname "$0")/.." && pwd)
input=$(realpath "$1")
tmp=$(mktemp -d)
cleanup() {
  for h in "$tmp/recipient" "$tmp/sender"; do gpgconf --homedir "$h" --kill all 2>/dev/null || :; done
  rm -rf "$tmp"
}
trap cleanup EXIT
mkdir -m 700 "$tmp/home" "$tmp/recipient" "$tmp/sender" "$tmp/restore"
HOME="$tmp/home" "$root/tools/sign-preview.sh" "$input" "$tmp/trusted.apk" >/dev/null
keydir="$tmp/home/.local/share/goreecloud/notify-preview-signing"
gpg --homedir "$tmp/recipient" --batch --pinentry-mode loopback --passphrase '' --quick-generate-key 'Synthetic Notify recovery only' rsa2048 encr 1d >/dev/null 2>&1
fp=$(gpg --homedir "$tmp/recipient" --batch --with-colons --list-keys 2>/dev/null | awk -F: '$1=="fpr"{print $10;exit}')
gpg --homedir "$tmp/recipient" --batch --export "$fp" | gpg --homedir "$tmp/sender" --batch --import >/dev/null 2>&1
tool="$root/tools/preview-recovery-envelope.py"
python3 "$tool" --gnupg-home "$tmp/sender" --trusted-apk "$tmp/trusted.apk" encrypt --key-directory "$keydir" --recipient-fingerprint "$fp" --output "$tmp/envelope.gpg"
sha=$(sha256sum "$tmp/envelope.gpg" | awk '{print $1}')
restore() { python3 "$tool" --gnupg-home "$1" --trusted-apk "$tmp/trusted.apk" restore --input "$tmp/envelope.gpg" --expected-sha256 "$2" --new-directory "$3"; }
if restore "$tmp/sender" "$sha" "$tmp/restore/no-private-key"; then exit 1; fi
if restore "$tmp/recipient" "$(printf '%064d' 0)" "$tmp/restore/wrong-digest"; then exit 1; fi
restore "$tmp/recipient" "$sha" "$tmp/restore/recovered"
cmp "$keydir/preview.p12" "$tmp/restore/recovered/preview.p12"
cmp "$keydir/password" "$tmp/restore/recovered/password"
if restore "$tmp/recipient" "$sha" "$tmp/restore/recovered"; then exit 1; fi
echo 'PASS encrypted envelope independent recipient restore, wrong digest/key refusal and no overwrite'
