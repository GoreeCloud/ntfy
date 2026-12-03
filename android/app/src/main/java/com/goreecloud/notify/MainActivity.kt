package com.goreecloud.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.content.Intent
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.goreecloud.ui.material3.GoreeCloudExpressiveTheme
import com.goreecloud.ui.material3.GoreeAccent
import com.goreecloud.ui.material3.GoreeDestination
import com.goreecloud.ui.material3.GoreeFloatingNavigationBar
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("notify_topics", "Topic activity", NotificationManager.IMPORTANCE_DEFAULT)
        )
        setContent {
            GoreeCloudExpressiveTheme(accent = GoreeAccent.Lagoon) {
                NotifyScreen(onNewMessage = {
                    if (Build.VERSION.SDK_INT < 33 ||
                        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                            == PackageManager.PERMISSION_GRANTED
                    ) {
                        val notice = Notification.Builder(this, "notify_topics")
                            .setSmallIcon(R.drawable.gc_bell)
                            .setContentTitle("NTFY")
                            .setContentText("A new private notification is available.")
                            .setVisibility(Notification.VISIBILITY_PRIVATE)
                            .setAutoCancel(true)
                            .build()
                        manager.notify(1702, notice)
                    }
                })
            }
        }
    }
}

@Composable
private fun NotifyScreen(onNewMessage: () -> Unit) {
    val context = LocalContext.current
    val profileStore = remember(context.applicationContext) { ProfileStore(context.applicationContext) }
    val loginStore = remember(context.applicationContext) { ProfileStore(context.applicationContext, "active-login") }
    var restoringLogin by remember { mutableStateOf(true) }
    var savedLogin by remember { mutableStateOf(false) }
    var loginStoreError by remember { mutableStateOf("") }
    var profileBusy by remember { mutableStateOf(false) }
    val loginBusy = restoringLogin || profileBusy
    var profileAction by remember { mutableStateOf("") }
    val background by BackgroundSession.state.collectAsState()
    var server by remember { mutableStateOf(BackgroundSession.config?.server ?: "https://ntfy.goreecloud.com") }
    val initialCredential = remember { BackgroundSession.config?.token.orEmpty() }
    val initialBasic = remember { NotifyApi.basicParts(initialCredential) }
    var passwordMode by remember { mutableStateOf(initialBasic != null || initialCredential.isEmpty()) }
    var username by remember { mutableStateOf(initialBasic?.first.orEmpty()) }
    var password by remember { mutableStateOf(initialBasic?.second.orEmpty()) }
    var accessToken by remember { mutableStateOf(if (initialBasic == null) initialCredential else "") }
    val token = if (passwordMode) runCatching { NotifyApi.basicCredential(username, password) }.getOrDefault("") else accessToken.takeIf { it.all { c -> c.code in 33..126 } }.orEmpty()
    fun clearCredentials() { username = ""; password = ""; accessToken = "" }
    fun loadCredential(value: String) {
        val basic = NotifyApi.basicParts(value)
        clearCredentials()
        passwordMode = basic != null
        if (basic != null) { username = basic.first; password = basic.second } else accessToken = value
    }
    var topic by remember { mutableStateOf(BackgroundSession.config?.topic ?: "general") }
    val localTopics = remember(topic) { runCatching { NotifyApi.topics(topic) }.getOrDefault(emptyList()) }
    var accountTopics by remember { mutableStateOf<AccountTopicSnapshot?>(null) }
    var accountUnsupported by remember { mutableStateOf(false) }
    var syncStatus by remember { mutableStateOf("Account topics not synchronized") }
    var syncBusy by remember { mutableStateOf(false) }
    var syncRefresh by remember { mutableIntStateOf(0) }
    var pendingRemoval by remember { mutableStateOf<String?>(null) }
    val syncLock = remember { Mutex() }
    val subscribed = accountTopics?.names ?: if (accountUnsupported) localTopics else emptyList()
    val streamTopics = subscribed.take(AccountTopics.LIVE_LIMIT)
    val streamList = streamTopics.joinToString(",")
    var publishTopic by remember(streamList) { mutableStateOf("") }
    var filterTopic by remember(streamList) { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var draftTags by remember { mutableStateOf("") }
    var newTopic by remember { mutableStateOf("") }
    val validTags = remember(draftTags) { runCatching { NoticeTags.parse(draftTags) }.isSuccess }
    var priority by remember { mutableIntStateOf(3) }
    var status by remember { mutableStateOf(BackgroundSession.state.value.takeIf { it.active }?.status ?: "Connect to your private notification server") }
    var messages by remember { mutableStateOf<List<Notice>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var minimumPriority by remember { mutableIntStateOf(1) }
    var marks by remember { mutableStateOf(InboxMarks()) }
    var inboxMode by remember { mutableStateOf("All") }
    var selectedNoticeKey by remember { mutableStateOf<String?>(null) }
    val selectedNotice = messages.firstOrNull { InboxMarks.key(it) == selectedNoticeKey }
    LaunchedEffect(messages, selectedNoticeKey) {
        if (selectedNoticeKey != null && selectedNotice == null) selectedNoticeKey = null
    }
    LaunchedEffect(messages) { marks = marks.retain(messages) }
    val unreadCount = messages.count { InboxMarks.key(it) !in marks.read }
    val filtered = remember(messages, search, minimumPriority, filterTopic, marks, inboxMode) {
        marks.filter(InboxFilter.apply(messages, search, minimumPriority).filter { filterTopic.isEmpty() || it.topic == filterTopic }, inboxMode)
    }
    var sending by remember { mutableStateOf(false) }
    var publishJob by remember { mutableStateOf<Job?>(null) }
    var sessionEpoch by remember { mutableLongStateOf(0L) }
    var publishStatus by remember { mutableStateOf("") }
    fun clearSessionDraft() {
        marks = InboxMarks(); inboxMode = "All"; selectedNoticeKey = null
        sessionEpoch++
        publishJob?.cancel()
        publishJob = null
        sending = false
        title = ""; body = ""; draftTags = ""; priority = 3; publishStatus = ""
    }
    var connected by remember { mutableStateOf(BackgroundSession.config != null) }
    var backgroundEnabled by remember { mutableStateOf(BackgroundSession.config != null) }
    // App-session-only GoreeShield consent, independent of OS permission.
    var alertsEnabled by remember { mutableStateOf(BackgroundSession.config?.alerts ?: false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val valid = remember(server, token, topic) { NotifyApi.validConnection(server, token, topic) }
    val requested = !restoringLogin && connected && valid
    var foregroundLive by remember { mutableStateOf(emptySet<String>()) }
    var foregroundRejected by remember { mutableStateOf(emptyMap<String, Int>()) }
    val liveTopics = (if (!requested) emptySet() else if (backgroundEnabled) background.liveTopics else foregroundLive).intersect(streamTopics.toSet())
    val rejected = (if (!requested) emptyMap() else if (backgroundEnabled) background.rejected else foregroundRejected).filterKeys { it in streamTopics }
    val ready = requested && liveTopics.isNotEmpty()
    val failed = requested && streamTopics.isNotEmpty() && rejected.size == streamTopics.size


    // Live subscription while STARTED. Keep only bounded session memory.
    var mutedTopics by remember(topic) { mutableStateOf(BackgroundSession.config?.mutedTopics ?: emptySet<String>()) }
    var alertMinimum by remember { mutableIntStateOf(BackgroundSession.config?.alertMinimum ?: 1) }
    val foregroundManager = context.getSystemService(NotificationManager::class.java)
    // Only an explicitly initiated, server-accepted login is remembered.
    // Reopening the app restores that login, not the optional manual profile.
    // Background reception and alert consent are never restored automatically.
    LaunchedEffect(Unit) {
        try {
            val saved = withContext(Dispatchers.IO) { loginStore.loadOrNull() }
            if (saved != null && BackgroundSession.config == null) {
                server = saved.server
                loadCredential(saved.token)
                topic = saved.topics
                savedLogin = true
                connected = true
                status = "Restoring saved login…"
            } else if (saved != null) {
                val current = BackgroundSession.config
                savedLogin = current != null && current.server == saved.server && current.token == saved.token
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) {
            loginStoreError = "Saved login unavailable. Clear it in Settings and sign in again."
        } finally {
            restoringLogin = false
        }
    }
    // Complete the bounded atomic write once started, even if the activity
    // is recreated; do not permit another connection operation during it.
    val liveForRemembering by rememberUpdatedState(ready || accountTopics != null)
    LaunchedEffect(connected, server, token, topic, restoringLogin) {
        if (!restoringLogin && connected && !savedLogin && loginStoreError.isEmpty()) {
            snapshotFlow { liveForRemembering }.first { it }
            val candidate = ConnectionProfile(server, token, topic)
            profileBusy = true
            try {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { loginStore.save(candidate) }
                savedLogin = true
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) {
                loginStoreError = "Could not securely remember login. You are connected for this session only."
            } finally { profileBusy = false }
        }
    }

    // Poll the native account endpoint on start/resume and every 30 seconds.
    // A failed fetch never clears the last confirmed snapshot or uploads local defaults.
    LaunchedEffect(server, token, requested, lifecycle, syncRefresh) {
        if (!requested) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                syncLock.withLock {
                    try {
                        val next = AccountTopics.fetch(server, token)
                        accountTopics = next
                        accountUnsupported = false
                        syncStatus = "Synced with your account"
                        if (backgroundEnabled) BackgroundSession.config?.replaceTopics(next.names.take(AccountTopics.LIVE_LIMIT).joinToString(","))
                        if (next.names.isEmpty()) status = "Signed in · no account topics"
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: AccountTopicFailure) {
                        if (accountTopics == null && e.code in listOf(404,405)) accountUnsupported = true
                        if (accountTopics == null && !accountUnsupported) status = SubscriptionState.reason(e.code)
                        syncStatus = if (accountUnsupported) "Account sync unavailable · local topics only"
                            else "Account sync rejected (HTTP ${e.code}) · retrying"
                    } catch (_: Exception) { syncStatus = "Account sync unavailable · retrying" }
                }
                delay(30_000)
            }
        }
    }
    fun changeAccountTopic(name: String, remove: Boolean) {
        val snapshot = accountTopics ?: return
        if (!requested || syncBusy || loginBusy) return
        val epoch = sessionEpoch
        val origin = server
        val credential = token
        syncBusy = true
        scope.launch {
            try {
                syncLock.withLock {
                    if (epoch != sessionEpoch) return@withLock
                    if (remove) {
                        snapshot.subscriptions.filter { it.topic == name }.forEach { AccountTopics.remove(origin, credential, it) }
                    } else AccountTopics.add(origin, credential, name)
                    val next = AccountTopics.fetch(origin, credential)
                    if (epoch == sessionEpoch) {
                        accountTopics = next
                        if (backgroundEnabled) BackgroundSession.config?.replaceTopics(next.names.take(AccountTopics.LIVE_LIMIT).joinToString(","))
                        syncStatus = if ((name in next.names) != remove) "Synced with your account" else "Change not confirmed · refresh"
                        if (!remove && name in next.names) newTopic = ""
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { if (epoch == sessionEpoch) syncStatus = "Change unconfirmed · refresh before retrying" }
            finally { syncBusy = false; if (epoch == sessionEpoch) syncRefresh++ }
        }
    }

    LaunchedEffect(connected, alertsEnabled, backgroundEnabled) {
        if (BackgroundSession.config == null && (!connected || !alertsEnabled || backgroundEnabled)) {
            foregroundManager.cancel(1702)
        }
    }
    val foregroundAlerts by rememberUpdatedState(alertsEnabled)
    val foregroundMuted by rememberUpdatedState(mutedTopics)
    val foregroundMinimum by rememberUpdatedState(alertMinimum)
    LaunchedEffect(background, backgroundEnabled, restoringLogin) {
        if (!restoringLogin && backgroundEnabled && connected) {
            if (!background.active) {
                // Stopping delivery or revoking notification permission is not sign-out.
                backgroundEnabled = false
                alertsEnabled = false
                status = "Background stopped · reconnecting in app"
            } else {
                messages = background.messages.filter { it.topic in streamTopics }
                status = background.status
            }
        }
    }
    LaunchedEffect(server, token, streamList, requested, lifecycle, backgroundEnabled) {
        if (backgroundEnabled) return@LaunchedEffect
        messages = if (requested) messages.filter { it.topic in streamTopics } else emptyList()
        foregroundLive = emptySet(); foregroundRejected = emptyMap()
        if (!requested || streamList.isEmpty()) return@LaunchedEffect
        val seen = LinkedHashSet<String>()
        val cursors = mutableMapOf<String, String>()
        val sessionStart = java.time.Instant.now().epochSecond
        val throttle = AlertThrottle()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val online = mutableSetOf<String>()
            val truncated = mutableSetOf<String>()
            val blocked = mutableMapOf<String, Int>()
            foregroundLive = emptySet(); foregroundRejected = emptyMap()
            val foregroundEpoch = sessionEpoch
            try {
            NotifyApi.subscriptions(server, token, streamList, cursors).collect { event ->
                if (event.open) {
                    online.add(event.topic)
                    if (event.truncated) truncated.add(event.topic)
                }
                if (event.disconnected) online.remove(event.topic)
                if (event.blocked) blocked[event.topic] = event.rejectionCode ?: 400
                foregroundLive = online.toSet()
                foregroundRejected = blocked.toMap()
                status = SubscriptionState.status(streamTopics.size, online, blocked, truncated.isNotEmpty())
                event.notice?.let { notice ->
                    if (seen.add(notice.topic + ":" + notice.id)) {
                        cursors[notice.topic] = notice.id
                        if (seen.size > 2048) seen.remove(seen.first())
                        messages = (listOf(notice) + messages).sortedByDescending { it.createdAt }.take(50)
                        if (AlertPolicy.allows(notice, foregroundAlerts, foregroundMuted, foregroundMinimum, sessionStart) &&
                            throttle.accept(android.os.SystemClock.elapsedRealtime())) {
                            onNewMessage()
                        }
                    }
                }
            }
            } finally {
                if (sessionEpoch == foregroundEpoch) foregroundLive = emptySet()
                if (BackgroundSession.config == null && sessionEpoch == foregroundEpoch) {
                    foregroundManager.cancel(1702)
                    if (sessionEpoch == foregroundEpoch) status = SubscriptionState.status(streamTopics.size, emptySet(), blocked, truncated.isNotEmpty())
                }
            }
        }
    }

    var page by rememberSaveable { mutableStateOf("inbox") }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val destinations = listOf(
        GoreeDestination("inbox", "Inbox") { Icon(painterResource(R.drawable.gc_bell), null) },
        GoreeDestination("topics", "Topics") { Icon(painterResource(R.drawable.gc_list), null) },
        GoreeDestination("compose", "Compose") { Icon(painterResource(R.drawable.gc_plus), null) },
        GoreeDestination("settings", "Settings") { Icon(painterResource(R.drawable.gc_settings), null) }
    )
    BackHandler(page != "inbox" || selectedNoticeKey != null) {
        if (page == "inbox") selectedNoticeKey = null else { page = "inbox"; selectedNoticeKey = null }
    }
    Scaffold(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            val inInboxList = page == "inbox" && (selectedNotice == null || !requested)
            NotifyTopBar(
                title = if (page == "inbox" && !inInboxList) "Notification"
                    else when (page) {
                        "inbox" -> "Inbox"
                        "topics" -> "Topics"
                        "compose" -> "Compose"
                        else -> "Settings"
                    },
                status = status,
                showSearch = inInboxList && requested,
                filtersVisible = showFilters,
                onToggleFilters = { showFilters = !showFilters }
            )
        },
        floatingActionButton = {
            if (page == "inbox" && ready && selectedNotice == null) {
                FloatingActionButton(onClick = { page = "compose" }, containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary) {
                    Icon(painterResource(R.drawable.gc_plus), "Compose notification")
                }
            }
        },
        bottomBar = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                GoreeFloatingNavigationBar(destinations, page, { page = it; selectedNoticeKey = null }, Modifier.widthIn(max = 600.dp))
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), contentAlignment = Alignment.TopCenter) {
            key(page, if (page == "inbox") selectedNoticeKey else null) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(if (page == "inbox") 8.dp else 16.dp)) {
                    when (page) {
                        "inbox" -> {
                            val detail = selectedNotice
                            if (detail != null && requested) {
                                MessageDetail(
                                    notice = detail,
                                    read = InboxMarks.key(detail) in marks.read,
                                    starred = InboxMarks.key(detail) in marks.starred,
                                    muted = detail.topic in mutedTopics,
                                    canMute = !backgroundEnabled,
                                    onBack = { selectedNoticeKey = null },
                                    onRead = { marks = marks.toggleRead(detail) },
                                    onStar = { marks = marks.toggleStar(detail) },
                                    onMute = {
                                        mutedTopics = if (detail.topic in mutedTopics) mutedTopics - detail.topic else mutedTopics + detail.topic
                                    },
                                    onTopic = {
                                        filterTopic = detail.topic; inboxMode = "All"; search = ""; minimumPriority = 1
                                        showFilters = true; selectedNoticeKey = null
                                    }
                                )
                            } else {
                                Text(if (requested) "$unreadCount unread · Session only" else "Private messages",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (requested) {
                                    InboxModeBar(inboxMode, onMode = { inboxMode = it }, unreadCount = unreadCount,
                                        onMarkAll = { marks = marks.markAll(messages) })
                                    if (showFilters) {
                                        NotifyPanel {
                                            OutlinedTextField(value = search, onValueChange = { search = it.take(160) },
                                                label = { Text("Search messages") }, singleLine = true,
                                                modifier = Modifier.fillMaxWidth())
                                            TopicSelector("Topic", subscribed, filterTopic, true, true) { filterTopic = it }
                                            Text("Minimum priority: ${InboxPresentation.priority(minimumPriority)} ($minimumPriority)", style = MaterialTheme.typography.labelMedium)
                                            Slider(value = minimumPriority.toFloat(), onValueChange = { minimumPriority = it.toInt() },
                                                modifier = Modifier.semantics { contentDescription = "Minimum message priority"; stateDescription = InboxPresentation.priority(minimumPriority) },
                                                valueRange = 1f..5f, steps = 3)
                                            TextButton(onClick = { search = ""; minimumPriority = 1; filterTopic = ""; inboxMode = "All" }) { Text("Clear filters") }
                                        }
                                    } else if (search.isNotBlank() || filterTopic.isNotEmpty() || minimumPriority > 1) {
                                        TextButton(onClick = { showFilters = true }) { Text("Filters active · ${filtered.size} matches") }
                                    }
                                }
                                when {
                                    restoringLogin -> MessageInboxEmpty("Restoring login", "Checking your secure local login.")
                                    failed -> NotifyEmptyState("Sign-in failed", "No topic was accepted. Check account and topic permissions.", R.drawable.gc_bell) {
                                        Button(onClick = { page = "settings" }) { Text("Review connection") }
                                    }
                                    requested && accountTopics != null && subscribed.isEmpty() -> MessageInboxEmpty("No subscribed topics", "Add a topic in Topics to sync it across devices.")
                                    requested && !ready && messages.isEmpty() -> NotifyEmptyState("Waiting for connection", "No subscription has been confirmed yet.", R.drawable.gc_bell) {
                                        OutlinedButton(onClick = { page = "settings" }) { Text("Connection settings") }
                                    }
                                    !requested -> NotifyEmptyState("Your inbox is ready", "Connect to your private notification server to receive messages.", R.drawable.gc_bell) {
                                        Button(onClick = { page = "settings" }) { Text("Set up connection") }
                                    }
                                    messages.isEmpty() -> MessageInboxEmpty("No messages yet", "New notifications will appear here.")
                                    filtered.isEmpty() -> {
                                        MessageInboxEmpty("No matching messages", "Try another search or clear your filters.")
                                        TextButton(onClick = { search = ""; filterTopic = ""; minimumPriority = 1; inboxMode = "All" }) { Text("Clear filters") }
                                    }
                                    else -> {
                                        var lastDay: String? = null
                                        filtered.forEach { notice ->
                                            val day = InboxPresentation.day(notice.createdAt)
                                            if (day != lastDay) {
                                                Text(day, Modifier.padding(top = 8.dp, bottom = 2.dp),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                lastDay = day
                                            }
                                            key(InboxMarks.key(notice)) {
                                                MessageInboxRow(notice, unread = InboxMarks.key(notice) !in marks.read,
                                                    starred = InboxMarks.key(notice) in marks.starred,
                                                    muted = notice.topic in mutedTopics,
                                                    onOpen = {
                                                        marks = marks.markRead(notice)
                                                        selectedNoticeKey = InboxMarks.key(notice)
                                                    })
                                            }
                                        }
                                    }
                                }
                                if (ready) Spacer(Modifier.height(76.dp))
                            }
                        }
                        "topics" -> {
                            Text("Manage your subscription topics.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            NotifyPanel {
                                Text(if (accountTopics != null) "Synced account topics" else if (requested) "Local / pending topics" else "Configured topics", style = MaterialTheme.typography.titleMedium)
                                if (requested) {
                                    Text(syncStatus, style = MaterialTheme.typography.bodySmall)
                                    OutlinedButton(enabled = !syncBusy, onClick = { syncRefresh++ }) { Text("Sync now") }
                                }
                                if ((accountTopics?.otherCount ?: 0) > 0) Text("Other-server or unsupported subscriptions are retained on your account, not connected here.", style = MaterialTheme.typography.bodySmall)
                                if (subscribed.size > AccountTopics.LIVE_LIMIT) Text("All ${subscribed.size} topics listed; only the first ${AccountTopics.LIVE_LIMIT} receive live messages in this build.", style = MaterialTheme.typography.bodySmall)
                                val shown = if (requested) subscribed else localTopics
                                if (shown.isEmpty()) Text(if (accountTopics != null) "No topics on this account." else "No synchronized topics yet.")
                                shown.forEach { name ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(painterResource(R.drawable.gc_bell), null, tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text("#$name", style = MaterialTheme.typography.bodyLarge)
                                            Text(when {
                                                name in rejected -> SubscriptionState.reason(rejected.getValue(name))
                                                name in liveTopics -> "Live"
                                                requested && name !in streamTopics -> "Synced · live limit"
                                                requested -> "Connecting / retrying"
                                                else -> "Not connected"
                                            }, style = MaterialTheme.typography.bodySmall)
                                        }
                                        if (accountTopics != null && requested) TextButton(enabled = !syncBusy && !loginBusy,
                                            modifier = Modifier.semantics { contentDescription = "Remove account topic $name" },
                                            onClick = { pendingRemoval = name }) { Text("Remove") }
                                        else if (!connected && !loginBusy) TextButton(enabled = localTopics.size > 1,
                                            modifier = Modifier.semantics { contentDescription = "Remove local topic $name" },
                                            onClick = { topic = localTopics.filter { it != name }.joinToString(",") }) { Text("Remove") }
                                    }
                                }
                                if (accountTopics != null && requested && !loginBusy) {
                                    val candidate = newTopic.trim()
                                    OutlinedTextField(value = newTopic, onValueChange = { newTopic = it.take(65) }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Add account topic") })
                                    Button(enabled = !syncBusy && candidate !in subscribed &&
                                        runCatching { NotifyApi.topics(candidate) == listOf(candidate) }.getOrDefault(false),
                                        onClick = { changeAccountTopic(candidate, false) }) { Text("Add & sync") }
                                    Text("Adds to your account on every compatible device. Server permissions are unchanged.", style = MaterialTheme.typography.bodySmall)
                                    val missing = localTopics.filter { it !in subscribed }
                                    missing.forEach { name ->
                                        TextButton(enabled = !syncBusy, onClick = { changeAccountTopic(name, false) }) { Text("Sync local #$name") }
                                    }
                                } else if (!connected && !loginBusy) {
                                    val candidate = newTopic.trim()
                                    OutlinedTextField(value = newTopic, onValueChange = { newTopic = it.take(65) },
                                        modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Add topic") })
                                    Button(enabled = localTopics.size < NotifyApi.MAX_TOPICS && candidate !in localTopics &&
                                        runCatching { NotifyApi.topics(candidate) == listOf(candidate) }.getOrDefault(false),
                                        onClick = { topic = (localTopics + candidate).joinToString(","); newTopic = "" }) { Text("Add subscription") }
                                    Text("Adding a subscription does not create server permissions.", style = MaterialTheme.typography.bodySmall)
                                }
                                OutlinedButton(onClick = { page = "settings" }, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (connected) "Connection settings" else "Advanced connection settings")
                                }
                            }
                            Text("Account topics are shared across compatible clients. Removing a subscription does not delete messages or change permissions.", style = MaterialTheme.typography.bodySmall)
                            pendingRemoval?.let { name ->
                                AlertDialog(onDismissRequest = { pendingRemoval = null }, title = { Text("Remove #$name from account?") },
                                    text = { Text("This removes the subscription on all synchronized devices, not the server topic or its messages.") },
                                    confirmButton = { TextButton(onClick = { pendingRemoval = null; changeAccountTopic(name, true) }) { Text("Remove") } },
                                    dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text("Cancel") } })
                            }
                        }
                        "compose" -> {
                            if (!ready) {
                                NotifyEmptyState(if (failed) "Sign-in failed" else "Connect to publish", "A live subscription is required before publishing.", R.drawable.gc_plus) {
                                    Button(onClick = { page = "settings" }) { Text("Set up connection") }
                                }
                            } else {
                                NotifyPanel {
            TopicSelector("Publish to", subscribed.filter { it in liveTopics }, publishTopic, !sending && ready, false) { publishTopic = it }
            OutlinedTextField(
                value = title, onValueChange = { title = it.take(161) }, enabled = ready && !sending,
                label = { Text("Title (optional)") }, isError = title.length > 160, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = body, onValueChange = { body = it.take(4097) }, enabled = ready && !sending,
                label = { Text("Message") }, isError = body.length > 4096, minLines = 3, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(value = draftTags, onValueChange = { draftTags = it.take(264) }, enabled = ready && !sending,
                label = { Text("Tags (optional)") }, placeholder = { Text("backup, family") },
                supportingText = { Text("Up to 8 unique tags, letters, numbers, hyphens or underscores.") },
                isError = !validTags, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Text("Priority: ${InboxPresentation.priority(priority)} ($priority)", style = MaterialTheme.typography.bodyMedium)
            Slider(value = priority.toFloat(), onValueChange = { priority = it.toInt() },
                modifier = Modifier.semantics { contentDescription = "Notification priority"; stateDescription = InboxPresentation.priority(priority) },
                valueRange = 1f..5f, steps = 3, enabled = ready && !sending)
            Button(
                enabled = ready && publishTopic in liveTopics && body.isNotBlank() && body.length <= 4096 && title.length <= 160 && validTags && !sending,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    sending = true
                    publishStatus = "Publishing…"
                    val epoch = sessionEpoch
                    val target = publishTopic
                    val origin = server
                    val credential = token
                    val draftTitle = title
                    val draftBody = body
                    val draftPriority = priority
                    val tags = draftTags
                    publishJob = scope.launch {
                        try {
                            NotifyApi.publish(origin, credential, target, draftTitle, draftBody, draftPriority, tags)
                            if (sessionEpoch == epoch) { body = ""; title = ""; draftTags = ""; publishStatus = "Notification published" }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            if (sessionEpoch == epoch) publishStatus = "Publish unconfirmed · check inbox before retrying"
                        } finally {
                            if (sessionEpoch == epoch) { sending = false; publishJob = null }
                        }
                    }
                }
            ) { Text(if (sending) "Publishing…" else "Publish notification") }

            if (publishStatus.isNotEmpty()) Text(publishStatus, style = MaterialTheme.typography.bodySmall)

                                }
                            }
                        }
                        else -> {
                            Text("Connection, privacy and delivery.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            NotifyPanel {
            Text("Connection", style = MaterialTheme.typography.titleMedium)
            Text(if (restoringLogin) "Checking remembered login…" else if (savedLogin) "Login remembered on this device" else "Successful sign-in is remembered securely until you sign out.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (loginStoreError.isNotEmpty()) {
                Text(loginStoreError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                if (!connected) TextButton(enabled = !loginBusy, onClick = {
                    profileBusy = true
                    scope.launch {
                        try {
                            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { loginStore.forget() }
                            savedLogin = false; loginStoreError = ""; status = "Remembered login cleared"
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { loginStoreError = "Could not clear remembered login. Retry." }
                        finally { profileBusy = false }
                    }
                }) { Text("Clear remembered login") }
            }
            OutlinedTextField(
                value = server, onValueChange = { server = it.take(2049) }, enabled = !connected && !loginBusy,
                label = { Text("HTTPS server URL") },
                isError = server.isNotEmpty() && runCatching { NotifyApi.validatedOrigin(server, "validation-only", "general") }.isFailure,
                placeholder = { Text("https://ntfy.goreecloud.com") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            Text("Authentication", style = MaterialTheme.typography.labelLarge)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(selected = passwordMode, onClick = { if (!passwordMode) { clearCredentials(); passwordMode = true } },
                    enabled = !connected && !loginBusy, label = { Text("Username & password") })
                FilterChip(selected = !passwordMode, onClick = { if (passwordMode) { clearCredentials(); passwordMode = false } },
                    enabled = !connected && !loginBusy, label = { Text("Token") })
            }
            if (passwordMode) {
                OutlinedTextField(value = username, onValueChange = { username = it.take(129) },
                    enabled = !connected && !loginBusy, label = { Text("Username") },
                    isError = username.isNotEmpty() && (username.length > 128 || username.any { it.code !in 33..126 || it == ':' }),
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = password, onValueChange = { password = it.take(257) },
                    enabled = !connected && !loginBusy, label = { Text("Password") },
                    isError = password.isNotEmpty() && (password.toByteArray(Charsets.UTF_8).size > 256 || password.any { it.isISOControl() }),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
            } else {
                OutlinedTextField(value = accessToken, onValueChange = { accessToken = it.take(257) },
                    enabled = !connected && !loginBusy, label = { Text("Access token") },
                    isError = accessToken.isNotEmpty() && (accessToken.length > 256 || accessToken.any { it.code !in 33..126 }),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
            OutlinedTextField(
                value = topic, onValueChange = { topic = it.take(NotifyApi.MAX_TOPIC_LIST_CHARS + 1) }, enabled = !connected && !loginBusy,
                label = { Text("Local topics (manual fallback, up to ${NotifyApi.MAX_TOPICS})") },
                isError = topic.isNotEmpty() && localTopics.isEmpty(),
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            Button(modifier = Modifier.fillMaxWidth(), enabled = !loginBusy && !syncBusy && (connected || valid && loginStoreError.isEmpty()), onClick = {
                if (connected) {
                    val wasFailed = failed
                    profileBusy = true
                    connected = false
                    accountTopics = null; accountUnsupported = false; pendingRemoval = null; syncStatus = "Account topics not synchronized"
                    foregroundLive = emptySet(); foregroundRejected = emptyMap()
                    clearSessionDraft()
                    if (backgroundEnabled) BackgroundSession.stop(context)
                    backgroundEnabled = false
                    foregroundManager.cancel(1702)
                    clearCredentials(); messages = emptyList(); search = ""; mutedTopics = emptySet(); alertMinimum = 1; alertsEnabled = false; minimumPriority = 1; filterTopic = ""; publishTopic = ""
                    status = "Signing out…"
                    scope.launch {
                        try {
                            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { loginStore.forget() }
                            savedLogin = false
                            loginStoreError = ""
                            status = if (wasFailed) "Check credentials and topic access, then sign in again" else "Signed out"
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) {
                            loginStoreError = "Could not clear remembered login. Retry Clear remembered login before closing the app."
                            status = "Sign-out storage cleanup incomplete"
                        } finally { profileBusy = false }
                    }
                } else { connected = true; backgroundEnabled = false; status = "Connecting · syncing account topics…" }
            }) { Text(if (failed) "Edit sign-in details" else if (connected) "Sign out" else if (restoringLogin) "Restoring login…" else "Sign in") }

                            }
                            NotifyPanel {
            Text("Saved connection", style = MaterialTheme.typography.titleMedium)
            Text("Optional separate manual profile. Sign out clears the remembered login; this profile is never restored automatically. Forget removes this profile, not server credentials.",
                style = MaterialTheme.typography.bodySmall)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !connected && !loginBusy && valid, onClick = { profileAction = "save" }) { Text("Save") }
                OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !connected && !loginBusy, onClick = { profileAction = "load" }) { Text("Load") }
                OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !connected && !loginBusy, onClick = { profileAction = "forget" }) { Text("Forget") }
            }
            if (profileAction.isNotEmpty()) {
                val action = profileAction
                AlertDialog(onDismissRequest = { profileAction = "" },
                    title = { Text(when (action) { "save" -> "Save encrypted profile?"; "load" -> "Load saved profile?"; else -> "Forget saved profile?" }) },
                    text = { Text(when (action) {
                        "save" -> "Replace any existing local encrypted profile with these connection fields."
                        "load" -> "Replace the current connection fields without connecting."
                        else -> "Delete the saved encrypted profile and its key. This does not change your server password or revoke a token."
                    }) },
                    confirmButton = { TextButton(onClick = {
                        profileAction = ""
                        profileBusy = true
                        val candidate = ConnectionProfile(server, token, topic)
                        scope.launch {
                            try {
                                when (action) {
                                    "save" -> { withContext(Dispatchers.IO) { profileStore.save(candidate) }; status = "Encrypted profile saved" }
                                    "load" -> {
                                        val saved = withContext(Dispatchers.IO) { profileStore.load() }
                                        server = saved.server; loadCredential(saved.token); topic = saved.topics
                                        status = "Profile loaded · connect manually"
                                    }
                                    "forget" -> {
                                        withContext(Dispatchers.IO) { profileStore.forget() }
                                        clearCredentials(); status = "Saved profile forgotten"
                                    }
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { status = "Profile operation failed · no plaintext fallback" }
                            finally { profileBusy = false }
                        }
                    }) { Text("Confirm") } },
                    dismissButton = { TextButton(onClick = { profileAction = "" }) { Text("Cancel") } })
            }

                            }
                            NotifyPanel {
                                Text("Notifications & privacy", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Private OS alerts", Modifier.weight(1f))
                Switch(
                    checked = alertsEnabled,
                    modifier = Modifier.semantics { contentDescription = "Private OS alerts" },
                    onCheckedChange = {
                        alertsEnabled = it
                        if (!it && BackgroundSession.config == null) foregroundManager.cancel(1702)
                    }, enabled = !connected || !backgroundEnabled
                )
            }
            Text(
                "Off by default. No topic, title, " +
                    "message or credential appears in OS notifications.",
                style = MaterialTheme.typography.bodySmall
            )
            if (alertsEnabled) {
                Text("Alert minimum priority: ${InboxPresentation.priority(alertMinimum)} ($alertMinimum)")
                Slider(value = alertMinimum.toFloat(), onValueChange = { alertMinimum = it.toInt() },
                    modifier = Modifier.semantics { contentDescription = "Minimum alert priority"; stateDescription = InboxPresentation.priority(alertMinimum) },
                    valueRange = 1f..5f, steps = 3, enabled = !connected || !backgroundEnabled)
                subscribed.forEach { name ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Mute #$name", Modifier.weight(1f))
                        Switch(checked = name in mutedTopics, enabled = !connected || !backgroundEnabled,
                            modifier = Modifier.semantics { contentDescription = "Mute topic $name" },
                            onCheckedChange = { mutedTopics = if (it) mutedTopics + name else mutedTopics - name })
                    }
                }
                Text("Muted or low-priority messages remain in the inbox. Background policy is fixed until disconnect.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Keep receiving in background", Modifier.weight(1f))
                Switch(checked = backgroundEnabled, enabled = requested && streamTopics.isNotEmpty() && !loginBusy && !syncBusy,
                    onCheckedChange = { enabled ->
                        if (enabled) {
                            backgroundEnabled = BackgroundSession.start(context, BackgroundSession.Config(server, token, streamList, alertsEnabled, mutedTopics.toSet(), alertMinimum, accountTopics != null))
                            if (!backgroundEnabled) status = "Background start blocked · check notification permission and channel"
                        } else { BackgroundSession.stop(context); backgroundEnabled = false }
                    })
            }
            Text("Optional session-only service. Requires visible Android notification permission; " +
                "stop via Sign out in the app or Stop background in the ongoing notification. Background delivery does not restart after reboot or process death; opening NTFY restores your login.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                } catch (_: Exception) {
                    status = "Open Android Settings to manage notification access"
                }
            }) { Text("Manage Android notification permission") }


                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotifyTopBar(
    title: String,
    status: String,
    showSearch: Boolean,
    filtersVisible: Boolean,
    onToggleFilters: () -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
            contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.widthIn(max = 720.dp).fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)) {
                // Preserve full connection diagnostics at narrow widths and larger font sizes.
                val stacked = maxWidth < 320.dp || LocalDensity.current.fontScale >= 1.3f || status.length > 32
                val titleContent: @Composable () -> Unit = {
                    Text(title, style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.semantics { heading() })
                }
                val statusContent: @Composable (Modifier) -> Unit = { modifier ->
                    Text(status, modifier = modifier, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val searchContent: @Composable () -> Unit = {
                    if (showSearch) TextButton(onClick = onToggleFilters,
                        modifier = Modifier.semantics { stateDescription = if (filtersVisible) "Expanded" else "Collapsed" }) {
                        Text(if (filtersVisible) "Close search" else "Search")
                    }
                }
                if (stacked) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { titleContent() }
                            searchContent()
                        }
                        statusContent(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        titleContent()
                        statusContent(Modifier.weight(1f))
                        searchContent()
                    }
                }
            }
        }
    }
}

@Composable
private fun NotifyPanel(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun NotifyEmptyState(title: String, description: String, glyph: Int, action: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
                Icon(painterResource(glyph), null, Modifier.padding(20.dp).size(32.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(description, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            action()
        }
    }
}



@Composable
private fun TopicSelector(label: String, topics: List<String>, selected: String, enabled: Boolean,
                          allAllowed: Boolean, onSelected: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled && topics.isNotEmpty()) {
            Text("$label: " + if (selected.isEmpty()) { if (allAllowed) "All topics" else "Choose topic" } else "#$selected")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (allAllowed) DropdownMenuItem(text = { Text("All topics") }, onClick = { onSelected(""); expanded = false })
            topics.forEach { name ->
                DropdownMenuItem(text = { Text("#$name") }, onClick = { onSelected(name); expanded = false })
            }
        }
    }
}
