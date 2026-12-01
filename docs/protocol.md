# ntfy protocol and privacy boundaries

- GET /TOPIC/json?since=10m initially, then since=<last message ID>: bounded 64 KiB newline-delimited JSON frames, accept only matching message events, deduplicate a bounded set of 2048 IDs, display at most 50. Reconnect with 1–30s backoff, 90s read/idle timeout.
- POST /: JSON with topic, title, message, priority; HTTP 200 indicates acceptance.
- Authorization: HTTP Basic username/password (default) or Bearer access token. HTTPS only, no redirects; no credentials in URLs. Bounded history reads, no automatic attachments/actions, no persistent message history. Explicit connect/disconnect.
- Reference: https://docs.ntfy.sh/subscribe/api/ and https://docs.ntfy.sh/publish/.
- Default mode: Android streams while STARTED; Linux while visible. Generic alerts exclude messages timestamped before or at session start; server clock skew can affect this heuristic. Replay truncation is surfaced when the server reports it. Background mode is opt-in; no guaranteed background delivery or account sync. Cached replay can miss messages beyond retention.
- GoreeShield: consent and generic previews. Wardveil: TLS and bounded parsing. Mesh: direct ntfy API. Identity: ntfy account and topic ACL authorization only; GoreeCloud SSO pending. GoreeCloud UI: retained source-level token snapshots; visual and device acceptance pending.
- Prior source: local preserved worktrees dated 2026-11-25, no ntfy code import. GoreeCloud UI MIT source snapshot retained; Qt, Kotlin, AndroidX, Gradle have independent upstream licensing obligations.

## Publish safety and qualification

Publish submits one request at a time. The composer is locked during submission, cleared only on HTTP 200, and preserved on an unconfirmed result. A timeout does not prove the server rejected the request; check the inbox before retrying. No automatic publish retries.

The pinned ntfy 2.38.3 loopback-only fixture exercises anonymous/cross-topic denial, authenticated JSON publishing, cached replay and live NDJSON delivery. It uses generated temporary credentials and removes its container. It checks the protocol rather than native TLS, device UI, or production deployment. Run after pulling the exact image with `python3 tests/ntfy_protocol_fixture.py`.


## Explicit background session

Android uses a user-started special-use foreground service with an ongoing generic notification and disconnect action. The service is non-exported, not sticky, does not auto-start on boot, and receives configuration only through process memory. It owns the stream exclusively in background mode. No disk persistence, wake lock, or battery exemption. Android notification permission is mandatory for the mode; OS power management and process death can interrupt delivery. The special-use declaration is a development choice pending distribution review.

Linux optionally hides a connected window into the native desktop tray, with open and disconnect/quit actions. If the desktop does not support the tray, background mode is unavailable. Loss of the tray terminates a hidden session. Both modes default off and do not guarantee delivery.


Background permission revocation: Android checks notification visibility while the foreground service is active and stops if notifications or its ongoing channel are disabled. This is a bounded polling safeguard, not a guarantee of instantaneous revocation.

Linux CI runs the real Qt Quick executable offscreen for a short startup smoke test, checks that a window loaded without QML warnings, and exits without connecting. This does not qualify the host desktop system tray, Wayland/X11 behavior, D-Bus delivery, or native HTTPS traffic.

Multi-topic admission: 1–8 unique ASCII topic names, each 1–64 characters, comma-separated; reject wildcards and path/query separators. Independent stream per topic with a separate reconnect cursor and retry schedule; Linux uses a separate network manager for each stream to avoid saturating the publish connection pool; publish requires explicit single subscribed topic selection. One shared bounded inbox. Live replay may include previously received IDs; clients suppress them within the bounded session deduplication window. An unauthorized topic does not advance or interrupt other subscriptions. The isolated fixture exercises simultaneous streams, cross-topic denial and separate replay. A combined URL with a single message ID was rejected as an architecture after the v2.38.3 fixture demonstrated older messages replaying from another topic.

## Native Linux TLS qualification

