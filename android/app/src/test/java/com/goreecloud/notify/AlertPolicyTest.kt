package com.goreecloud.notify

import org.junit.Assert.*
import org.junit.Test

class AlertPolicyTest {
    private val notice = Notice("id", "Synthetic", "Message", 4, "1970-01-01T00:01:40Z", "alpha")

    @Test fun consentMutePriorityAndReplayAreIndependent() {
        assertTrue(AlertPolicy.allows(notice, true, emptySet(), 4, 99))
        assertFalse(AlertPolicy.allows(notice, false, emptySet(), 1, 99))
        assertFalse(AlertPolicy.allows(notice, true, setOf("alpha"), 1, 99))
        assertTrue(AlertPolicy.allows(notice, true, setOf("beta"), 1, 99))
        assertFalse(AlertPolicy.allows(notice, true, emptySet(), 5, 99))
        assertFalse(AlertPolicy.allows(notice, true, emptySet(), 1, 100))
        assertFalse(AlertPolicy.allows(notice.copy(createdAt = "invalid"), true, emptySet(), 1, 99))
    }

    @Test fun throttleUsesElapsedTimeAndAllowsBoundary() {
        val gate = AlertThrottle()
        assertTrue(gate.accept(0))
        assertFalse(gate.accept(2999))
        assertTrue(gate.accept(3000))
        assertFalse(gate.accept(3001))
        assertTrue(gate.accept(6000))
    }
}
