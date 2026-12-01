package com.goreecloud.notify

import android.app.Instrumentation
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import android.util.Base64

// Preview instrumentation only. No changes to device permission or trust stores.
internal object BackgroundQualification {
    private fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        error(label)
    }

    fun verify(instrument: Instrumentation, port: Int, certificate: String) {
        require(port in 1..65535)
        val context = instrument.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        check(manager.areNotificationsEnabled()) { "Notification consent unavailable" }
        val old = HttpsURLConnection.getDefaultSSLSocketFactory()
        val ca = CertificateFactory.getInstance("X.509").generateCertificate(
            ByteArrayInputStream(Base64.decode(certificate, Base64.DEFAULT)))
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("synthetic-fixture", ca)
        }
        val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        managers.init(trust)
        val ssl = SSLContext.getInstance("TLS").apply { init(null, managers.trustManagers, null) }
        val config = BackgroundSession.Config("https://127.0.0.1:$port", "synthetic-fixture-token", "background", false)
        var activity: android.app.Activity? = null
        fun onMain(block: () -> Unit) = instrument.runOnMainSync(block)
        fun launchActivity() = instrument.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            HttpsURLConnection.setDefaultSSLSocketFactory(ssl.socketFactory)
            check(!BackgroundSession.state.value.active)
            activity = launchActivity()
            onMain {
                check(!BackgroundSession.start(context, BackgroundSession.Config("http://127.0.0.1:$port", "synthetic", "background", false)))
                check(BackgroundSession.start(context, config))
                check(!BackgroundSession.start(context, config))
            }
            await("foreground notification absent") { manager.activeNotifications.any { it.id == 1701 } }
            val notification = manager.activeNotifications.single { it.id == 1701 }.notification
            check(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
            check(notification.visibility == Notification.VISIBILITY_PRIVATE)
            check(notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString() == "Private background subscription active")
            check(notification.actions.size == 1 && notification.actions[0].title.toString() == "Stop background")
            // Finish activity, not the service. The fixture delays the first message.
            onMain { activity?.finish() }
            await("activity did not finish") { activity?.isDestroyed == true }
            await("background live message absent") {
                BackgroundSession.state.value.messages.any { it.id == "bg1" && it.topic == "background" }
            }
            check(BackgroundSession.state.value.active)
            notification.actions[0].actionIntent.send()
            await("notification disconnect failed") {
                !BackgroundSession.state.value.active && manager.activeNotifications.none { it.id == 1701 || it.id == 1702 }
            }
            onMain { check(BackgroundSession.config == null && BackgroundSession.state.value.messages.isEmpty()) }
            activity = launchActivity()
            onMain { check(BackgroundSession.start(context, config)) }
            await("second service start failed") { manager.activeNotifications.any { it.id == 1701 } }
            onMain { BackgroundSession.stop(context) }
            await("explicit stop failed") { !BackgroundSession.state.value.active && manager.activeNotifications.none { it.id == 1701 } }
            SystemClock.sleep(3500)
            check(!BackgroundSession.state.value.active && manager.activeNotifications.none { it.id == 1701 })
            onMain { check(BackgroundSession.config == null && BackgroundSession.state.value.messages.isEmpty()) }
        } finally {
            onMain {
                BackgroundSession.stop(context)
                activity?.finish()
            }
            HttpsURLConnection.setDefaultSSLSocketFactory(old)
        }
    }
}
