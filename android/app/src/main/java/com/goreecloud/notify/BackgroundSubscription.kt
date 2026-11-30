package com.goreecloud.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect

// Process-local only. No credential or topic is placed in an Intent, disk,
// saved instance state, or notification. All mutations occur on the main thread.
internal object BackgroundSession {
    class Config(val server: String, val token: String, val topic: String, val alerts: Boolean)
    data class State(val active: Boolean = false, val status: String = "Disconnected",
                     val messages: List<Notice> = emptyList())
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private var startingOrRunning = false
    var config: Config? = null
        private set

    fun start(context: Context, value: Config): Boolean {
        if (startingOrRunning || config != null) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false
        if (!context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) return false
        startingOrRunning = true
        config = value
        mutable.value = State(active = true, status = "Starting background subscription")
        return try {
            ContextCompat.startForegroundService(context, Intent(context, BackgroundSubscription::class.java))
            true
        } catch (_: Exception) {
            startingOrRunning = false
            clear()
            false
        }
    }

    fun update(status: String, messages: List<Notice> = mutable.value.messages) {
        if (config != null) mutable.value = State(true, status, messages)
    }

    fun clear() {
        config = null
        mutable.value = State()
    }

    fun serviceDestroyed() {
        clear()
        startingOrRunning = false
    }

    fun stop(context: Context) {
        clear()
        if (!context.stopService(Intent(context, BackgroundSubscription::class.java))) startingOrRunning = false
    }
}

class BackgroundSubscription : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var worker: Job? = null
    private var consentMonitor: Job? = null
    private val manager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "com.goreecloud.notify.STOP") {
            BackgroundSession.clear()
            stopSelf()
            return START_NOT_STICKY
        }
        val config = BackgroundSession.config
        if (config == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker != null) return START_NOT_STICKY
        manager.createNotificationChannel(NotificationChannel("notify_background", "Background subscription",
            NotificationManager.IMPORTANCE_LOW).apply {
            description = "Visible while your private subscription is running"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        manager.createNotificationChannel(NotificationChannel("notify_topics", "Topic activity",
            NotificationManager.IMPORTANCE_DEFAULT))
        val channel = manager.getNotificationChannel("notify_background")
        if (!manager.areNotificationsEnabled() || channel.importance == NotificationManager.IMPORTANCE_NONE) {
            BackgroundSession.clear()
            stopSelf()
            return START_NOT_STICKY
        }
        val pendingFlags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), pendingFlags)
        val stop = PendingIntent.getService(this, 2,
            Intent(this, BackgroundSubscription::class.java).setAction("com.goreecloud.notify.STOP"), pendingFlags)
        val foreground = Notification.Builder(this, "notify_background")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("GoreeCloud Notify")
            .setContentText("Private background subscription active")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Disconnect", stop).build()).build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(1701, foreground, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(1701, foreground)
            }
        } catch (_: Exception) {
            BackgroundSession.clear()
            stopSelf()
            return START_NOT_STICKY
        }
        consentMonitor = scope.launch {
            while (isActive) {
                val visible = manager.areNotificationsEnabled() &&
                    (manager.getNotificationChannel("notify_background")?.importance ?: NotificationManager.IMPORTANCE_NONE) != NotificationManager.IMPORTANCE_NONE
                if (!visible) {
                    BackgroundSession.clear()
                    worker?.cancel()
                    stopSelf()
                    break
                }
                delay(3000)
            }
        }
        worker = scope.launch {
            val seen = LinkedHashSet<String>()
            var cursor = "10m"
            var retry = 1000L
            val start = java.time.Instant.now().epochSecond
            while (isActive && BackgroundSession.config === config) {
                try {
                    NotifyApi.stream(config.server, config.token, config.topic, cursor).collect { event ->
                        if (BackgroundSession.config !== config) return@collect
                        if (event.open) BackgroundSession.update(if (event.truncated)
                            "Background live · older history truncated" else "Background live")
                        event.notice?.let { notice ->
                            retry = 1000
                            if (seen.add(notice.id)) {
                                cursor = notice.id
                                if (seen.size > 2048) seen.remove(seen.first())
                                BackgroundSession.update("Background live",
                                    (listOf(notice) + BackgroundSession.state.value.messages).take(50))
                                if (config.alerts && java.time.Instant.parse(notice.createdAt).epochSecond > start &&
                                    manager.areNotificationsEnabled()) {
                                    manager.notify(1702, Notification.Builder(this@BackgroundSubscription, "notify_topics")
                                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                                        .setContentTitle("GoreeCloud Notify")
                                        .setContentText("A new private notification is available.")
                                        .setVisibility(Notification.VISIBILITY_PRIVATE)
                                        .setContentIntent(open).setAutoCancel(true).build())
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* do not log private network details */ }
                BackgroundSession.update("Background disconnected · reconnecting")
                delay(retry)
                retry = (retry * 2).coerceAtMost(30_000L)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        consentMonitor?.cancel()
        scope.cancel()
        BackgroundSession.serviceDestroyed()
        manager.cancel(1702)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
