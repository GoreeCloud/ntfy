# ntfy protocol and privacy boundaries

- GET /TOPIC/json?poll=1&since=10m: newline-delimited JSON, accept only matching message events, deduplicate IDs, display at most 50.
- POST /: JSON with topic, title, message, priority; HTTP 200 indicates acceptance.
- Authorization: Bearer access token. HTTPS only, no redirects; no credentials in URLs. Bounded history reads, no automatic attachments/actions, no persistent message history. Explicit connect/disconnect.
- Reference: https://docs.ntfy.sh/subscribe/api/ and https://docs.ntfy.sh/publish/.
- Android polls while STARTED; Linux while visible. No background delivery, replay cursor, multiple topics, account sync, or guaranteed delivery. Time-window polling may miss messages.
- GoreeShield: consent and generic previews. Wardveil: TLS and bounded parsing. Mesh: direct ntfy API. Identity: ntfy ACL/token authorization only; GoreeCloud SSO pending. GoreeCloud UI: retained source-level token snapshots; visual and device acceptance pending.
- Prior source: local preserved worktrees dated 2026-11-25, no ntfy code import. GoreeCloud UI MIT source snapshot retained; Qt, Kotlin, AndroidX, Gradle have independent upstream licensing obligations.
