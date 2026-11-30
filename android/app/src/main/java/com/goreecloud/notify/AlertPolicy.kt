package com.goreecloud.notify

import java.time.Instant

internal object AlertPolicy {
    fun allows(notice: Notice, enabled: Boolean, muted: Set<String>, minimum: Int, startedAt: Long): Boolean =
        enabled && minimum in 1..5 && notice.priority >= minimum &&
            notice.topic !in muted &&
            (runCatching { Instant.parse(notice.createdAt).epochSecond }.getOrNull() ?: Long.MIN_VALUE) > startedAt
}

// One global generic OS alert per three seconds, without delaying or losing inbox entries.
internal class AlertThrottle {
    private var previous: Long? = null
    fun accept(nowMs: Long): Boolean {
        val last = previous
        if (last != null && nowMs - last < 3000) return false
        previous = nowMs
        return true
    }
}
