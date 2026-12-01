package com.goreecloud.notify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

internal data class AccountSubscription(val baseUrl: String, val topic: String)
internal data class AccountTopicSnapshot(val subscriptions: List<AccountSubscription>, val otherCount: Int) {
    val names: List<String> get() = subscriptions.map { it.topic }.distinct().sorted()
}
internal class AccountTopicFailure(val code: Int) : Exception("Account request failed (HTTP $code)")

// Account preferences are the shared source of truth, not the server's ACL or
// the local subscription list. Never forward credentials to a returned URL.
internal object AccountTopics {
    const val LIVE_LIMIT = NotifyApi.MAX_TOPICS
    private const val PATH = "/v1/account"
    private const val SUBSCRIPTION = "/v1/account/subscription"
    private fun origin(value: String): Triple<String, String, Int>? = runCatching {
        val normalized = NotifyApi.validatedOrigin(value, "validation-only", "general")
        val u = URI(normalized)
        Triple(u.scheme, u.host.lowercase(java.util.Locale.ROOT), if (u.port == -1) 443 else u.port)
    }.getOrNull()

    fun parse(server: String, body: String): AccountTopicSnapshot {
        val expected = requireNotNull(origin(server))
        val json = JSONObject(body)
        val username = json.opt("username") as? String
        require(!username.isNullOrBlank() && username != "*")
        val list = if (json.has("subscriptions") && !json.isNull("subscriptions"))
            json.getJSONArray("subscriptions") else org.json.JSONArray()
        require(list.length() <= 512)
        val local = mutableListOf<AccountSubscription>()
        var other = 0
        for (i in 0 until list.length()) {
            val item = list.getJSONObject(i)
            val base = item.getString("base_url")
            val topic = item.getString("topic")
            require(base.length <= 2048 && topic.length <= 256)
            if (origin(base) == expected &&
                runCatching { NotifyApi.topics(topic) == listOf(topic) }.getOrDefault(false)) {
                local.add(AccountSubscription(base, topic))
            } else other++
        }
        return AccountTopicSnapshot(local.distinct(), other)
    }

    suspend fun fetch(server: String, token: String): AccountTopicSnapshot = withContext(Dispatchers.IO) {
        val c = NotifyApi.connect(server, token, "general", PATH, "GET")
        try {
            val code = c.responseCode
            if (code != 200) throw AccountTopicFailure(code)
            parse(server, NotifyApi.readBounded(c))
        } finally { c.disconnect() }
    }

    suspend fun add(server: String, token: String, topic: String) = withContext(Dispatchers.IO) {
        require(NotifyApi.topics(topic) == listOf(topic))
        val base = NotifyApi.validatedOrigin(server, token, topic)
        val c = NotifyApi.connect(server, token, topic, SUBSCRIPTION, "POST")
        try {
            val bytes = JSONObject().put("base_url", base).put("topic", topic).toString().toByteArray(Charsets.UTF_8)
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            if (code != 200 && code != 409) throw AccountTopicFailure(code)
        } finally { c.disconnect() }
    }

    suspend fun remove(server: String, token: String, subscription: AccountSubscription) = withContext(Dispatchers.IO) {
        require(origin(subscription.baseUrl) == origin(server) && origin(server) != null)
        require(NotifyApi.topics(subscription.topic) == listOf(subscription.topic))
        val c = NotifyApi.connect(server, token, subscription.topic, SUBSCRIPTION, "DELETE")
        try {
            c.setRequestProperty("X-BaseURL", subscription.baseUrl)
            c.setRequestProperty("X-Topic", subscription.topic)
            val code = c.responseCode
            if (code !in 200..299) throw AccountTopicFailure(code)
        } finally { c.disconnect() }
    }
}
