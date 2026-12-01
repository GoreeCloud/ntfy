#!/usr/bin/env bash
# Exercise the distributed archive, not the build-directory executable.
# No system installation, desktop keyring, or production network access.
set -euo pipefail
umask 077
archive=$(realpath -- "$1")
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -m 700 "$tmp/home" "$tmp/runtime" "$tmp/config" "$tmp/data" "$tmp/stage"
python3 - "$archive" "$tmp/stage" <<'PY'
import pathlib, sys, tarfile
with tarfile.open(sys.argv[1], "r:gz") as archive:
    names = set()
    for item in archive.getmembers():
        p = pathlib.PurePosixPath(item.name)
        assert not p.is_absolute() and ".." not in p.parts
        assert item.isdir() or item.isfile(), "Unexpected archive link or special file"
        assert p not in names, "Duplicate archive path"
        names.add(p)
    archive.extractall(sys.argv[2], filter="data")
PY
exe="$tmp/stage/bin/goreecloud-notify"
entry="$tmp/stage/share/applications/org.goreecloud.Notify.desktop"
test -x "$exe"
desktop-file-validate "$entry"
grep -qx 'Exec=goreecloud-notify' "$entry"
grep -qx 'Name=NTFY' "$entry"
grep -qx 'Icon=org.goreecloud.Notify' "$entry"
printf '%s  %s\n' 0970293a644951c4b5b349ee9aea61ddeecafc0443af85f5a2afdf4720519700 "$tmp/stage/share/icons/hicolor/512x512/apps/org.goreecloud.Notify.png" | sha256sum -c -
test "$(git hash-object "$tmp/stage/share/icons/hicolor/scalable/apps/org.goreecloud.Notify.svg")" = cd95f8f3e578b70691e738f63646ff9c06e2d7f3
test -f "$tmp/stage/share/doc/goreecloud-notify/brand-identity.md"
test -f "$tmp/stage/share/doc/goreecloud-notify/LICENSE"
test -f "$tmp/stage/share/doc/goreecloud-notify/README.md"
test -f "$tmp/stage/share/doc/goreecloud-notify/gc-ui-MIT.txt"
test -f "$tmp/stage/share/doc/goreecloud-notify/protocol.md"
test -z "$(find "$tmp/stage" -type f -name '*fixture*')"
if ldd "$exe" | grep -q 'not found'; then echo 'Missing runtime dependency'; exit 3; fi
# Run from outside the build and installation directories using the declared Qt runtime.
cd "$tmp/home"
env -u GNOME_KEYRING_CONTROL -u SSH_AUTH_SOCK -u DBUS_SESSION_BUS_ADDRESS \
 HOME="$tmp/home" XDG_RUNTIME_DIR="$tmp/runtime" XDG_CONFIG_HOME="$tmp/config" XDG_DATA_HOME="$tmp/data" \
 QT_QPA_PLATFORM=offscreen QT_QUICK_BACKEND=software timeout 20s "$exe" --smoke-test
test -z "$(find "$tmp/data" "$tmp/config" -type f -name '*notify*')"
echo 'PASS installed archive, desktop entry, runtime dependencies and isolated startup'
