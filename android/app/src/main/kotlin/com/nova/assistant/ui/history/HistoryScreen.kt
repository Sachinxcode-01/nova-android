package com.nova.assistant.ui.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nova.assistant.data.ConversationThread
import com.nova.assistant.data.NovaHistoryStore
import com.nova.assistant.ui.shadcn.ShadcnBadge
import com.nova.assistant.ui.shadcn.ShadcnButton
import com.nova.assistant.ui.shadcn.ShadcnCard
import com.nova.assistant.ui.shadcn.ShadcnInput
import com.nova.assistant.ui.shadcn.ShadcnSegmentedTabs
import com.nova.assistant.ui.theme.ShadcnTokens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full-screen shadcn/ui Zinc Dark Conversation History browser.
 * Filter by All / Voice / Chat, search transcripts, inspect full threads,
 * copy transcripts, resume chat threads in Nova AI, or delete individual/all records.
 */
@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    onResumeChat: (ConversationThread) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val store by NovaHistoryStore.snapshot.collectAsState()
    val clipboard = LocalClipboardManager.current
    var filterIdx by remember { mutableIntStateOf(0) } // 0=All, 1=Voice, 2=Chat
    var query by remember { mutableStateOf("") }
    var selectedThread by remember { mutableStateOf<ConversationThread?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    val filtered = remember(store.threads, filterIdx, query) {
        val q = query.trim().lowercase()
        store.threads.filter { t ->
            val srcOk = when (filterIdx) {
                1 -> t.source == "voice"
                2 -> t.source == "chat"
                else -> true
            }
            val qOk = q.isEmpty() ||
                t.title.lowercase().contains(q) ||
                t.messages.any { it.text.lowercase().contains(q) }
            srcOk && qOk
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ShadcnTokens.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        if (selectedThread != null) selectedThread = null else onBack()
                    },
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = ShadcnTokens.Foreground,
                    )
                }
                Text(
                    text = if (selectedThread != null) selectedThread!!.title else "History",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selectedThread != null) {
                val t = selectedThread!!
                Row {
                    IconButton(
                        onClick = {
                            val transcript = t.messages.joinToString("\n\n") { m ->
                                "${if (m.role == "user") "You" else "Nova"}: ${m.text}"
                            }
                            clipboard.setText(AnnotatedString(transcript))
                            onShowToast("Transcript Copied")
                        },
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy", tint = ShadcnTokens.MutedForeground)
                    }
                    IconButton(
                        onClick = {
                            NovaHistoryStore.deleteThread(t.id)
                            selectedThread = null
                            onShowToast("Conversation Deleted")
                        },
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete", tint = ShadcnTokens.Destructive)
                    }
                }
            } else if (store.threads.isNotEmpty()) {
                TextButton(onClick = { confirmClear = true }) {
                    Text("Clear All", color = ShadcnTokens.Destructive, fontSize = 12.5.sp)
                }
            }
        }
        HorizontalDivider(color = ShadcnTokens.Border)

        val detail = selectedThread
        if (detail != null) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ShadcnBadge(text = if (detail.source == "voice") "Voice • Leda" else "Nova AI Chat")
                        Text(formatTimestamp(detail.updatedAt), style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
                items(detail.messages, key = { it.id }) { m ->
                    val isUser = m.role == "user"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                    ) {
                        Surface(
                            color = if (isUser) ShadcnTokens.Muted else ShadcnTokens.Card,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, ShadcnTokens.Border),
                            modifier = Modifier.padding(
                                start = if (isUser) 44.dp else 0.dp,
                                end = if (isUser) 0.dp else 28.dp,
                            ),
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                                Text(
                                    text = if (isUser) "You" else "Nova",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ShadcnTokens.MutedForeground,
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = m.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = formatTimeOnly(m.ts) + if (m.meta.isNotBlank()) " • ${m.meta}" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
            if (detail.source == "chat") {
                HorizontalDivider(color = ShadcnTokens.Border)
                Box(modifier = Modifier.padding(14.dp)) {
                    ShadcnButton(
                        text = "Resume in Nova AI",
                        onClick = { onResumeChat(detail) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ShadcnInput(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Search conversations...",
                )
                ShadcnSegmentedTabs(
                    items = listOf("All", "Voice", "Chat"),
                    selectedIndex = filterIdx,
                    onSelect = { filterIdx = it },
                )
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (store.threads.isEmpty()) "No conversations yet" else "No matching chats",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Voice talks and Nova AI chats are saved privately on your phone.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(filtered, key = { it.id }) { thread ->
                        val preview = thread.messages.lastOrNull()?.text.orEmpty()
                        ShadcnCard(
                            modifier = Modifier.clickable { selectedThread = thread },
                            contentPadding = PaddingValues(14.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        imageVector = if (thread.source == "voice") Icons.Outlined.GraphicEq else Icons.Outlined.AutoAwesome,
                                        contentDescription = null,
                                        tint = ShadcnTokens.MutedForeground,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = thread.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = formatTimestamp(thread.updatedAt),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            if (preview.isNotBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = preview,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ShadcnBadge(text = "${thread.messages.size} msgs • ${thread.source}")
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete",
                                    tint = ShadcnTokens.MutedForeground,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clickable {
                                            NovaHistoryStore.deleteThread(thread.id)
                                            onShowToast("Conversation Deleted")
                                        },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = ShadcnTokens.Card,
            title = { Text("Clear all conversation history?", color = ShadcnTokens.Foreground) },
            text = {
                Text(
                    "All saved voice and Nova AI chat transcripts on this device will be permanently deleted.",
                    color = ShadcnTokens.MutedForeground,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        NovaHistoryStore.clearHistory()
                        confirmClear = false
                        onShowToast("History Cleared")
                    },
                ) { Text("Clear", color = ShadcnTokens.Destructive) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text("Cancel", color = ShadcnTokens.Foreground)
                }
            },
        )
    }
}

private fun formatTimestamp(ts: Long): String =
    SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH).format(Date(ts))

private fun formatTimeOnly(ts: Long): String =
    SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date(ts))
