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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.goreecloud.ui.material3.GoreeCloudExpressiveTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
                            .setAutoCancel(true)
                            .build()
                        manager.notify(System.currentTimeMillis().toInt(), notice)
                    }
                })
            }
        }
    }
}

@Composable
private fun NotifyScreen(onNewMessage: () -> Unit) {
    var server by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("general") }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var priority by remember { mutableIntStateOf(3) }
    var status by remember { mutableStateOf("Connect to your private notification server") }
    var messages by remember { mutableStateOf<List<Notice>>(emptyList()) }
    var sending by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    // App-session-only GoreeShield consent, independent of OS permission.
    var alertsEnabled by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        status = if (granted) "Notification permission enabled" else "In-app notifications only"
    }
    val valid = server.startsWith("https://") &&
        token.isNotBlank() && Regex("^[A-Za-z0-9_-]{1,64}$").matches(topic)
    val ready = connected && valid

    // Poll only while the UI is STARTED; never retain a credential or keep
    // polling while the app is backgrounded. This is not push delivery.
    val foregroundAlerts by rememberUpdatedState(alertsEnabled)
    LaunchedEffect(server, token, topic, ready, lifecycle) {
        messages = emptyList()
        if (!ready) {
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var initial = true
            var lastId: String? = null
            while (isActive) {
                runCatching { NotifyApi.history(server, token, topic) }
                    .onSuccess { updated ->
                        if (foregroundAlerts && !initial && updated.isNotEmpty() &&
                            updated.first().id != lastId) {
                            onNewMessage() // generic preview only, no private topic
                        }
                        initial = false
                        lastId = updated.firstOrNull()?.id
                        messages = updated
                        status = "Connected to #$topic"
                    }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; status = "Connection problem; check server and access" }
                delay(15_000)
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
                value = server, onValueChange = { server = it }, enabled = !connected,
                label = { Text("HTTPS server URL") },
                placeholder = { Text("https://notify.example.com") },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = token, onValueChange = { token = it }, enabled = !connected,
                label = { Text("API token (memory only)") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = topic, onValueChange = { topic = it }, enabled = !connected,
                label = { Text("Topic") },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            Button(enabled = !sending && (connected || valid), onClick = {
                if (connected) { connected = false; token = ""; messages = emptyList(); status = "Disconnected" }
                else { connected = true; status = "Connecting…" }
            }) { Text(if (connected) "Disconnect" else "Connect") }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Generic foreground alerts (this session only)")
                Switch(
                    checked = alertsEnabled,
                    onCheckedChange = { alertsEnabled = it }
                )
            }
            Text(
                "Off by default. Only while this app is in the foreground; no topic, title, " +
                    "message or token appears in OS notifications.",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedButton(onClick = {
                if (Build.VERSION.SDK_INT >= 33) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else status = "OS notification permission is available"
            }) { Text("Manage Android notification permission") }

            HorizontalDivider()
            Text("Publish", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = title, onValueChange = { title = it.take(160) },
                label = { Text("Title (optional)") }, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = body, onValueChange = { body = it.take(4096) },
                label = { Text("Message") }, minLines = 3, modifier = Modifier.fillMaxWidth()
            )
            Text("Priority: $priority", style = MaterialTheme.typography.bodyMedium)
            Slider(value = priority.toFloat(), onValueChange = { priority = it.toInt() },
                valueRange = 1f..5f, steps = 3)
            Button(
                enabled = ready && body.isNotBlank() && !sending,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    sending = true
                    scope.launch {
                        runCatching { NotifyApi.publish(server, token, topic, title, body, priority) }
                            .onSuccess { body = ""; title = ""; status = "Published to #$topic" }
                            .onFailure { status = "Publish failed; check server and access" }
                        sending = false
                    }
                }
            ) { Text(if (sending) "Publishing…" else "Publish notification") }

            HorizontalDivider()
            Text("Inbox · ${messages.size} recent", style = MaterialTheme.typography.titleLarge)
            if (!ready) {
                Text("Enter your HTTPS ntfy server, access token and topic, then connect.")
            } else if (messages.isEmpty()) {
                Text("No cached messages in the last 10 minutes.")
            } else {
                messages.forEach { notice ->
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Priority ${notice.priority}", style = MaterialTheme.typography.labelMedium)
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