The CI-only C++ harness links the actual NotifyClient and uses a synthetic loopback HTTPS fixture with an ephemeral certificate. It checks rejection of untrusted and wrong-host certificates, manual redirect refusal, independent reconnect cursors, duplicates and wrong-topic frames, HTTP 403 isolation, and explicit publish during concurrent streams. The trusted fixture CA is scoped to the test process, not the installed client or OS. The harness is not installed. This is not production-server, Android TLS, or physical desktop acceptance.

## Optional Android encrypted connection profile

Default mode remains session-memory only. Explicit confirmed save stores one bounded connection profile (server origin, credential, topic names) in Android no-backup storage using AES-256-GCM and an AndroidKeyStore-generated non-exported key. Ciphertext version, random IV and authenticated context are validated; corrupt or missing keys fail closed. Load is explicit, never connects automatically. Forget destroys the key and removes the local encrypted file; it does not change the server password or revoke a token. No history, drafts, alert preferences, logs, plaintext fallback, or cloud synchronization. Hardware backing and user-authentication binding are not assumed; device/application compromise can still expose decrypted values. Local recovery and actual device keystore testing remain separate acceptance gates.

## Optional Linux desktop Secret Service profile

A user-confirmed Save stores one connection profile in the default Secret Service collection through libsecret; server, credential and topics are secret payload, not searchable attributes. Load and Forget are explicit and never connect automatically. The UI stays responsive using QtConcurrent, with cancellation requested when the app exits. No keyring service means failure, not plaintext fallback. The provider controls storage encryption, unlock prompts and access; no hardware backing or user-auth binding is assumed. No history, drafts or alert settings persisted. A desktop keyring runtime qualification is required before claiming verified provider behavior.

## Per-topic alert consent

Alert delivery is separate from inbox filtering: optional generic OS alerts, per-topic mute, minimum priority, and a three-second monotonic global throttle. Muted and throttled messages still appear in the bounded inbox. Android background policy is snapshotted on explicit start; disconnect to change it. Linux policy is live during a session. No topic or message content is sent to the OS notification subsystem. Policy is not persisted. Replay timestamps are server-controlled and clock skew remains a limitation.

## Stability: session boundaries and qualification

Both clients validate complete HTTPS origins, scoped topic lists and credential syntax before showing a connected state. Redirects and terminal HTTP 400/401/403/404 subscription responses stop retrying that topic until a new subscription session (including Android foreground lifecycle resume); other topic streams remain independent. A live status requires the matching ntfy open frame. Connection loss with retryable errors still uses bounded backoff. Android captures a publish request's immutable fields and generation; disconnect cancels local completion and clears the session draft, and an old completion cannot alter a new session. A request already received by a server cannot be recalled; do not blindly retry an uncertain publish. Linux clears drafts on disconnect and refuses malformed origins. Android profile storage operations share a process-wide lock. A Preview-only instrumentation harness exercises real Android Keystore save/load, randomized encryption, tamper rejection and key/file removal using a unique synthetic slot, never the user's stored profile. CI compiles the test APK; actual device execution is a separate gate.

Linux keyring qualification uses the actual ProfileStore with libsecret against a disposable GNOME Keyring provider in a fresh HOME, XDG directories and D-Bus session. It verifies missing profile, save/load, forget and fail-closed behavior when no Secret Service bus is available. It never reads the real desktop keyring. Actual family desktop unlock prompts and physical tray behavior remain separate.

2026-11-30 physical Android 14 Preview qualification: local JDK 21 build passed all ten unit tests; stable local test signer updated the existing Preview without removing the original. Preview-only instrumentation verified actual Android Keystore save/load, randomized encryption, tamper rejection, deletion and cleanup using a unique synthetic slot. Test package removed after successful execution. Android native HTTPS and background lifecycle still require qualification.

### Android HTTPS qualification status

