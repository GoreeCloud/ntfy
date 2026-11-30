# ntfy protocol and privacy boundaries

- GET /TOPIC/json?since=10m initially, then since=<last message ID>: bounded 64 KiB newline-delimited JSON frames, accept only matching message events, deduplicate a bounded set of 2048 IDs, display at most 50. Reconnect with 1–30s backoff, 90s read/idle timeout.
- POST /: JSON with topic, title, message, priority; HTTP 200 indicates acceptance.
- Authorization: Bearer access token. HTTPS only, no redirects; no credentials in URLs. Bounded history reads, no automatic attachments/actions, no persistent message history. Explicit connect/disconnect.
- Reference: https://docs.ntfy.sh/subscribe/api/ and https://docs.ntfy.sh/publish/.
- Android streams while STARTED; Linux while visible. Generic alerts exclude messages timestamped before or at session start; server clock skew can affect this heuristic. Replay truncation is surfaced when the server reports it. No background delivery, multiple topics, account sync, or guaranteed delivery. Cached replay can miss messages beyond retention.
- GoreeShield: consent and generic previews. Wardveil: TLS and bounded parsing. Mesh: direct ntfy API. Identity: ntfy ACL/token authorization only; GoreeCloud SSO pending. GoreeCloud UI: retained source-level token snapshots; visual and device acceptance pending.
- Prior source: local preserved worktrees dated 2026-11-25, no ntfy code import. GoreeCloud UI MIT source snapshot retained; Qt, Kotlin, AndroidX, Gradle have independent upstream licensing obligations.
