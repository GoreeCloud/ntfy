"""Owner-run isolated Android Preview test. Requires installed matched test APK.
No production access. Only a new ephemeral ADB reverse mapping is removed.
"""
import base64
import pathlib
import subprocess
import sys
from native_tls_fixture import run_fixture


def main():
    if len(sys.argv) not in (2, 3) or (len(sys.argv) == 3 and sys.argv[2] != "--background"):
        raise SystemExit("Usage: android_native_tls_fixture.py <verified-adb-serial> [--background]")
    adb = ["adb", "-s", sys.argv[1]]
    target = "com.goreecloud.notify.preview.test/com.goreecloud.notify.ProfileQualification"

    def run_client(mode, port, cert):
        endpoint = "tcp:" + str(port)
        mapping = subprocess.check_output(adb + ["reverse", "--list"], text=True, timeout=5)
        if any(endpoint in line.split() for line in mapping.splitlines()):
            raise RuntimeError("Existing ADB reverse mapping preserved")
        print(f"START Android native TLS {mode}", flush=True)
        subprocess.run(adb + ["reverse", "--no-rebind", endpoint, endpoint], check=True, timeout=5, stdout=subprocess.DEVNULL)
        try:
            public = base64.b64encode(pathlib.Path(cert).read_bytes()).decode("ascii")
            result = subprocess.run(adb + ["shell", "am", "instrument", "-w", "-r",
                "-e", "fixtureMode", mode, "-e", "fixturePort", str(port),
                "-e", "fixtureCertificate", public, target], text=True,
                capture_output=True, timeout=65 if mode == "background" else 45 if mode == "trusted" else 20)
            assert result.returncode == 0 and "INSTRUMENTATION_CODE: -1" in result.stdout, "Android fixture failed"
            assert f"PASS: Android native TLS {mode}" in result.stdout
            print(f"PASS Android native TLS {mode}", flush=True)
        finally:
            subprocess.run(adb + ["reverse", "--remove", endpoint], check=True, timeout=5, stdout=subprocess.DEVNULL)

    run_fixture(run_client, background=len(sys.argv) == 3)


if __name__ == "__main__":
    main()
