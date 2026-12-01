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
    @Test
    fun streamFramesAreBoundedAndRequireNewline() {
        val input = ByteArrayInputStream("one\r\ntwo\n".toByteArray())
        assertEquals("one", NotifyApi.readFrame(input))
        assertEquals("two", NotifyApi.readFrame(input))
        assertEquals(null, NotifyApi.readFrame(input))
        rejects { NotifyApi.readFrame(ByteArrayInputStream("partial".toByteArray())) }
        rejects { NotifyApi.readFrame(ByteArrayInputStream(ByteArray(65537) { 65 })) }
        assertEquals(65536, NotifyApi.readFrame(ByteArrayInputStream(ByteArray(65536) { 65 } + byteArrayOf(10)))!!.length)
    }
    @Test
    fun topicListsAreBoundedAndNeverValidPublishTargets() {
        assertEquals(listOf("alpha", "beta"), NotifyApi.topics("alpha, beta"))
        for (invalid in listOf("", "alpha,", "alpha,alpha", "alpha/other", "alpha,*",
            (1..17).joinToString(",") { "t$it" })) rejects { NotifyApi.topics(invalid) }
        rejects { NotifyApi.connect("https://notify.example.com", token, "alpha,beta", "/", "POST") }
    }
    @Test fun rejectsMalformedOriginsBeforeConnectionAndNormalizesValidOnes() {
        for (origin in listOf("https://", "https://example.com:", "https://example.com:0",
            "https://example.com:65536", "https://example.com/?", "https://example.com/#",
            "https://example.com/..", "https://example.com/\\evil", "https://example.com\n",
            "https://example.com//", "https://@example.com")) {
            assertFalse(origin, NotifyApi.validConnection(origin, token, "alpha"))
        }
        assertTrue(NotifyApi.validConnection("https://example.com:443/", token, "alpha,beta"))
        assertEquals("https://example.com:443", NotifyApi.validatedOrigin("https://example.com:443/", token, "alpha"))
        assertFalse(NotifyApi.validConnection("https://example.com", "bad token", "alpha"))
    }
    @Test fun usernamePasswordAndBearerAuthorization() {
        val basic = NotifyApi.basicCredential("fixture", "pass: word")
        assertEquals("Basic Zml4dHVyZTpwYXNzOiB3b3Jk", basic)
        assertEquals("fixture" to "pass: word", NotifyApi.basicParts(basic))
        assertEquals(basic, NotifyApi.authorization(basic))
        assertEquals("Bearer fixture-token", NotifyApi.authorization("fixture-token"))
        assertTrue(NotifyApi.validConnection("https://example.com", basic, "general"))
        assertFalse(NotifyApi.validConnection("http://example.com", basic, "general"))
        assertFalse(NotifyApi.validConnection("https://example.com", "Basic invalid", "general"))
        assertTrue(runCatching { NotifyApi.basicCredential("bad:user", "password") }.isFailure)
        assertTrue(runCatching { NotifyApi.basicCredential("fixture", "x".repeat(257)) }.isFailure)
        assertTrue(runCatching { NotifyApi.basicCredential("fixture", "bad\npassword") }.isFailure)
    }

    @Test fun rejectsOverLimitConnectionSentinelsWithoutNetwork() {
        val origin = "https://example.com"
        val validTopics = (1..16).joinToString(",") { "t" + it.toString().padStart(2, '0') + "x".repeat(61) }
        assertTrue(NotifyApi.validConnection(origin, "x".repeat(256), validTopics))
        assertFalse(NotifyApi.validConnection(origin, "x".repeat(257), validTopics))
        assertFalse(NotifyApi.validConnection("https://" + "a".repeat(2041), token, "alpha"))
        assertFalse(NotifyApi.validConnection(origin, token, "a".repeat(1101)))
    }

}
