package com.goreecloud.notify

import org.junit.Assert.*
import org.junit.Test

class SessionInboxTest {
    private val first = Notice("same", "Synthetic", "Message", 3, "2026-12-03T09:00:00Z", "alpha")

    @Test fun replayAlreadyInRetainedInboxDoesNotProduceRowOrAlert() {
        val current = listOf(first)
        assertNull(SessionInbox.append(current, first.copy(body = "Replayed")))
        assertEquals(listOf(first), current)
    }

    @Test fun identicalIdsOnDifferentTopicsAreIndependent() {
        val other = first.copy(topic = "beta")
        val next = checkNotNull(SessionInbox.append(listOf(first), other))
        assertEquals(setOf(first, other), next.toSet())
        assertEquals(2, next.size)
    }

    @Test fun newMessagesRemainNewestFirstAndBounded() {
        val old = (0 until 50).map { index ->
            first.copy(id = "old$index", createdAt = "2026-12-03T08:${index.toString().padStart(2, '0')}:00Z")
        }
        val next = checkNotNull(SessionInbox.append(old, first))
        assertEquals(50, next.size)
        assertEquals(first, next.first())
        assertFalse(next.any { it.id == "old0" })
        assertEquals(50, next.map { InboxMarks.key(it) }.distinct().size)
    }
}
