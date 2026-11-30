#!/usr/bin/env bash
# CI-only keyring, new private HOME and independent session bus.
set -euo pipefail
umask 077
exe=$(realpath -- "$1")
test -x "$exe"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -m 700 "$tmp/home" "$tmp/data" "$tmp/config" "$tmp/runtime"
export NOTIFY_ISOLATED_KEYRING_FIXTURE=1
env -u GNOME_KEYRING_CONTROL -u SSH_AUTH_SOCK -u DISPLAY -u WAYLAND_DISPLAY \
  HOME="$tmp/home" XDG_DATA_HOME="$tmp/data" XDG_CONFIG_HOME="$tmp/config" XDG_RUNTIME_DIR="$tmp/runtime" \
  DBUS_SESSION_BUS_ADDRESS="unix:path=$tmp/absent-bus" timeout 20s "$exe" unavailable
echo 'PASS unavailable keyring fails closed'
env -u GNOME_KEYRING_CONTROL -u SSH_AUTH_SOCK -u DISPLAY -u WAYLAND_DISPLAY \
  HOME="$tmp/home" XDG_DATA_HOME="$tmp/data" XDG_CONFIG_HOME="$tmp/config" XDG_RUNTIME_DIR="$tmp/runtime" \
  dbus-run-session -- bash -ec '
    printf "%s" "synthetic-fixture-only" | gnome-keyring-daemon --unlock --components=secrets >/dev/null
    gdbus call --session --dest org.freedesktop.secrets --object-path /org/freedesktop/secrets --method org.freedesktop.Secret.Service.ReadAlias default | grep -q "/collection/login"
    timeout 20s "$1" available
  ' fixture "$exe"
