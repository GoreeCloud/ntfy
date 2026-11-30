package com.goreecloud.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

class NotifyApiTest {
    private val token = "synthetic-test-only-token-01234567890123456789"

    private fun rejects(action: () -> Unit) {
        try {
            action()
            fail("invalid input was accepted")
        } catch (_: IllegalArgumentException) {
            // Expected: checked locally, before opening a network request.
        }
    }

    @Test
    fun refusesInsecureOriginsOrCredentialInjection() {
        val origins = listOf(
            "http://notify.example.com",
            "https://user@notify.example.com",
            "https://notify.example.com/base",
            "https://notify.example.com/?x=1",
            "https://notify.example.com/#fragment"
        )
        origins.forEach { origin ->
            rejects { NotifyApi.connect(origin, token, "system", "messages", "GET") }
        }
        rejects { NotifyApi.connect("https://notify.example.com", "", "system", "messages", "GET") }
        rejects { NotifyApi.connect("https://notify.example.com", "x".repeat(257), "system", "messages", "GET") }
        rejects { NotifyApi.connect("https://notify.example.com", "x".repeat(32) + "\n", "system", "messages", "GET") }
        rejects { NotifyApi.connect("https://notify.example.com", token, "../system", "messages", "GET") }
    }

    @Test
    fun keepsCredentialsOutOfUrlsAndRefusesRedirects() {
        val connection = NotifyApi.connect(
            "https://notify.example.com", token, "private", "/private/json?poll=1&since=10m", "GET"
        )
        try {
            assertFalse(connection.instanceFollowRedirects)
            assertTrue(connection.url.toString().endsWith("/private/json?poll=1&since=10m"))
            assertFalse(connection.url.toString().contains(token))
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun historyReaderEnforcesByteLimitWithNoNetwork() {
        fun fake(bytes: ByteArray): HttpURLConnection = object : HttpURLConnection(URL("https://example.com")) {
            override fun connect() {}
            override fun disconnect() {}
            override fun usingProxy(): Boolean = false
            override fun getInputStream(): InputStream = ByteArrayInputStream(bytes)
        }

        assertEquals("small", NotifyApi.readBounded(fake("small".toByteArray())))
        rejects { NotifyApi.readBounded(fake(ByteArray(2 * 1024 * 1024 + 1) { 65 })) }
        assertEquals(2 * 1024 * 1024, NotifyApi.readBounded(fake(ByteArray(2 * 1024 * 1024) { 65 })).length)
    }
}
