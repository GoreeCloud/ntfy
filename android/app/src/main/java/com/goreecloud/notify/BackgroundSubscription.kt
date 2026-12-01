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
import kotlinx.coroutines.flow.collectLatest

// Process-local only. No credential or topic is placed in an Intent, disk,
// saved instance state, or notification. All mutations occur on the main thread.
internal object BackgroundSession {
    class Config(val server: String, val token: String, topic: String, val alerts: Boolean,
                 val mutedTopics: Set<String> = emptySet(), val alertMinimum: Int = 1,
                 val accountSync: Boolean = false) {
        private val mutableTopics = MutableStateFlow(topic)
        val topic: String get() = mutableTopics.value
        val topicChanges = mutableTopics.asStateFlow()
        fun replaceTopics(value: String) { mutableTopics.value = value }
    }
    data class State(val active: Boolean = false, val status: String = "Disconnected",
                     val messages: List<Notice> = emptyList(), val liveTopics: Set<String> = emptySet(),
                     val rejected: Map<String, Int> = emptyMap())
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private var startingOrRunning = false
    var config: Config? = null
        private set

    fun start(context: Context, value: Config): Boolean {
        if (startingOrRunning || config != null || !NotifyApi.validConnection(value.server, value.token, value.topic)) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        // Check an existing disabled channel before accepting a session or starting a service.
        if (manager.getNotificationChannel("notify_background")?.importance == NotificationManager.IMPORTANCE_NONE) return false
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

    fun update(status: String, messages: List<Notice> = mutable.value.messages,
               liveTopics: Set<String> = mutable.value.liveTopics, rejected: Map<String, Int> = mutable.value.rejected) {
        if (config != null) mutable.value = State(true, status, messages, liveTopics.toSet(), rejected.toMap())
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
    private var accountMonitor: Job? = null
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
            .setSmallIcon(R.drawable.gc_bell)
            .setContentTitle("NTFY")
            .setContentText("Private background subscription active")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop background", stop).build()).build()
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
        if (config.accountSync) accountMonitor = scope.launch {
            while (isActive && BackgroundSession.config === config) {
                delay(30_000)
                try {
                    val next = AccountTopics.fetch(config.server, config.token).names.take(AccountTopics.LIVE_LIMIT)
                    if (BackgroundSession.config !== config) break
                    config.replaceTopics(next.joinToString(","))
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* retain last confirmed topics; stream ACL still enforced */ }
            }
        }
        worker = scope.launch {
            val seen = LinkedHashSet<String>()
            val cursors = mutableMapOf<String, String>()
            val online = mutableSetOf<String>()
            val truncated = mutableSetOf<String>()
            val blocked = mutableMapOf<String, Int>()
            val start = java.time.Instant.now().epochSecond
            val throttle = AlertThrottle()
            config.topicChanges.collectLatest { list ->
                online.clear(); truncated.clear(); blocked.clear()
                val names = if (list.isEmpty()) emptyList() else NotifyApi.topics(list)
                val count = names.size
                cursors.keys.retainAll(names.toSet())
                seen.retainAll { key -> names.any { key.startsWith(it + ":") } }
                BackgroundSession.update("Background: syncing topics",
                    messages = BackgroundSession.state.value.messages.filter { it.topic in names },
                    liveTopics = emptySet(), rejected = emptyMap())
                if (names.isEmpty()) {
                    BackgroundSession.clear()
                    stopSelf()
                    return@collectLatest
                }
                NotifyApi.subscriptions(config.server, config.token, list, cursors).collect { event ->
                if (BackgroundSession.config !== config) return@collect
                if (event.open) {
                    online.add(event.topic)
                    if (event.truncated) truncated.add(event.topic)
                }
                if (event.disconnected) online.remove(event.topic)
                if (event.blocked) blocked[event.topic] = event.rejectionCode ?: 400
                val status = "Background: " + SubscriptionState.status(count, online, blocked, truncated.isNotEmpty())
                BackgroundSession.update(status, liveTopics = online, rejected = blocked)
                event.notice?.let { notice ->
                    if (seen.add(notice.topic + ":" + notice.id)) {
                        cursors[notice.topic] = notice.id
                        if (seen.size > 2048) seen.remove(seen.first())
                        BackgroundSession.update(status,
                            (listOf(notice) + BackgroundSession.state.value.messages).sortedByDescending { it.createdAt }.take(50))
                        if (AlertPolicy.allows(notice, config.alerts, config.mutedTopics, config.alertMinimum, start) &&
                            throttle.accept(android.os.SystemClock.elapsedRealtime()) &&
                            manager.areNotificationsEnabled()) {
                            manager.notify(1702, Notification.Builder(this@BackgroundSubscription, "notify_topics")
                                .setSmallIcon(R.drawable.gc_bell)
                                .setContentTitle("NTFY")
                                .setContentText("A new private notification is available.")
                                .setVisibility(Notification.VISIBILITY_PRIVATE)
                                .setContentIntent(open).setAutoCancel(true).build())
                        }
                    }
                }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        consentMonitor?.cancel()
        accountMonitor?.cancel()
        scope.cancel()
        BackgroundSession.serviceDestroyed()
        manager.cancel(1702)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
