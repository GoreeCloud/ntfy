# Notify Android native interface refresh

2026-11-30: screenshot-led correction of overlapping status/gesture bars and the single scrolling connection/publish/inbox form.

Design authority: [GoreeCloud UI Android contract](https://github.com/GoreeCloud/gc-ui/blob/cc3e1042dcb13a1c821661ba232c734f230237b6/docs/ANDROID_MATERIAL3_EXPRESSIVE.md). Source-level theme, generated palettes and floating navigation imported from that exact revision; Android vector adaptations of its original bell, list, plus and settings glyphs retain the canonical geometry. MIT attribution is retained in docs/gc-ui-MIT.txt. Compatibility: attempted Material 3 1.5.0 build failed AAR metadata requirements (compile SDK 37 and AGP 9.1+). Retain existing 1.4.0, canonical theme/container roles and floating navigation; omit unavailable MotionScheme API. Full Expressive toolchain migration remains pending. No full compliance claim.

Inbox is the default destination, with explicit setup when disconnected, an empty state, notification cards, and optional filters. Topics lists configured subscriptions (not a server-side directory); Compose has a dedicated editor; Settings groups connection, explicitly encrypted profile and notification privacy controls. All connection, inbox, draft, profile and lifecycle state remain above navigation. Navigation state alone can be restored; token, messages and drafts are not added to persisted instance state. No automatic connection, token provisioning, or new server request is introduced. The displayed GoreeCloud server is a placeholder, not a default connection. No changes to Linux transport or production service.

Edge-to-edge activity uses safe drawing insets, shared floating navigation with bottom gesture padding, horizontal cutout insets and IME-aware resizing. Route content is separately scrollable, bounded in width for larger displays. Manual acceptance must check all four destinations, actual status/gesture clearance, keyboard, landscape, larger text, dark appearance, TalkBack, and connection/publish/profile behaviors; no full device or tablet acceptance claim from source alone.

Founder direction, 2026-11-30: do not default applications to purple. Notify explicitly uses the existing Lagoon palette on Android and Linux, not a new universal brand hue. Iris remains a valid optional palette in the shared design system. Existing semantic roles and light/dark behavior are preserved.

## Stable refinement scope — 2026-12-03

NTFY is the existing ntfy client, not the independent GoreeCloud Notify replacement. Founder direction: preserve the existing design and prioritize polish, accessibility, reliability and stability. Defer major redesign and unrelated feature expansion until Stable.

The compact shared header replaces the duplicated screen heading and keeps connection diagnostics visible. At small content widths, larger font scales or long status messages it stacks. Inbox search retains its expanded/collapsed state. Topic removal and mute actions expose the specific topic to accessibility services. Publish, filter and alert priority controls retain the existing 1–5 wire values and use the same named priority mapping as message details; no transport or privacy-policy change.

Acceptance: exercise all four destinations at normal and enlarged font scales, verify status/title/search visibility without overlap, inspect topic-specific accessibility labels and disabled actions, verify the five priority values, and test TalkBack traversal and touch targets on a physical device. Emulator or JVM results are not physical-device acceptance. Preserve the existing Preview and release gates; no Stable claim until qualified.
