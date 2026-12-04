# Notify development Preview: release evidence and MIPS dependencies

Review date: 2026-11-30. This is an acceptance ledger, not a Stable or production release designation. Use the authoritative OpenCloud governance and existing acceptance tasks. Verify current exact-head CI, installed bytes and retained recovery material before changing status.

## Native release qualification

| Gate | Evidence and boundary |
| --- | --- |
| Protected builds and ntfy protocol | Android unit/build, Qt Quick Linux build, isolated pinned ntfy v2.38.3 protocol required on main. PRs 12–16 merged after exact-head CI. Main 623a7e2 post-merge CI passed; PR 16 post-merge CI remains to be verified. |
| Android package | Physical Android 14 Preview 9c16151 installed with matching local Preview signer; standalone APK hash verified. Original app retained. Production package remains unsigned/unreleased. |
| Android HTTPS and credentials | Physical Preview tests verified trusted/untrusted/wrong-host TLS, no redirect, independent streams, replay and publish. Actual Keystore synthetic save/load, randomized encryption, tamper rejection and forget passed. No real profile used. |
| Android foreground service | Physical Android 14 test passed: duplicate start rejected, ongoing generic private notification, activity closed and delayed background receipt, notification disconnect, fresh start and stop, no immediate restart. PR 16 exact-head CI passed and merged. Separate disposable Android 14 package passed permission denial/revocation, force-stop and fresh-process clearing; individual channel disable, long-duration power and other OS versions remain open. |
| Linux packaging | Exact-head PR 15 archive extracted in isolated CI: desktop entry, declared runtime dependency resolution and startup, Apache license and separate MIT UI notice. Qt 6.12 runtime required; no independent bundled runtime or system-wide install qualification. |
| Linux native runtime | Actual HTTPS and Secret Service tests, isolated X11 tray close/reopen/disconnect and tray-loss cleanup passed. Physical Wayland, live background stream plus tray, package removal and upgrade need separate evidence. |
| Signing/recovery | Existing Preview signer matched trusted APK and signed disposable probe; synthetic wrong-key/permissions and recovery checks passed, PR 14 merged. No independent encrypted recovery of actual key or production signing verified. No Preview key reuse for production. |
| Accessibility | Existing labels and Compose/Qt controls; representative keyboard, screen-reader and focus checks remain open. Accessibility is advisory for internal Stable designation under founder direction, not a compliance claim. |

## MIPS assessment: source-owned responsibilities

Owner source observed on 2026-11-30. These pins identify reviewed upstream states, not approved API versions or dependencies bundled with Notify.

| System | Observed source | Notify evidence / remaining acceptance |
| --- | --- | --- |
| GoreeCloud UI | [gc-ui cc3e104](https://github.com/GoreeCloud/gc-ui/tree/cc3e1042dcb13a1c821661ba232c734f230237b6): alpha source adapters; web-first Stable 1.0 roadmap | Android retained Material 3 Expressive adapter and Linux token snapshot (c833c6c). Preserve centralized tokens; review current canonical changes before updating; representative native visual and accessibility validation pending. No invented palette or brand. |
| GoreeCloud Mesh | [mesh ea11a70](https://github.com/GoreeCloud/mesh/tree/ea11a70a7752494852844bc65d61e7650ada6c80): synthetic capability/owner contract development, no deployed integration fabric claimed | Direct source-owned ntfy API tested. A Mesh-mediated capability needs a reviewed owner contract, explicit authorization, bounded read/publish scopes, cancellation and outage tests. Do not route private content through a synthetic bridge or invent an endpoint. |
| GoreeCloud Identity | [identity 729e794](https://github.com/GoreeCloud/identity/tree/729e794e0fe18f207ee566d7499a4214dc268b4d): source admission and OIDC metadata previews | Scoped ntfy bearer and server ACLs tested. Real Identity issuer/subject binding, token audience and lifecycle, revocation and owner-approved exchange for ntfy credentials are open. Do not send ntfy tokens to an OIDC issuer or assume interchangeability. |
| GoreeShield | [goreeshield 1d882d9](https://github.com/GoreeCloud/goreeshield/tree/1d882d9148d0211281e2e1cb47d6e66478f51f7b): protected main governance, experimental Choices drafts | Local default memory-only mode, explicit secure profile consent, mute/minimum priority, generic OS notifications and forget behavior. A future owner contract must bind identity and purpose, propagate withdrawal and prove source-side enforcement; until then local privacy controls remain mandatory. No remote policy integration claimed. |
| Wardveil | [wardveil aaa1ead](https://github.com/GoreeCloud/wardveil/tree/aaa1ead6a3e08607516ac94e56303a92c20feafb): development scan/status contracts and isolated backend | Native TLS validation, redirect refusal, bounded parse and topic isolation tested. No attachment download/execution or automatic URL actions exist; file scanning not applicable to text-only delivery. Security monitoring, dependency review and approved event contract remain open. Never forward private message contents or credentials to a scan service without authorization. |

## Data-flow and failure boundaries

- Only user-selected HTTPS ntfy origin receives the scoped ntfy credential, subscription topics and explicit publication payload. No automatic publish retry on uncertain outcome.
- Keystore or desktop Secret Service receives only explicitly saved connection profile; local history remains memory-only. No plaintext fallback, automatic connection or remote policy decision.
- OS alerts carry generic content; opt-in foreground/tray controls remain distinct from subscriptions and message history.
- Owner services must not receive secrets, message bodies or topic names just to check status. Any future integration needs source-defined schema, least privilege, purpose/consent, bounded timeouts, revocation and observable denial. If unavailable, report unavailable rather than simulate integration.
- Recovery must preserve local profile, original app and trusted signer; never uninstall to resolve signature mismatch. Verify independent recovery before release signing.

## Promotion rule

Do not mark Stable until relevant product-specific gates are verified and remaining MIPS dependencies are resolved or explicitly accepted by the founder under the authoritative governance. A successful synthetic test, CI, merge or installed Preview is not evidence of deployed MIPS integration, emergency delivery, long-term background reliability or production readiness.

Android release admission: the source-owned verifier checks the independently approved APK SHA-256, signer certificate, increasing version code, production application ID, min/target SDK, absence of debug/instrumentation, cleartext/backup restrictions and exact permission allowlist. CI signs only a disposable unsigned release with a synthetic key and rejects wrong identity/digest/version and Preview package. No production signer is created or transferred. Passing admission does not authorize installation or release; the earlier original-package signer conflict and independent key recovery remain open.

Preview recovery envelope tooling: uses explicitly verified owner-held OpenPGP public-key fingerprint, a private GPG home, the existing signer verifier, bounded encrypted payload and an exclusive output. Restore requires independent ciphertext SHA-256 and a new private directory; validates the recovered private signing operation against the trusted APK. Synthetic isolated sender/recipient qualification only. Never create a real recovery key automatically or store its private key on the same failure domain as the signing key. No approved owner recipient is currently enrolled; actual backup/upload and independent recovery remain open.