The Preview-only Android instrumentation harness uses a synthetic loopback TLS fixture via an explicit temporary ADB reverse mapping, with process-scoped test trust only. The installed application contains no test trust override. The first physical-device run exceeded the host fixture runtime and could not establish completed acceptance; do not claim native Android HTTPS qualification. TLS handshake work was moved into bounded per-connection worker threads so an incomplete client handshake cannot block the fixture accept/shutdown loop. A successful rerun on the authorized device and cleanup verification are required before this work is accepted. No production endpoint or family message was used.

2026-11-30 corrected physical-device rerun passed all three Android TLS modes, terminal rejection, redirects, independent replay and concurrent publish. Host fixture terminated normally in 23 seconds; owner-local Preview signer preserved; temporary test package removed and previously qualified Preview restored. No production traffic or trust-store modifications.

2026-11-30 physical Android 14 background lifecycle: Preview-only instrumentation against a synthetic loopback HTTPS server passed in 43.92 seconds including installation/cleanup. Invalid origin and duplicate start rejected; visible generic ongoing private notification, activity finish, delayed background receipt, notification Disconnect action, empty session state, second start, explicit stop and no automatic restart verified. Installed application bytes matched the preceding qualified APK, no test package or reverse mappings remained. Permission/channel revocation, forced process death, long-duration battery behavior and physical desktop lifecycle remain separate tests.

Linux tray qualification uses synthetic connected UI state with no network traffic, a temporary home and isolated X11 display/D-Bus session. It exercises actual close-to-tray, reopen, disconnect and tray-manager disappearance. Physical desktop Wayland support and live background delivery require separate acceptance.

2026-11-30 Android notification-consent and process recovery qualification: separate debug-only com.goreecloud.notify.qualification package and test APK passed physical Android 14 denied-permission start, OS permission revocation while foreground service active, force-stop, and fresh process with no automatic service/session restart. First run timed out in unnecessary denied-mode activity startup; corrected test passed in 57.50 seconds including install/uninstall. Both temporary packages removed, original and existing Preview exact APK preserved. Permission was changed only for the disposable test package. Individual notification-channel disable and extended battery/Doze remain unverified.

Username/password mode uses a validated UTF-8 Basic authorization value over the same strictly validated HTTPS origin and no-redirect transport; token mode remains explicit. The encrypted profile field historically named token accepts a disjoint Basic value (contains a space, forbidden in the old bearer format). Existing bearer profiles load unchanged; older binaries reject a password-mode profile rather than misinterpret it. Loading never connects automatically. No server password or token provisioning occurs. A rejected subscription means credentials or topic ACL need review; it is not a successful sign-in. No login credential or Base64 value is logged.

A requested session is not a confirmed sign-in. Only a valid matching open frame marks a topic live. Both clients report all-terminal rejection as sign-in failure, distinguish 401 and 403, and limit the composer to live subscribed topics; a successful read subscription does not prove write permission, which remains enforced by ntfy. Android exposes individual topic state and a review-settings action. No permission or account changes are made by the client.

Inbox management: read/unread, starred, mark all read and view filters are local session-only annotations on the bounded 50-message inbox; independent of server message delivery and alert consent. Marks are keyed by topic and message ID, disappear on eviction/disconnect/process recreation, and do not change server history or persist credentials/content.

Notification tags: both native clients accept up to eight unique comma-separated ASCII tags (1–32 letters, digits, underscore or hyphen), publish the ntfy JSON tags array only when nonempty, and display/search supported received tags. Incoming arrays are bounded to 32 inspected and eight retained valid entries. Tags remain within the existing in-memory message limit and are not sent to OS notification previews. The Android Topics page and Linux Manage topics dialog edit local subscriptions while disconnected; at least one and at most eight topics are supported, and no server ACL or remote topic deletion is implied.

Stability consolidation: foreground generic alerts are cleared when consent is withdrawn, sign-out occurs or foreground subscription ends; background-owned alerts are not cancelled by the foreground lifecycle. Foreground live status is cleared on lifecycle suspension. Both native composers retain a bounded excess-character sentinel for over-limit title/body and block publishing instead of silently transmitting a shortened message. Android connection fields indicate invalid values.
