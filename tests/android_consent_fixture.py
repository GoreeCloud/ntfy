"""Owner-run disposable Android package only. No changes to the installed Preview."""
import subprocess
import sys
import time

PKG = "com.goreecloud.notify.qualification"
RUNNER = PKG + ".test/com.goreecloud.notify.ProfileQualification"
PERMISSION = "android.permission.POST_NOTIFICATIONS"

def main():
    if len(sys.argv) != 2:
        raise SystemExit("Usage: android_consent_fixture.py <verified-adb-serial>")
    adb = ["adb", "-s", sys.argv[1]]
    def call(*args):
        return subprocess.check_output(adb + list(args), text=True, timeout=12)
    def shell(*args):
        return call("shell", *args)
    def instrument(mode):
        output = subprocess.check_output(adb + ["shell", "am", "instrument", "-w", "-r", "-e", "fixtureMode", mode, RUNNER], text=True, timeout=30)
        assert "INSTRUMENTATION_CODE: -1" in output and f"PASS: isolated consent {mode}" in output, mode
    assert "package:" in shell("pm", "path", PKG)
    assert "package:" in shell("pm", "path", PKG + ".test")
    shell("pm", "revoke", PKG, PERMISSION)
    instrument("consent-denied")
    print("PASS denied permission blocks start", flush=True)
    for action in ("revoke", "force-stop"):
        shell("pm", "grant", PKG, PERMISSION)
        proc = subprocess.Popen(adb + ["shell", "am", "instrument", "-w", "-r", "-e", "fixtureMode", "consent-active", RUNNER],
                                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            deadline = time.monotonic() + 25
            while time.monotonic() < deadline:
                status = shell("dumpsys", "activity", "services", PKG)
                if "BackgroundSubscription" in status and "isForeground=true" in status:
                    break
                if proc.poll() is not None:
                    raise RuntimeError("Instrumentation exited before foreground service")
                time.sleep(.3)
            else:
                raise RuntimeError("Foreground service unavailable")
            if action == "revoke":
                shell("pm", "revoke", PKG, PERMISSION)
            else:
                shell("am", "force-stop", PKG)
            proc.wait(timeout=15)
            time.sleep(4)
            assert "BackgroundSubscription" not in shell("dumpsys", "activity", "services", PKG)
            instrument("consent-denied" if action == "revoke" else "consent-cleared")
            print("PASS " + action + " stops service; fresh process has no session", flush=True)
        finally:
            if proc.poll() is None:
                proc.terminate()
                proc.wait(timeout=5)
            shell("am", "force-stop", PKG)
    print("PASS isolated consent and process recovery", flush=True)

if __name__ == "__main__":
    main()
