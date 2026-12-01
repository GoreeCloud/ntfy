package com.goreecloud.notify

import org.junit.Assert.*
import org.junit.Test

class SubscriptionStateTest {
    @Test fun allRejectedIsNotConnected() {
        val result = SubscriptionState.status(1, emptySet(), mapOf("general" to 403), false)
        assertTrue(result.startsWith("Sign-in failed"))
        assertTrue(result.contains("Access denied (403)"))
        assertFalse(result.contains("connecting/retrying"))
    }

    @Test fun partialAccessAndRetryRemainDistinct() {
        val result = SubscriptionState.status(3, setOf("alpha"), mapOf("beta" to 401), false)
        assertTrue(result.startsWith("1/3 topics live"))
        assertTrue(result.contains("Authentication rejected (401)"))
        assertTrue(result.contains("connecting/retrying"))
        assertFalse(result.contains("Sign-in failed"))
    }

    @Test fun redirectIsNotAnAuthenticationSuccess() {
        assertTrue(SubscriptionState.status(1, emptySet(), mapOf("alpha" to 302), false)
            .contains("Unexpected server redirect"))
    }
}
