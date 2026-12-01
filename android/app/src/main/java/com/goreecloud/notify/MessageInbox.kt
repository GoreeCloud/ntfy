package com.goreecloud.notify

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun InboxModeBar(mode: String, onMode: (String) -> Unit, unreadCount: Int, onMarkAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        listOf("All", "Unread", "Starred").forEach {
            FilterChip(selected = mode == it, onClick = { onMode(it) }, label = { Text(it) })
        }
        TextButton(enabled = unreadCount > 0, onClick = onMarkAll) { Text("Read all") }
    }
}

@Composable
private fun TopicAvatar(topic: String) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(44.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Text(InboxPresentation.initials(topic), color = MaterialTheme.colorScheme.onPrimaryContainer,
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun MessageInboxRow(notice: Notice, unread: Boolean, starred: Boolean, muted: Boolean, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val state = listOf(if (unread) "Unread" else "Read", if (starred) "Starred" else "", if (muted) "Muted" else "")
        .filter { it.isNotEmpty() }.joinToString(", ")
    Surface(shape = MaterialTheme.shapes.medium, color = colors.surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open message", onClick = onOpen)
            .semantics { stateDescription = state }.padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            TopicAvatar(notice.topic)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#${notice.topic}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(InboxPresentation.time(notice.createdAt), style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant, maxLines = 1)
                }
                Text(notice.title.ifBlank { notice.body.ifBlank { "Notification" } }, style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium, maxLines = if (notice.title.isBlank()) 2 else 1, overflow = TextOverflow.Ellipsis)
                if (notice.title.isNotBlank() && notice.body.isNotBlank())
                    Text(notice.body, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (unread) {
                        Box(Modifier.size(8.dp).background(colors.primary, CircleShape))
                        Text("New", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                    }
                    if (notice.priority != 3) Text(InboxPresentation.priority(notice.priority),
                        style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    if (starred) Text("Starred", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                    if (muted) Text("Muted", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun MessageInboxEmpty(title: String, description: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
            Icon(painterResource(R.drawable.gc_bell), null, Modifier.padding(16.dp).size(28.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(description, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun MessageDetail(notice: Notice, read: Boolean, starred: Boolean, muted: Boolean, canMute: Boolean,
    onBack: () -> Unit, onRead: () -> Unit, onStar: () -> Unit, onMute: () -> Unit, onTopic: () -> Unit) {
    val context = LocalContext.current
    var shareConfirm by remember(notice.id, notice.topic) { mutableStateOf(false) }
    var feedback by remember(notice.id, notice.topic) { mutableStateOf("") }
    val text = listOf(notice.title, notice.body).filter { it.isNotBlank() }.joinToString("\n\n")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) { Text("‹ Inbox") }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onTopic) { Text("View topic") }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        TopicAvatar(notice.topic)
        Column(Modifier.weight(1f)) {
            Text("#${notice.topic}", style = MaterialTheme.typography.titleMedium)
            Text(InboxPresentation.fullTime(notice.createdAt), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (notice.title.isNotBlank()) Text(notice.title, style = MaterialTheme.typography.titleLarge)
            Text(notice.body, style = MaterialTheme.typography.bodyLarge)
            Text("Priority ${notice.priority} · ${InboxPresentation.priority(notice.priority)}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (notice.tags.isNotEmpty()) Text(notice.tags.joinToString(" · ") { "#$it" },
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = onRead) { Text(if (read) "Mark unread" else "Mark read") }
        OutlinedButton(onClick = onStar) { Text(if (starred) "Unstar" else "Star") }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(onClick = {
            val clip = ClipData.newPlainText("NTFY message", text)
            if (Build.VERSION.SDK_INT >= 24) clip.description.extras = PersistableBundle().apply {
                putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
            }
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            feedback = "Message copied"
        }) { Text("Copy") }
        TextButton(onClick = { shareConfirm = true }) { Text("Share") }
        TextButton(enabled = canMute, onClick = onMute) { Text(if (muted) "Unmute alerts" else "Mute alerts") }
    }
    if (!canMute) Text("Background alert settings are fixed until sign out.", style = MaterialTheme.typography.bodySmall)
    if (feedback.isNotEmpty()) Text(feedback, style = MaterialTheme.typography.bodySmall)
    if (shareConfirm) AlertDialog(onDismissRequest = { shareConfirm = false },
        title = { Text("Share private message?") },
        text = { Text("The selected app will receive this message’s title and body. No account credentials or topic metadata will be added.") },
        confirmButton = { TextButton(onClick = {
            shareConfirm = false
            runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share message")) }
                .onFailure { feedback = "Sharing unavailable" }
        }) { Text("Share") } }, dismissButton = { TextButton(onClick = { shareConfirm = false }) { Text("Cancel") } })
}
