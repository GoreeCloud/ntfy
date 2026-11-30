#!/usr/bin/env python3
"""Owner-held OpenPGP recovery envelope for the Notify Preview signing directory.

No key creation, network lookup, plaintext archive, upload, signer replacement,
or installation. The caller must independently verify the recipient fingerprint.
"""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import tempfile

FILES = ("preview.p12", "password")
LIMIT = 128 * 1024
HERE = Path(__file__).resolve().parent

def check(v, msg):
    if not v:
        raise ValueError(msg)

def private_dir(p):
    s = p.lstat()
    check(stat.S_ISDIR(s.st_mode) and s.st_uid == os.getuid() and stat.S_IMODE(s.st_mode) == 0o700,
          "directory must be owner-only 0700")
    check(p.absolute().resolve() == p.absolute(), "symlinked directory refused")

def private_file(p):
    fd = os.open(p, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as f:
        s = os.fstat(f.fileno())
        check(stat.S_ISREG(s.st_mode) and s.st_uid == os.getuid() and stat.S_IMODE(s.st_mode) == 0o600,
              "file must be owner-only 0600")
        b = f.read(LIMIT + 1)
    check(0 < len(b) <= LIMIT, "file size outside bound")
    return b

def verify(apk, directory):
    # Existing verifier checks signer and private signing operation. No secret output.
    subprocess.run([str(HERE / "verify-preview-recovery.sh"), str(apk), str(directory)],
                   check=True, timeout=45, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

def gpg(home, args, data=None):
    private_dir(home)
    result = subprocess.run(["gpg", "--homedir", str(home), "--no-options", "--batch", "--no-tty",
        "--no-auto-key-retrieve", "--no-auto-key-locate", "--max-output", str(LIMIT), *args],
        input=data, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=60, check=True)
    check(len(result.stdout) <= LIMIT, "GPG output exceeds bound")
    return result.stdout

def recipient(home, fingerprint):
    check(re.fullmatch(r"[A-F0-9]{40}", fingerprint), "exact 40-hex primary fingerprint required")
    lines = gpg(home, ["--with-colons", "--list-keys", fingerprint]).decode().splitlines()
    primary = [i for i,line in enumerate(lines) if line.startswith("pub:")]
    check(len(primary) == 1, "recipient not unique")
    i = primary[0]
    check(lines[i+1].startswith("fpr:") and lines[i+1].split(":")[9] == fingerprint,
          "recipient fingerprint mismatch")
    fields = lines[i].split(":")
    check(fields[1] not in ("r","e","d","i") and "E" in fields[11], "recipient has no usable encryption capability")

def write_new(p, data):
    fd = os.open(p, os.O_CREAT | os.O_EXCL | os.O_WRONLY | os.O_NOFOLLOW, 0o600)
    with os.fdopen(fd, "wb") as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())

def main():
    os.umask(0o077)
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--gnupg-home", type=Path, required=True)
    p.add_argument("--trusted-apk", type=Path, required=True)
    sub = p.add_subparsers(dest="action", required=True)
    b = sub.add_parser("encrypt")
    b.add_argument("--key-directory", type=Path, required=True)
    b.add_argument("--recipient-fingerprint", required=True)
    b.add_argument("--output", type=Path, required=True)
    r = sub.add_parser("restore")
    r.add_argument("--input", type=Path, required=True)
    r.add_argument("--expected-sha256", required=True)
    r.add_argument("--new-directory", type=Path, required=True)
    a = p.parse_args()
    check(os.getuid() != 0, "root execution refused")
    private_dir(a.gnupg_home)
    if a.action == "encrypt":
        private_dir(a.key_directory)
        private_dir(a.output.parent)
        check(not a.output.exists() and not a.output.is_symlink(), "output already exists")
        recipient(a.gnupg_home, a.recipient_fingerprint)
        verify(a.trusted_apk, a.key_directory)
        payload = json.dumps({"schema": 1, "files": {n:base64.b64encode(private_file(a.key_directory/n)).decode() for n in FILES}}).encode()
        check(len(payload) <= LIMIT // 2, "payload exceeds bound")
        encrypted = gpg(a.gnupg_home, ["--trust-model", "always", "--recipient", a.recipient_fingerprint,
            "--cipher-algo", "AES256", "--compress-algo", "none", "--encrypt"], payload)
        check(encrypted, "encryption returned no data")
        write_new(a.output, encrypted)
        print("Encrypted envelope SHA-256:", hashlib.sha256(encrypted).hexdigest())
    else:
        private_dir(a.input.parent)
        private_dir(a.new_directory.parent)
        check(not a.new_directory.exists() and not a.new_directory.is_symlink(), "restore destination exists")
        encrypted = private_file(a.input)
        check(re.fullmatch(r"[a-f0-9]{64}", a.expected_sha256) and hashlib.sha256(encrypted).hexdigest() == a.expected_sha256,
              "encrypted envelope checksum mismatch")
        payload = json.loads(gpg(a.gnupg_home, ["--decrypt"], encrypted))
        check(set(payload) == {"schema","files"} and payload["schema"] == 1 and set(payload["files"]) == set(FILES),
              "unexpected envelope structure")
        stage = Path(tempfile.mkdtemp(prefix=".restore-", dir=a.new_directory.parent))
        try:
            for n in FILES:
                raw = base64.b64decode(payload["files"][n], validate=True)
                check(0 < len(raw) <= LIMIT // 2, "invalid recovered file length")
                write_new(stage / n, raw)
            verify(a.trusted_apk, stage)
            # Refuse any existing target; do not overwrite the active signing directory.
            a.new_directory.mkdir(mode=0o700)
            try:
                for n in FILES:
                    write_new(a.new_directory / n, private_file(stage/n))
                verify(a.trusted_apk, a.new_directory)
            except BaseException:
                for n in FILES:
                    (a.new_directory/n).unlink(missing_ok=True)
                a.new_directory.rmdir()
                raise
            print("PASS recovered key and private signing operation; active signer unchanged")
        finally:
            shutil.rmtree(stage)

if __name__ == "__main__":
    try:
        main()
    except (ValueError, TypeError, KeyError, IndexError, OSError, subprocess.SubprocessError):
        raise SystemExit("Recovery envelope operation refused; inspect local prerequisites and preserve existing material.")
