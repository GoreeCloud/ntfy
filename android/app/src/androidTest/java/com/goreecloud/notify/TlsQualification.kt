package com.goreecloud.notify

import java.io.ByteArrayInputStream
import javax.net.ssl.SSLException
import java.security.KeyStore
import java.security.cert.CertificateFactory
import android.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

// Test APK only. Public ephemeral certificate, never an OS trust-store change.
// The production application contains no test trust override.
internal object TlsQualification {
    fun verify(requestedMode: String, port: Int, certificate: String) {
        val basic = requestedMode == "trusted-basic"
        val mode = if (basic) "trusted" else requestedMode
        require(mode in listOf("untrusted", "wrong-host", "trusted") && port in 1..65535)
        val previous = HttpsURLConnection.getDefaultSSLSocketFactory()
        try {
            if (mode != "untrusted") {
                val ca = CertificateFactory.getInstance("X.509").generateCertificate(
                    ByteArrayInputStream(Base64.decode(certificate, Base64.DEFAULT)))
                val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                    load(null)
                    setCertificateEntry("synthetic-fixture", ca)
                }
                val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                managers.init(trust)
                val context = SSLContext.getInstance("TLS")
                context.init(null, managers.trustManagers, null)
                HttpsURLConnection.setDefaultSSLSocketFactory(context.socketFactory)
            }
            val host = if (mode == "wrong-host") "localhost" else "127.0.0.1"
            val server = "https://$host:$port"
            val token = if (basic) NotifyApi.basicCredential("fixture", "synthetic password") else "synthetic-fixture-token"
            runBlocking {
                if (mode != "trusted") {
                    val failure = runCatching {
                        withTimeout(8000) { NotifyApi.stream(server, token, "alpha", "10m").first() }
                    }.exceptionOrNull()
                    check(failure is SSLException) { "TLS did not fail with a certificate/hostname error" }
                } else {
                    val snapshot = AccountTopics.fetch(server, token)
                    check(snapshot.names.toSet() == setOf("alpha","beta","gamma","delta","epsilon","zeta","redirect","denied","extra1","extra2","extra3","extra4","extra5","extra6","extra7"))
                    check(snapshot.otherCount == 1)
                    check(runCatching { AccountTopics.parse(server, """{"username":"*"}""") }.isFailure)
                    AccountTopics.add(server, token, "zz-added")
                    val added = AccountTopics.fetch(server, token)
                    check(added.names.size == 16 && "zz-added" in added.names)
                    AccountTopics.remove(server, token, added.subscriptions.single { it.topic == "zz-added" })
                    check(AccountTopics.fetch(server, token).names == snapshot.names)
                    val cursors = mutableMapOf<String, String>()
                    val seen = mutableSetOf<String>()
                    val online = mutableSetOf<String>()
                    val blocked = mutableSetOf<String>()
                    val expected = setOf("a1", "a2", "b1", "b2")
                    withTimeout(18000) {
                        NotifyApi.subscriptions(server, token, snapshot.names.joinToString(","), cursors)
                            .first { event ->
                                if (event.open) online.add(event.topic)
                                if (event.blocked) {
                                    check(event.rejectionCode == (if (event.topic == "redirect") 302 else 403))
                                    blocked.add(event.topic)
                                }
                                event.notice?.let { notice ->
                                    check(notice.tags == listOf("fixture", "backup"))
                                    check(notice.topic == "alpha" || notice.topic == "beta")
                                    check(notice.id in expected)
                                    if (seen.add(notice.id)) cursors[notice.topic] = notice.id
                                }
                                if (seen == expected && online.containsAll(snapshot.names.filter { it !in setOf("redirect","denied") }) &&
                                    blocked == setOf("redirect","denied")) {
                                    NotifyApi.publish(server, token, "beta", "Synthetic", "Native TLS publish", 4, "fixture,backup")
                                    true
                                } else false
                            }
                    }
                }
            }
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(previous)
        }
    }
}
