package com.goreecloud.notify

// A requested session is not evidence of authenticated topic access.
internal object SubscriptionState {
    fun reason(code: Int): String = when (code) {
        401 -> "Authentication rejected (401)"
        403 -> "Access denied (403): credentials or topic permission"
        in 300..399 -> "Unexpected server redirect"
        else -> "Subscription rejected (HTTP $code)"
    }

    fun status(total: Int, live: Set<String>, rejected: Map<String, Int>, truncated: Boolean): String {
        val prefix = if (live.isEmpty() && rejected.size == total && total > 0)
            "Sign-in failed" else "${live.size}/$total topics live"
        val detail = rejected.values.distinct().joinToString("; ") { reason(it) }
        return prefix + (if (detail.isNotEmpty()) " · $detail" else "") +
            (if (live.size + rejected.size < total) " · connecting/retrying" else "") +
            (if (truncated) " · older history truncated" else "")
    }
}
