#!/usr/bin/env python3
"""Versioned user-local installation of a trusted Notify Linux Preview archive."""
import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import stat
import subprocess
import tarfile
import tempfile

FILES = {
    "bin/goreecloud-notify",
    "share/applications/org.goreecloud.Notify.desktop",
    "share/doc/goreecloud-notify/LICENSE",
    "share/doc/goreecloud-notify/README.md",
    "share/doc/goreecloud-notify/protocol.md",
    "share/doc/goreecloud-notify/gc-ui-MIT.txt",
    "share/doc/goreecloud-notify/brand-identity.md",
    "share/icons/hicolor/512x512/apps/org.goreecloud.Notify.png",
    "share/icons/hicolor/scalable/apps/org.goreecloud.Notify.svg",
}
LEGACY_FILES = FILES - {
    "share/doc/goreecloud-notify/brand-identity.md",
    "share/icons/hicolor/512x512/apps/org.goreecloud.Notify.png",
    "share/icons/hicolor/scalable/apps/org.goreecloud.Notify.svg",
}
DIRS = {str(p) for n in FILES for p in PurePosixPath(n).parents}
HEX = re.compile(r"[0-9a-f]{64}")
LIMIT = 64 * 1024 * 1024

def require(value, message):
    if not value:
        raise ValueError(message)

def digest(data):
    return hashlib.sha256(data).hexdigest()

def private_directory(p):
    s = p.lstat()
    require(stat.S_ISDIR(s.st_mode) and s.st_uid == os.getuid() and stat.S_IMODE(s.st_mode) == 0o700,
            "installation directory must be owner-only 0700, not a symlink")

def revision(s):
    require(isinstance(s, str) and HEX.fullmatch(s), "invalid archive digest")
    return s

def read_regular(p, limit=LIMIT):
    fd = os.open(p, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as f:
        require(stat.S_ISREG(os.fstat(f.fileno()).st_mode), "not a regular file")
        data = f.read(limit + 1)
    require(len(data) <= limit, "file exceeds bound")
    return data

def write_atomic(p, data):
    with tempfile.NamedTemporaryFile(dir=p.parent, delete=False) as f:
        temp = Path(f.name)
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    try:
        os.replace(temp, p)
        fd = os.open(p.parent, os.O_DIRECTORY)
        try: os.fsync(fd)
        finally: os.close(fd)
    finally:
        temp.unlink(missing_ok=True)

def installed(root, rev):
    path = root / "versions" / revision(rev)
    private_directory(path)
    m = json.loads(read_regular(path / "manifest.json", 8192))
    require(m["archive"] == rev and set(m["files"]) in (FILES, LEGACY_FILES), "invalid manifest")
    for n, sha in m["files"].items():
        p = path / n
        require(p.resolve() == p, "symlink in installation")
        require(digest(read_regular(p)) == revision(sha), "installed file differs from manifest")
    return path

def active(root):
    p = root / "current"
    if not p.exists() and not p.is_symlink():
        return "none"
    return revision(read_regular(p, 128).decode().strip())

def install(root, archive, rev):
    rev = revision(rev)
    raw = read_regular(archive, 16 * 1024 * 1024)
    require(digest(raw) == rev, "archive checksum mismatch")
    dest = root / "versions" / rev
    require(not dest.exists() and not dest.is_symlink(), "version already exists; refusing replacement")
    stage = Path(tempfile.mkdtemp(prefix=".stage-", dir=dest.parent))
    try:
        import io
        contents = {}
        seen = set()
        total = 0
        with tarfile.open(fileobj=io.BytesIO(raw), mode="r:gz") as t:
            for item in t:
                p = PurePosixPath(item.name)
                n = str(p)
                require(not p.is_absolute() and ".." not in p.parts and n not in seen and len(seen) < 40,
                        "unsafe or duplicate archive path")
                seen.add(n)
                if item.isdir():
                    require(n in DIRS, "unexpected directory")
                    continue
                require(item.isfile() and n in FILES and 0 <= item.size <= LIMIT-total, "unexpected archive member")
                data = t.extractfile(item).read(item.size + 1)
                require(len(data) == item.size, "incorrect member length")
                total += len(data)
                target = stage / n
                target.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
                target.write_bytes(data)
                target.chmod(0o700 if n == "bin/goreecloud-notify" else 0o600)
                contents[n] = digest(data)
        require(set(contents) in (FILES, LEGACY_FILES), "archive missing required files")
        write_atomic(stage / "manifest.json", json.dumps({"archive": rev, "files": contents}).encode())
        os.rename(stage, dest)
        installed(root, rev)
        print("Installed inactive version", rev)
    finally:
        if stage.exists():
            shutil.rmtree(stage)

def main():
    os.umask(0o077)
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--root", type=Path, required=True, help="existing dedicated 0700 directory")
    sub = p.add_subparsers(dest="action", required=True)
    s = sub.add_parser("install"); s.add_argument("archive", type=Path); s.add_argument("sha256")
    s = sub.add_parser("activate"); s.add_argument("sha256"); s.add_argument("--expect", required=True)
    s = sub.add_parser("remove"); s.add_argument("sha256")
    s = sub.add_parser("launch"); s.add_argument("--qt-prefix", type=Path, required=True); s.add_argument("--smoke-test", action="store_true")
    sub.add_parser("status")
    a = p.parse_args()
    root = a.root.absolute()
    require(root.resolve() == root, "symlinked installation root refused")
    private_directory(root)
    versions = root / "versions"
    versions.mkdir(mode=0o700, exist_ok=True)
    private_directory(versions)
    fd = os.open(root / ".lock", os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
    with os.fdopen(fd, "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        if a.action == "install":
            install(root, a.archive, a.sha256)
        elif a.action == "activate":
            require(active(root) == a.expect, "active version changed; inspect status")
            installed(root, a.sha256)
            write_atomic(root / "current", (a.sha256 + "\n").encode())
            print("Activated", a.sha256)
        elif a.action == "remove":
            require(active(root) != a.sha256, "cannot remove active version")
            path = installed(root, a.sha256)
            require(set(p.relative_to(path).as_posix() for p in path.rglob("*") if p.is_file()) in (FILES | {"manifest.json"}, LEGACY_FILES | {"manifest.json"}),
                    "unexpected files; refusing removal")
            shutil.rmtree(path)
            print("Removed inactive version", a.sha256)
        elif a.action == "status":
            print("Active:", active(root))
        else:
            exe = installed(root, active(root)) / "bin/goreecloud-notify"
            qt = a.qt_prefix.resolve(strict=True)
            # Only an explicitly selected trusted Qt SDK. Do not silently borrow another app's runtime.
            qmake = qt / "bin/qmake"
            version = subprocess.check_output([str(qmake), "-query", "QT_VERSION"], text=True, timeout=5).strip()
            require(version == "6.12.0", "verified Qt 6.12.0 runtime required")
            env = dict(os.environ)
            for k in ("LD_PRELOAD", "LD_AUDIT", "QT_QPA_PLATFORM_PLUGIN_PATH", "QML2_IMPORT_PATH"):
                env.pop(k, None)
            env.update(LD_LIBRARY_PATH=str(qt / "lib"), QT_PLUGIN_PATH=str(qt / "plugins"), QML_IMPORT_PATH=str(qt / "qml"))
            # Keep lock while running: cannot remove/activate a managed version under a running client.
            return subprocess.call([str(exe)] + (["--smoke-test"] if a.smoke_test else []), env=env)
    return 0

if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (OSError, ValueError, KeyError, tarfile.TarError, subprocess.SubprocessError) as e:
        raise SystemExit("Notify installation refused: " + str(e))
