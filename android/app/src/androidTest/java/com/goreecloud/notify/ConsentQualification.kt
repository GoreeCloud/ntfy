package com.goreecloud.notify

import android.app.Instrumentation
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import android.os.Build

// A separate throwaway application ID only. Never alters Preview permission or profile.
internal object ConsentQualification {
    fun verify(instrument: Instrumentation, mode: String) {
        val context = instrument.targetContext
        check(context.packageName == "com.goreecloud.notify.qualification" && Build.VERSION.SDK_INT >= 33)
        val manager = context.getSystemService(NotificationManager::class.java)
        val config = BackgroundSession.Config("https://127.0.0.1:1", "synthetic-consent-only", "qualification", false)
        check(!BackgroundSession.state.value.active && BackgroundSession.config == null)
        var activity: android.app.Activity? = null
        try {
            if (mode == "channel-blocked") {
                check(manager.areNotificationsEnabled())
                manager.createNotificationChannel(android.app.NotificationChannel("notify_background",
                    "Synthetic disabled channel", NotificationManager.IMPORTANCE_NONE))
                check(manager.getNotificationChannel("notify_background").importance == NotificationManager.IMPORTANCE_NONE)
                instrument.runOnMainSync { check(!BackgroundSession.start(context, config)) }
                check(!BackgroundSession.state.value.active && BackgroundSession.config == null)
                check(manager.activeNotifications.none { it.id == 1701 || it.id == 1702 })
            } else if (mode == "consent-denied" || mode == "consent-cleared") {
                if (mode == "consent-denied") {
                    check(!manager.areNotificationsEnabled())
                    instrument.runOnMainSync { check(!BackgroundSession.start(context, config)) }
                }
                check(!BackgroundSession.state.value.active && BackgroundSession.config == null)
                check(manager.activeNotifications.none { it.id == 1701 || it.id == 1702 })
            } else {
                check(mode == "consent-active" && manager.areNotificationsEnabled())
                activity = instrument.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                instrument.runOnMainSync { check(BackgroundSession.start(context, config)) }
                val deadline = SystemClock.elapsedRealtime() + 10000
                while (manager.activeNotifications.none { it.id == 1701 } && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100)
                check(manager.activeNotifications.any { it.id == 1701 })
                // Host revokes permission or force-stops this isolated package while the service is active.
                println("CONSENT_FIXTURE_ACTIVE")
                System.out.flush()
                SystemClock.sleep(20000)
                error("Host did not interrupt isolated process")
            }
        } finally {
            instrument.runOnMainSync { BackgroundSession.stop(context); activity?.finish() }
        }
    }
}
