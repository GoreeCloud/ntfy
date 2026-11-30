package com.goreecloud.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.goreecloud.ui.material3.GoreeCloudExpressiveTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("notify_topics", "Topic activity", NotificationManager.IMPORTANCE_DEFAULT)
        )
        setContent {
            GoreeCloudExpressiveTheme {
                NotifyScreen(onNewMessage = {
                    if (Build.VERSION.SDK_INT < 33 ||
                        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                            == PackageManager.PERMISSION_GRANTED
                    ) {
                        val notice = Notification.Builder(this, "notify_topics")
                            .setSmallIcon(android.R.drawable.ic_dialog_info)
                            .setContentTitle("GoreeCloud Notify")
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
    var profileBusy by remember { mutableStateOf(false) }
    var profileAction by remember { mutableStateOf("") }
    val background by BackgroundSession.state.collectAsState()
    var server by remember { mutableStateOf(BackgroundSession.config?.server ?: "") }
    var token by remember { mutableStateOf(BackgroundSession.config?.token ?: "") }
    var topic by remember { mutableStateOf(BackgroundSession.config?.topic ?: "general") }
    val subscribed = remember(topic) { runCatching { NotifyApi.topics(topic) }.getOrDefault(emptyList()) }
    var publishTopic by remember(topic) { mutableStateOf("") }
    var filterTopic by remember(topic) { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var priority by remember { mutableIntStateOf(3) }
    var status by remember { mutableStateOf("Connect to your private notification server") }
    var messages by remember { mutableStateOf<List<Notice>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var minimumPriority by remember { mutableIntStateOf(1) }
    val filtered = remember(messages, search, minimumPriority, filterTopic) { InboxFilter.apply(messages, search, minimumPriority).filter { filterTopic.isEmpty() || it.topic == filterTopic } }
    var sending by remember { mutableStateOf(false) }
    var publishJob by remember { mutableStateOf<Job?>(null) }
    var sessionEpoch by remember { mutableLongStateOf(0L) }
    var publishStatus by remember { mutableStateOf("") }
    fun clearSessionDraft() {
        sessionEpoch++
        publishJob?.cancel()
        publishJob = null
        sending = false
        title = ""; body = ""; priority = 3; publishStatus = ""
    }
    var connected by remember { mutableStateOf(BackgroundSession.config != null) }
    var backgroundEnabled by remember { mutableStateOf(BackgroundSession.config != null) }
    // App-session-only GoreeShield consent, independent of OS permission.
    var alertsEnabled by remember { mutableStateOf(BackgroundSession.config?.alerts ?: false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        status = if (granted) "Notification permission enabled" else "In-app notifications only"
    }
    val valid = remember(server, token, topic) { NotifyApi.validConnection(server, token, topic) }
    val ready = connected && valid

    // Live subscription while STARTED. Keep only bounded session memory.
    var mutedTopics by remember(topic) { mutableStateOf(BackgroundSession.config?.mutedTopics ?: emptySet<String>()) }
    var alertMinimum by remember { mutableIntStateOf(BackgroundSession.config?.alertMinimum ?: 1) }
    val foregroundAlerts by rememberUpdatedState(alertsEnabled)
    val foregroundMuted by rememberUpdatedState(mutedTopics)
    val foregroundMinimum by rememberUpdatedState(alertMinimum)
    LaunchedEffect(background, backgroundEnabled) {
        if (backgroundEnabled && connected) {
            if (!background.active) {
                connected = false
                clearSessionDraft()
                token = ""
                mutedTopics = emptySet(); alertMinimum = 1; alertsEnabled = false
                search = ""; minimumPriority = 1; filterTopic = ""; publishTopic = ""
                messages = emptyList()
                status = "Background subscription stopped"
            } else {
                messages = background.messages
                status = background.status
            }
        }
    }
    LaunchedEffect(server, token, topic, ready, lifecycle, backgroundEnabled) {
        if (backgroundEnabled) return@LaunchedEffect
        messages = emptyList()
        if (!ready) return@LaunchedEffect
        val seen = LinkedHashSet<String>()
        val cursors = mutableMapOf<String, String>()
        val sessionStart = java.time.Instant.now().epochSecond
        val throttle = AlertThrottle()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val online = mutableSetOf<String>()
            val truncated = mutableSetOf<String>()
            val blocked = mutableSetOf<String>()
            NotifyApi.subscriptions(server, token, topic, cursors).collect { event ->
                if (event.open) {
                    online.add(event.topic)
                    if (event.truncated) truncated.add(event.topic)
                }
                if (event.disconnected) online.remove(event.topic)
                if (event.blocked) blocked.add(event.topic)
                status = "${online.size}/${subscribed.size} topics live" +
                    (if (blocked.isNotEmpty()) " · ${blocked.size} rejected; disconnect to change settings" else "") +
                    (if (online.size + blocked.size < subscribed.size) " · connecting/retrying" else "") +
                    (if (truncated.isNotEmpty()) " · older history truncated" else "")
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
        }
    }

    Scaffold(
        topBar = { Surface(tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text("GoreeCloud Notify", style = MaterialTheme.typography.headlineMedium)
                Text("Private notifications", style = MaterialTheme.typography.bodySmall)
            }
        } },
        bottomBar = { Surface {
            Text(
                text = status,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                style = MaterialTheme.typography.bodySmall
            )
        } }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Connection", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = server, onValueChange = { server = it.take(2048) }, enabled = !connected && !profileBusy,
                label = { Text("HTTPS server URL") },
                placeholder = { Text("https://notify.example.com") },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = token, onValueChange = { token = it.take(256) }, enabled = !connected && !profileBusy,
                label = { Text("API token (memory only)") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = topic, onValueChange = { topic = it.take(600) }, enabled = !connected && !profileBusy,
                label = { Text("Topics (comma-separated, up to 8)") },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            Button(enabled = !profileBusy && (connected || valid), onClick = {
                if (connected) {
                    connected = false
                    clearSessionDraft()
                    if (backgroundEnabled) BackgroundSession.stop(context)
                    token = ""; messages = emptyList(); search = ""; mutedTopics = emptySet(); alertMinimum = 1; alertsEnabled = false; minimumPriority = 1; filterTopic = ""; publishTopic = ""; status = "Disconnected"
                } else if (backgroundEnabled) {
                    connected = BackgroundSession.start(context, BackgroundSession.Config(server, token, topic, alertsEnabled, mutedTopics.toSet(), alertMinimum))
                    status = if (connected) "Starting background subscription" else "Background start blocked · enable notification permission"
                } else { connected = true; status = "Connecting…" }
            }) { Text(if (connected) "Disconnect" else "Connect") }
            Text("Optional encrypted connection profile", style = MaterialTheme.typography.titleMedium)
            Text("Nothing is saved unless you choose Save. The profile includes server, access token and topics; it is encrypted with the Android Keystore. Loading never connects automatically. Forget removes the local profile, not the server token.",
                style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !connected && !profileBusy && valid, onClick = { profileAction = "save" }) { Text("Save") }
                OutlinedButton(enabled = !connected && !profileBusy, onClick = { profileAction = "load" }) { Text("Load") }
                OutlinedButton(enabled = !connected && !profileBusy, onClick = { profileAction = "forget" }) { Text("Forget") }
            }
            if (profileAction.isNotEmpty()) {
                val action = profileAction
                AlertDialog(onDismissRequest = { profileAction = "" },
                    title = { Text(when (action) { "save" -> "Save encrypted profile?"; "load" -> "Load saved profile?"; else -> "Forget saved profile?" }) },
                    text = { Text(when (action) {
                        "save" -> "Replace any existing local encrypted profile with these connection fields."
                        "load" -> "Replace the current connection fields without connecting."
                        else -> "Delete the saved encrypted profile and its key. This does not revoke your server token."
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
                                        server = saved.server; token = saved.token; topic = saved.topics
                                        status = "Profile loaded · connect manually"
                                    }
                                    "forget" -> {
                                        withContext(Dispatchers.IO) { profileStore.forget() }
                                        token = ""; status = "Saved profile forgotten"
                                    }
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { status = "Profile operation failed · no plaintext fallback" }
                            finally { profileBusy = false }
                        }
                    }) { Text("Confirm") } },
                    dismissButton = { TextButton(onClick = { profileAction = "" }) { Text("Cancel") } })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Generic OS alerts (this session only)")
                Switch(
                    checked = alertsEnabled,
                    onCheckedChange = { alertsEnabled = it }, enabled = !connected || !backgroundEnabled
                )
            }
            Text(
                "Off by default. No topic, title, " +
                    "message or token appears in OS notifications.",
                style = MaterialTheme.typography.bodySmall
            )
            if (alertsEnabled) {
                Text("Alert minimum priority: $alertMinimum")
                Slider(value = alertMinimum.toFloat(), onValueChange = { alertMinimum = it.toInt() },
                    valueRange = 1f..5f, steps = 3, enabled = !connected || !backgroundEnabled)
                subscribed.forEach { name ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Mute #$name", Modifier.weight(1f))
                        Switch(checked = name in mutedTopics, enabled = !connected || !backgroundEnabled,
                            onCheckedChange = { mutedTopics = if (it) mutedTopics + name else mutedTopics - name })
                    }
                }
                Text("Muted or low-priority messages remain in the inbox. Background policy is fixed until disconnect.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Keep receiving in background", Modifier.weight(1f))
                Switch(checked = backgroundEnabled, enabled = !connected,
                    onCheckedChange = { backgroundEnabled = it })
            }
            Text("Optional session-only service. Requires visible Android notification permission; " +
                "stop via Disconnect in the app or ongoing notification. No restart after reboot or process death.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                if (Build.VERSION.SDK_INT >= 33) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else status = "OS notification permission is available"
            }) { Text("Manage Android notification permission") }

            HorizontalDivider()
            Text("Publish", style = MaterialTheme.typography.titleLarge)
            TopicSelector("Publish to", subscribed, publishTopic, !sending && ready, false) { publishTopic = it }
            OutlinedTextField(
                value = title, onValueChange = { title = it.take(160) }, enabled = ready && !sending,
                label = { Text("Title (optional)") }, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = body, onValueChange = { body = it.take(4096) }, enabled = ready && !sending,
                label = { Text("Message") }, minLines = 3, modifier = Modifier.fillMaxWidth()
            )
            Text("Priority: $priority", style = MaterialTheme.typography.bodyMedium)
            Slider(value = priority.toFloat(), onValueChange = { priority = it.toInt() },
                valueRange = 1f..5f, steps = 3, enabled = ready && !sending)
            Button(
                enabled = ready && publishTopic in subscribed && body.isNotBlank() && !sending,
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
                    publishJob = scope.launch {
                        try {
                            NotifyApi.publish(origin, credential, target, draftTitle, draftBody, draftPriority)
                            if (sessionEpoch == epoch) { body = ""; title = ""; publishStatus = "Notification published" }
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
            HorizontalDivider()
            Text("Inbox · ${filtered.size} of ${messages.size} recent", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(value = search, onValueChange = { search = it.take(160) },
                label = { Text("Search inbox") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            TopicSelector("Filter topic", subscribed, filterTopic, ready, true) { filterTopic = it }
            Text("Minimum priority: $minimumPriority")
            Slider(value = minimumPriority.toFloat(), onValueChange = { minimumPriority = it.toInt() },
                valueRange = 1f..5f, steps = 3)
            OutlinedButton(onClick = { search = ""; minimumPriority = 1; filterTopic = "" }) { Text("Clear filters") }
            if (!ready) {
                Text("Enter your HTTPS ntfy server, access token and topic, then connect.")
            } else if (messages.isEmpty()) {
                Text("Waiting for notifications.")
            } else if (filtered.isEmpty()) {
                Text("No messages match these filters.")
            } else {
                filtered.forEach { notice ->
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("#${notice.topic} · Priority ${notice.priority}", style = MaterialTheme.typography.labelMedium)
                            if (notice.title.isNotBlank()) {
                                Text(notice.title, style = MaterialTheme.typography.titleMedium)
                            }
                            Text(notice.body, style = MaterialTheme.typography.bodyMedium)
                            Text(notice.createdAt, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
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
