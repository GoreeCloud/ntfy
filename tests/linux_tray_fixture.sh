#!/usr/bin/env bash
# CI-only synthetic window/tray state. Separate HOME, X11 server and D-Bus session.
set -euo pipefail
umask 077
exe=$(realpath -- "$1")
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -m 700 "$tmp/home" "$tmp/runtime" "$tmp/config" "$tmp/data"
env -u GNOME_KEYRING_CONTROL -u SSH_AUTH_SOCK -u WAYLAND_DISPLAY \
 HOME="$tmp/home" XDG_RUNTIME_DIR="$tmp/runtime" XDG_CONFIG_HOME="$tmp/config" XDG_DATA_HOME="$tmp/data" \
 QT_QPA_PLATFORM=xcb QT_QUICK_BACKEND=software NOTIFY_ISOLATED_TRAY_FIXTURE=1 \
 dbus-run-session -- xvfb-run -a bash -ec '
    trayer --edge top --align right --widthtype request --height 24 >"$2/tray.log" 2>&1 &
    tray=$!
    app=""
    cleanup() {
        if test -n "$app"; then kill "$app" 2>/dev/null || :; wait "$app" 2>/dev/null || :; fi
        kill "$tray" 2>/dev/null || :; wait "$tray" 2>/dev/null || :
    }
    trap cleanup EXIT
    timeout 20s "$1" --tray-smoke-test
    timeout 20s "$1" --tray-loss-smoke-test >"$2/loss.log" 2>&1 &
    app=$!
    for i in $(seq 1 100); do
        grep -q TRAY_FIXTURE_READY "$2/loss.log" && break
        kill -0 "$app" 2>/dev/null || { cat "$2/loss.log"; exit 2; }
        sleep .1
    done
    grep -q TRAY_FIXTURE_READY "$2/loss.log"
    kill "$tray"; wait "$tray" || :
    wait "$app"; app=""
    cat "$2/loss.log"
    grep -q "PASS tray loss disconnect cleanup" "$2/loss.log"
 ' fixture "$exe" "$tmp"
