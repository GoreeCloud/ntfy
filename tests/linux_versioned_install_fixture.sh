#!/usr/bin/env bash
set -euo pipefail
umask 077
archive=$(realpath "$1")
qt=$(realpath "$2")
tool=$(realpath tools/linux-preview-install.py)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -m 700 "$tmp/root" "$tmp/home" "$tmp/config" "$tmp/data" "$tmp/runtime"
run() { python3 "$tool" --root "$tmp/root" "$@"; }
sha=$(sha256sum "$archive" | cut -d' ' -f1)
run install "$archive" "$sha"
run activate "$sha" --expect none
if run install "$archive" "$sha"; then exit 1; fi
if run remove "$sha"; then exit 1; fi
if run activate "$sha" --expect none; then exit 1; fi
# Second package with identical payload but different compression header.
python3 - "$archive" "$tmp/second.tar.gz" <<'PY'
import gzip,sys
with gzip.open(sys.argv[1],"rb") as f: raw=f.read()
with open(sys.argv[2],"wb") as f:
    with gzip.GzipFile(fileobj=f,mode="wb",mtime=123) as g:g.write(raw)
PY
second=$(sha256sum "$tmp/second.tar.gz" | cut -d' ' -f1)
test "$sha" != "$second"
run install "$tmp/second.tar.gz" "$second"
run activate "$second" --expect "$sha"
run activate "$sha" --expect "$second"
run remove "$second"
test ! -e "$tmp/root/versions/$second"
env HOME="$tmp/home" XDG_RUNTIME_DIR="$tmp/runtime" XDG_CONFIG_HOME="$tmp/config" XDG_DATA_HOME="$tmp/data" \
 QT_QPA_PLATFORM=offscreen QT_QUICK_BACKEND=software timeout 25s python3 "$tool" --root "$tmp/root" launch --qt-prefix "$qt" --smoke-test
run status | grep -F "$sha"
# Digest mismatch and archive with forbidden path must never install.
if run install "$archive" "$(printf '%064d' 0)"; then exit 1; fi
python3 - "$tmp/bad.tar.gz" <<'PY'
import tarfile,sys,io
with tarfile.open(sys.argv[1],"w:gz") as t:
    m=tarfile.TarInfo("../escape");m.size=1;t.addfile(m,io.BytesIO(b"x"))
PY
bad=$(sha256sum "$tmp/bad.tar.gz" | cut -d' ' -f1)
if run install "$tmp/bad.tar.gz" "$bad"; then exit 1; fi
test ! -e "$tmp/root/versions/$bad"
echo 'PASS versioned install, activation, rollback, removal, runtime and archive rejection'
