package io.fyno.inapp.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.model.*

/** Trigger the next page when within this many items of the end. */
private const val LOAD_MORE_THRESHOLD = 3

@Composable
fun FynoNotificationCenter(
    client: FynoInApp,
    modifier: Modifier = Modifier,
    onMessageClick: (InAppMessage) -> Unit = {},
    onButtonClick: (InAppMessage, MessageButton) -> Unit = { _, _ -> },
    onQuickReply: (InAppMessage, QuickReply) -> Unit = { _, _ -> },
    /** Defaults to the in-app viewer; override to handle attachments yourself. */
    onAttachmentClick: ((InAppMessage, Attachment) -> Unit)? = null,
) {
    val state by client.state.collectAsStateWithLifecycle()
    var viewing by remember { mutableStateOf<Attachment?>(null) }
    val shown = state.visibleMessages

    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {

        ConnectionStrip(state.connection)

        FynoFilterTabs(client = client, state = state)

        state.error?.let { err ->
            FynoErrorBanner(error = err, onRetry = { client.refresh() })
        }

        Box(Modifier.weight(1f)) {
            when {
                // Skeletons rather than a blocking spinner on first load.
                state.isLoading && shown.isEmpty() -> SkeletonList()

                shown.isEmpty() -> EmptyState(
                    hasFilter = state.tagFilter != null || state.readFilter != ReadFilter.All,
                    onClearFilters = {
                        client.setTagFilter(null)
                        client.setReadFilter(ReadFilter.All)
                    },
                    onRefresh = { client.refresh() },
                )

                else -> MessageList(
                    client = client,
                    state = state,
                    shown = shown,
                    onMessageClick = onMessageClick,
                    onButtonClick = onButtonClick,
                    onQuickReply = onQuickReply,
                    onAttachmentClick = { msg, a ->
                        if (onAttachmentClick != null) onAttachmentClick(msg, a)
                        else viewing = a
                    },
                )
            }
        }

        BulkActionBar(
            unreadCount = state.unreadCount,
            enabled = shown.isNotEmpty(),
            onMarkAllRead = { client.markAllAsRead() },
            onDeleteAll = { client.deleteAllMessages() },
        )
    }

    viewing?.let { FynoMediaViewer(attachment = it, onDismiss = { viewing = null }) }
}

@Composable
private fun ConnectionStrip(connection: ConnectionState) {
    val offline = connection !is ConnectionState.Connected
    AnimatedVisibility(visible = offline, enter = fadeIn(tween(200))) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Filled.WifiOff, null,
                Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                when (connection) {
                    is ConnectionState.Connecting -> "Connecting…"
                    is ConnectionState.Reconnecting -> "Reconnecting (attempt ${connection.attempt})"
                    is ConnectionState.Failed -> connection.reason
                    else -> "Offline — showing saved notifications"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MessageList(
    client: FynoInApp,
    state: InAppState,
    shown: List<InAppMessage>,
    onMessageClick: (InAppMessage) -> Unit,
    onButtonClick: (InAppMessage, MessageButton) -> Unit,
    onQuickReply: (InAppMessage, QuickReply) -> Unit,
    onAttachmentClick: (InAppMessage, Attachment) -> Unit,
) {
    val listState = rememberLazyListState()
    val shouldLoadMore by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            shown.isNotEmpty() && last >= shown.size - LOAD_MORE_THRESHOLD
        }
    }
    LaunchedEffect(shouldLoadMore, state.pagination.hasMore) {
        if (shouldLoadMore && state.pagination.hasMore) client.loadNext()
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(bottom = 8.dp),
    ) {
        items(shown, key = { it.id }) { msg ->
            NotificationRow(
                message = msg,
                onClick = {
                    client.markAsRead(msg)
                    client.markAsClicked(msg.id)
                    onMessageClick(msg)
                },
                onDelete = { client.deleteMessage(msg) },
                onButtonClick = { b -> client.markAsClicked(msg.id); onButtonClick(msg, b) },
                onQuickReply = { r -> onQuickReply(msg, r) },
                onAttachmentClick = { a -> onAttachmentClick(msg, a) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (state.pagination.isLoadingMore) {
            item {
                Box(
                    Modifier.fillMaxWidth().padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }
            }
        }
    }
}

@Composable
private fun NotificationRow(
    message: InAppMessage,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onButtonClick: (MessageButton) -> Unit,
    onQuickReply: (QuickReply) -> Unit,
    onAttachmentClick: (Attachment) -> Unit,
) {
    var appeared by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id) { appeared = true }

    AnimatedVisibility(
        visible = appeared,
        enter = fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 6 },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(
                    if (message.isRead) MaterialTheme.colorScheme.background
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                )
                .clickable(onClick = onClick)
                .padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
        ) {
            // Unread marker: a dot AND bold text, never colour alone.
            Box(
                Modifier.padding(top = 6.dp, end = 12.dp).size(8.dp).clip(CircleShape)
                    .background(
                        if (message.isRead) androidx.compose.ui.graphics.Color.Transparent
                        else MaterialTheme.colorScheme.primary
                    )
            )

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    message.notificationContent.title ?: "Notification",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (message.isRead) FontWeight.Normal else FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                message.notificationContent.body?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                message.notificationContent.normalizedTag?.let { tag ->
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            tag,
                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                val c = message.notificationContent
                if (c.attachments.isNotEmpty() || c.buttons.isNotEmpty() ||
                    c.quickReplies.isNotEmpty()
                ) {
                    FynoRichContent(
                        message = message,
                        modifier = Modifier.padding(top = 2.dp),
                        onButtonClick = { _, b -> onButtonClick(b) },
                        onQuickReply = { _, r -> onQuickReply(r) },
                        onAttachmentClick = { _, a -> onAttachmentClick(a) },
                    )
                }
            }

            IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                Icon(
                    Icons.Filled.DeleteOutline,
                    contentDescription = "Delete notification",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BulkActionBar(
    unreadCount: Int,
    enabled: Boolean,
    onMarkAllRead: () -> Unit,
    onDeleteAll: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onMarkAllRead,
            enabled = enabled && unreadCount > 0,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Icon(Icons.Filled.DoneAll, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Mark all read")
        }
        TextButton(
            onClick = { confirmDelete = true },
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp),
            colors = ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.error,
            ),
        ) {
            Icon(Icons.Filled.DeleteOutline, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Clear all")
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Clear all notifications?") },
            text = { Text("This removes every notification from your inbox. It can't be undone.") },
            confirmButton = {
                TextButton(
                    onClick = { confirmDelete = false; onDeleteAll() },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) { Text("Clear all") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun EmptyState(
    hasFilter: Boolean,
    onClearFilters: () -> Unit,
    onRefresh: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Filled.NotificationsNone,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            if (hasFilter) "Nothing matches these filters" else "You're all caught up",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (hasFilter) "Try clearing the filters, or scroll to load older notifications."
            else "New notifications will appear here as they arrive.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        if (hasFilter) {
            Button(onClick = onClearFilters, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Clear filters")
            }
        } else {
            OutlinedButton(onClick = onRefresh, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Refresh")
            }
        }
    }
}

/** Shimmer-free skeleton: reserves the row shape so nothing shifts when data lands. */
@Composable
private fun SkeletonList() {
    Column(Modifier.fillMaxSize()) {
        repeat(6) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SkeletonBar(0.55f)
                    SkeletonBar(0.9f)
                    SkeletonBar(0.35f)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun SkeletonBar(widthFraction: Float) {
    Box(
        Modifier
            .fillMaxWidth(widthFraction)
            .height(12.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    )
}
