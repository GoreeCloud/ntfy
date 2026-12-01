package com.goreecloud.notify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.BufferedInputStream
import java.net.URLEncoder
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URI
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

data class Notice(
    val id: String,
    val title: String,
    val body: String,
    val priority: Int,
    val createdAt: String,
    val topic: String = "",
    val tags: List<String> = emptyList()
)

object NotifyApi {
    const val MAX_TOPICS = 16
    const val MAX_TOPIC_LIST_CHARS = 1100
    private val topicPattern = Regex("^[a-zA-Z0-9_-]{1,64}$")
    internal fun topics(value: String): List<String> {
        require(value.length <= MAX_TOPIC_LIST_CHARS) { "Too many topic characters" }
        val names = value.split(',').map { it.trim() }
        require(names.size in 1..MAX_TOPICS && names.all { topicPattern.matches(it) } &&
            names.distinct().size == names.size) { "Enter 1–$MAX_TOPICS unique valid topics" }
        return names
    }
    private const val MAX_HISTORY_BYTES = 2 * 1024 * 1024

    // A bounded response reader avoids memory exhaustion from an endpoint
    // which ignores the requested history limit.
    internal fun readBounded(connection: HttpURLConnection): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        connection.inputStream.use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= MAX_HISTORY_BYTES) {
                    "History response exceeded its safe size limit"
                }
                output.write(buffer, 0, count)
            }
        }
        return output.toString(StandardCharsets.UTF_8.name())
    }

    // Existing saved bearer tokens remain compatible. A Basic value contains a
    // space, which was never valid in the old bearer-token schema.
    internal fun basicCredential(username: String, password: String): String {
        require(username.length in 1..128 && username.all { it.code in 33..126 && it != ':' })
        require(password.isNotEmpty() && password.toByteArray(Charsets.UTF_8).size <= 256 &&
            password.none { it.isISOControl() })
        return "Basic " + java.util.Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))
    }

    internal fun basicParts(value: String): Pair<String, String>? {
        if (!value.startsWith("Basic ")) return null
        require(value.length <= 522)
        val raw = java.util.Base64.getDecoder().decode(value.substring(6))
        val decoded = raw.toString(Charsets.UTF_8)
        val separator = decoded.indexOf(':')
        require(separator > 0)
        val parts = decoded.substring(0, separator) to decoded.substring(separator + 1)
        require(basicCredential(parts.first, parts.second) == value)
        return parts
    }

    internal fun authorization(value: String): String {
        if (basicParts(value) != null) return value
        require(value.length in 1..256 && value.all { it.code in 33..126 }) { "Invalid access token" }
        return "Bearer $value"
    }

    internal fun validatedOrigin(server: String, token: String, topic: String): String {
        require(server.length in 1..2048 && server.none { it.isWhitespace() || it.isISOControl() || it == '\\' })
        authorization(token)
        require(topicPattern.matches(topic)) { "Invalid single topic" }
        val base = runCatching { URI(server) }.getOrNull()
            ?: throw IllegalArgumentException("Invalid HTTPS origin")
        require(base.scheme == "https" && !base.host.isNullOrBlank() && base.rawUserInfo == null &&
            (base.rawPath.isEmpty() || base.rawPath == "/") && base.rawQuery == null && base.rawFragment == null &&
            (base.port == -1 || base.port in 1..65535) && !base.rawAuthority.endsWith(":")) {
            "Use an HTTPS server origin without a path, query or credentials"
        }
        return base.toASCIIString().trimEnd('/')
    }

    internal fun validConnection(server: String, token: String, topicList: String): Boolean =
        runCatching { validatedOrigin(server, token, topics(topicList).first()) }.isSuccess

    internal fun connect(
        server: String,
        token: String,
        topic: String,
        suffix: String,
        method: String
    ): HttpURLConnection {
        val base = validatedOrigin(server, token, topic)
        require(suffix.startsWith("/") && !suffix.startsWith("//") && '\\' !in suffix)
        val url = URL(base.toString().trimEnd('/') + suffix)
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 10_000
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("Authorization", authorization(token))
            setRequestProperty("Accept", "application/json")
        }
    }

    internal fun readFrame(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                require(buffer.size() == 0) { "Incomplete stream frame" }
                return null
            }
            if (b == 10) return buffer.toString(StandardCharsets.UTF_8.name()).trimEnd('\r')
            require(buffer.size() < 65536) { "Stream frame exceeded limit" }
            buffer.write(b)
        }
    }

    data class StreamEvent(val topic: String, val notice: Notice? = null, val open: Boolean = false,
                           val truncated: Boolean = false, val disconnected: Boolean = false,
                           val blocked: Boolean = false, val rejectionCode: Int? = null)

    // A single combined ntfy URL does not reliably give a cross-topic ID cursor.
    // One independently retried stream per admitted topic; callers commit the cursor
    // only after collecting the corresponding event.
    fun subscriptions(server: String, token: String, topicList: String,
                      cursors: Map<String, String>) = channelFlow {
        topics(topicList).forEach { name ->
            launch {
                var retry = 1000L
                while (isActive) {
                    try {
                        stream(server, token, name, cursors[name] ?: "10m").collect { event ->
                            if (event.notice != null) retry = 1000L
                            send(event)
                        }
                    } catch (e: SubscriptionBlocked) {
                        send(StreamEvent(name, disconnected = true, blocked = true, rejectionCode = e.code))
                        break
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* no private network details in logs */ }
                    send(StreamEvent(name, disconnected = true))
                    delay(retry)
                    retry = (retry * 2).coerceAtMost(30_000L)
                }
            }
        }
    }

    private class SubscriptionBlocked(val code: Int) : Exception()

    // The connection belongs to the collection. Cancellation disconnects it,
    // including when the activity leaves STARTED or the user disconnects.
    fun stream(server: String, token: String, topic: String, since: String) = callbackFlow {
        require(since == "10m" || Regex("^[A-Za-z0-9_-]{1,64}$").matches(since))
        val connection = connect(server, token, topic,
            "/$topic/json?since=" + URLEncoder.encode(since, "UTF-8"), "GET")
        connection.readTimeout = 90_000
        val worker = launch(Dispatchers.IO) {
            try {
                val code = connection.responseCode
                if (code in 300..399 || code in listOf(400, 401, 403, 404)) throw SubscriptionBlocked(code)
                require(code == 200) { "Subscription rejected" }
                var opened = false
                BufferedInputStream(connection.inputStream).use { input ->
                    while (true) {
                        val line = readFrame(input) ?: break
                        if (line.isBlank()) continue
                        val item = JSONObject(line)
                        if (item.optString("event") == "open") {
                            if (!opened && item.optString("topic") == topic) {
                                opened = true
                                send(StreamEvent(topic, open = true,
                                    truncated = connection.getHeaderField("X-Messages-Truncated") == "1"))
                            }
                            continue
                        }
                        if (!opened || item.optString("event") != "message" || item.optString("topic") != topic) continue
                        val id = item.optString("id")
                        if (!Regex("^[A-Za-z0-9_-]{1,64}$").matches(id)) continue
                        val time = item.optLong("time", -1)
                        if (time !in 0..253402300799L) continue
                        send(StreamEvent(topic, Notice(id, item.optString("title"), item.optString("message"),
                            item.optInt("priority", 3).coerceIn(1, 5), java.time.Instant.ofEpochSecond(time).toString(), item.optString("topic"), receivedTags(item))))
                    }
                }
                close()
            } catch (e: Exception) {
                close(e)
            } finally {
                connection.disconnect()
            }
        }
        awaitClose { worker.cancel(); connection.disconnect() }
    }.flowOn(Dispatchers.IO)

    private fun receivedTags(item: JSONObject): List<String> {
        val array = item.optJSONArray("tags") ?: return emptyList()
        return NoticeTags.receive((0 until minOf(array.length(), 32)).mapNotNull { array.opt(it) as? String })
    }

    suspend fun history(server: String, token: String, topic: String): List<Notice> =
        withContext(Dispatchers.IO) {
            val connection = connect(server, token, topic, "/$topic/json?poll=1&since=10m", "GET")
            try {
                val code = connection.responseCode
                require(code == 200) { "History request failed (HTTP $code)" }
                val response = readBounded(connection)
                response.lineSequence().filter { it.isNotBlank() }.map { JSONObject(it) }
                    .filter { it.optString("event") == "message" && it.optString("topic") == topic && it.optString("id").isNotBlank() }
                    .map { item ->
                    Notice(
                        id = item.getString("id"),
                        title = item.optString("title"),
                        body = item.optString("message"),
                        priority = item.optInt("priority", 3),
                        createdAt = java.time.Instant.ofEpochSecond(item.optLong("time")).toString(),
                        topic = item.optString("topic"),
                        tags = receivedTags(item)
                    )
                }.toList().distinctBy { it.id }.takeLast(50).asReversed()
            } finally {
                connection.disconnect()
            }
        }

    suspend fun publish(
        server: String,
        token: String,
        topic: String,
        title: String,
        body: String,
        priority: Int,
        tags: String = ""
    ) = withContext(Dispatchers.IO) {
        require(body.isNotBlank() && body.length <= 4096) { "Enter a message up to 4096 characters" }
        require(title.length <= 160 && priority in 1..5) { "Invalid title or priority" }
        val parsedTags = NoticeTags.parse(tags)
        val connection = connect(server, token, topic, "/", "POST")
        try {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            val payload = JSONObject()
                .put("title", title)
                .put("message", body)
                .put("topic", topic)
                .put("priority", priority)
                .apply { if (parsedTags.isNotEmpty()) put("tags", org.json.JSONArray(parsedTags)) }
                .toString()
            val bytes = payload.toByteArray(StandardCharsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            require(code == 200) { "Publish request failed (HTTP $code)" }
        } finally {
            connection.disconnect()
        }
    }
}
