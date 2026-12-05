# NTFY

This repository was renamed from `GoreeCloud/notify` to `GoreeCloud/ntfy`. It maintains the existing ntfy-dependent clients and enhancements; the independent first-party replacement is now [GoreeCloud Notify](https://github.com/GoreeCloud/notify). The installed clients are labeled **NTFY**. Legacy application IDs, credential encryption context, Linux installation paths, and signing identity remain unchanged for in-place updates. The separate replacement project must use its own package and signing identity.

Native Android and Linux clients for a user-managed [ntfy](https://ntfy.sh/) server. **Development preview; not a production or emergency-alert client.**

- Android: Kotlin and Jetpack Compose, GoreeCloud UI Material 3 Expressive theme and floating navigation. See [native interface refresh](docs/android-modern-ui.md).
- Linux: Qt Quick 6.12 and D-Bus desktop notifications.
- Connect explicitly to an HTTPS origin using an ntfy username/password or scoped access token, select up to sixteen comma-separated topics, receive independent live JSON streams with initial ten-minute replay and reconnect cursor (up to 50 displayed), and publish text with a title and priority to an explicitly selected subscribed topic.
- Opt-in generic OS alerts while the application is active. Inbox content and alert consent are session-memory only; Android remembers successful login in Keystore-encrypted local storage; no telemetry, Firebase, third-party relay, or automatic URL/action execution.
- Both clients use ntfy JSON streaming and JSON publish, not a separate GoreeCloud server. Reconnect retries are capped at 30 seconds; cached replay depends on server retention. Optional session-only Android foreground service and Linux system tray reception, off by default; no guaranteed background delivery or restart after process death. CI preserves a debug APK and Linux install tree with checksums; Linux needs a compatible Qt runtime.

## Build

Android: full JDK 17+, Android SDK 36. Run `cd android && ./gradlew :app:assembleDebug`. Debug APK only; release signing and hardware acceptance pending.

Linux: Qt 6.12.0 Quick, QuickControls2, Network, DBus, Widgets and Concurrent; libsecret-1 development headers, CMake 3.26+, C++17. Run `cmake -S linux -B build/linux && cmake --build build/linux`. Launch `build/linux/goreecloud-notify`.

Use a private HTTPS ntfy instance with topic ACLs and least-privilege access tokens. The editable GoreeCloud server is prefilled; no server is contacted without explicit sign-in. Do not rely on this preview for urgent or emergency delivery.

## Provenance and licensing

[Apache-2.0](LICENSE) GoreeCloud client code adapted from preserved local November 25 source, Android 7f6aeb7066bcc047c8b808eedacf501c87716e8d and Linux 5f94c5e9b724d27a09bf12daee09210517faab4a. The previous custom backend, CLI and web client are deliberately excluded; no ntfy implementation source is copied. GoreeCloud UI source and tokens are MIT-licensed and separately attributed in docs. Dependencies retain their licenses. See [protocol and limitations](docs/protocol.md).

## Verification and artifacts

GitHub Actions verifies Android unit tests and native builds, a Linux offline Qt Quick startup smoke test and installation tree, and an isolated pinned ntfy protocol fixture. Debug APKs use development signing; different CI signing keys may require uninstalling an earlier debug build (which can remove its data). These packages are not production releases. Linux archive requires Qt 6.12-compatible runtime libraries and manual installation. A failed or timed-out publish is not automatically retried.


### Inbox and Android preview builds

Both clients offer in-memory case-insensitive title/body search and minimum-priority filtering. Filters do not change server subscriptions or stored messages. Android debug builds now use the separate application ID `com.goreecloud.notify.preview` and a Preview label, leaving existing installations untouched. A locally built preview uses the local developer debug keystore; CI artifacts may use different keys. Do not uninstall an existing app to resolve a signing mismatch. Production release signing remains unconfigured.

For repeated local Preview installs, `tools/sign-preview.sh input.apk output.apk` verifies the input signature and Preview application ID, then uses an owner-only, persistent local test signing identity. It requires a verified JDK, SDK build-tools 36.0.0, OpenSSL and flock. The generated key and password stay outside the repository. Keep the key and password in a separately protected backup before relying on update continuity. Never use this test identity for production or upload it to CI. The helper does not prove the source provenance of arbitrary input APKs; first validate the exact CI run and checksum.

Subscriptions use up to sixteen independent ntfy streams, per-topic replay cursors, and one bounded 50-message inbox. Topic filters are local; terminal authorization or route rejection stops retrying that topic until a new subscription session, without stopping other subscriptions. Reconnect replay depends on server retention. No automatic cross-topic publishing.

Android remembers a successful sign-in in a separate Keystore-encrypted no-backup login record and reconnects when reopened, until explicit sign-out removes it. An optional manual profile remains separate and never auto-connects. Linux desktop Secret Service via libsecret remains explicit save/load/forget, memory-only by default. Neither has a plaintext fallback. Linux requires an available trusted keyring service and provider-dependent storage protections. No persistent inbox history.

### Preview signing recovery

Use `tools/verify-preview-recovery.sh trusted-preview.apk recovered-key-directory` to validate a separately restored owner-only copy of the Preview key and password against a previously trusted, checksum-verified APK. It compares certificate identity and performs a disposable signing operation, without installing or replacing the key. CI tests only synthetic keys and verifies that incorrect identity and unsafe permissions are rejected. This is not a backup tool or production-signing provisioner. Preserve the original signer and record a trusted APK/checksum separately; an independently encrypted backup with tested restore is required before relying on recovery.

Linux archive qualification extracts into a temporary directory, validates the desktop entry, licenses, dependency resolution and actual installed executable startup with the matching Qt runtime. The archive does not bundle Qt; install a compatible runtime before using it. It is not a distribution-independent package. No system installation is performed by CI.

See [release acceptance and MIPS dependencies](docs/release-gates.md) for the current evidence boundary and outstanding owner contracts.

### Versioned Linux Preview installation

The source-owned installer requires a dedicated, existing mode-0700 user directory, the trusted archive and its independently verified SHA-256. It does not install system packages or modify the desktop keyring. Example (set the verified paths and checksum first):

```sh
umask 077
mkdir -m 700 "$NOTIFY_INSTALL_ROOT"
python3 tools/linux-preview-install.py --root "$NOTIFY_INSTALL_ROOT" install "$ARCHIVE" "$SHA256"
python3 tools/linux-preview-install.py --root "$NOTIFY_INSTALL_ROOT" activate "$SHA256" --expect none
python3 tools/linux-preview-install.py --root "$NOTIFY_INSTALL_ROOT" launch --qt-prefix "$VERIFIED_QT_612_PREFIX"
```

Install updates beside the old version, activate using the exact previous digest, roll back by activating the retained old digest, and remove only inactive versions. Launch verifies managed file hashes and requires explicitly selected Qt 6.12.0; the installation is not a system package or a sandbox for untrusted executables. Keep the trusted archive checksum separately; the local manifest is not a signature. Do not run as root. The installer does not create a desktop-menu entry or remove user profile data.

### Sign in

Username and password are the default authentication method. The prefilled GoreeCloud HTTPS ntfy origin is editable; first connection requires explicit sign-in; Android restores an already accepted remembered login on reopen. Access token remains an alternative. Both subscribe and publish use the selected authentication method over verified HTTPS; redirects are refused, and rejected topics stop retrying. Existing token profiles still load. Android remembers successful sign-in using Android Keystore; optional manual profiles and Linux Secret Service saves are explicit; forgetting a local profile does not change the server password or revoke server tokens. Password mode uses HTTP Basic authentication, not GoreeCloud Identity SSO. Use a scoped token when least privilege is preferable. No real credentials are required for the isolated test suites.
