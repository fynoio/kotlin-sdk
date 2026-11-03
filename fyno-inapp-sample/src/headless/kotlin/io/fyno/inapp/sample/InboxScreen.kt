package io.fyno.inapp.sample

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.model.DiagnosticLevel
import io.fyno.inapp.model.ReadFilter

/**
 * Flavor `headless`: the SDK ships NO UI. Everything below is built from
 * `client.state` and `client.diagnostics` - fyno-inapp-compose is not on the
 * classpath here, which is what makes this a real demonstration of the split.
 */
@Composable
fun InboxScreen(client: FynoInApp) {
    val state by client.state.collectAsStateWithLifecycle()
    val logs by client.diagnostics.collectAsStateWithLifecycle()
    var showLogs by rememberSaveable { mutableStateOf(true) }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Headless mode", style = MaterialTheme.typography.titleMedium)
        Text(
            "connection=${state.connection}  unread=${state.unreadCount}  total=${state.totalCount}",
            style = MaterialTheme.typography.labelSmall,
        )

        // Error surface: type, originating socket event, code and retryability.
        state.error?.let { err ->
            Surface(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Column(Modifier.padding(10.dp)) {
                    Text(err.describe(), style = MaterialTheme.typography.bodySmall)
                    if (err.retryable) {
                        TextButton(onClick = { client.refresh() }) { Text("Retry") }
                    }
                }
            }
        }

        // Read filter is local; tag filter goes to the server. Built from SDK state.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ReadFilter.entries.forEach { rf ->
                TextButton(onClick = { client.setReadFilter(rf) }) {
                    Text(
                        if (rf == state.readFilter) "[${rf.name}]" else rf.name,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { client.setTagFilter(null) }) {
                Text(if (state.tagFilter == null) "[all tags]" else "all tags",
                    style = MaterialTheme.typography.labelSmall)
            }
            state.availableTags.forEach { tag ->
                TextButton(onClick = { client.setTagFilter(tag) }) {
                    Text(if (tag == state.tagFilter) "[#$tag]" else "#$tag",
                        style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (state.readFilter == ReadFilter.Unread) {
            Text("unread filtered from loaded messages",
                style = MaterialTheme.typography.labelSmall)
        }

        val shown = state.visibleMessages
        Box(Modifier.weight(1f)) {
            val listState = rememberLazyListState()

            // Lazy load: ask for the next page as the tail scrolls into view.
            val shouldLoadMore by remember {
                derivedStateOf {
                    val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                    shown.isNotEmpty() && last >= shown.size - 3
                }
            }
            LaunchedEffect(shouldLoadMore, state.pagination.hasMore) {
                if (shouldLoadMore && state.pagination.hasMore) client.loadNext()
            }

            LazyColumn(state = listState) {
                items(shown, key = { it.id }) { m ->
                    val c = m.notificationContent
                    Column(Modifier.fillMaxWidth().clickable { client.markAsRead(m) }
                        .padding(vertical = 6.dp)) {
                        Text("${if (m.isRead) "  " else "* "}${c.title ?: m.id}")
                        c.normalizedTag?.let {
                            Text("  #$it", style = MaterialTheme.typography.labelSmall)
                        }
                        // Rich content rendered by the app, from SDK state.
                        if (c.attachments.isNotEmpty()) {
                            Text("  attachments: " + c.attachments.joinToString {
                                "${it.type.name.lowercase()}:${it.name ?: it.url.takeLast(18)}"
                            }, style = MaterialTheme.typography.labelSmall)
                        }
                        if (c.buttons.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                c.buttons.forEach { b ->
                                    TextButton(onClick = { client.markAsClicked(m.id) }) {
                                        Text(b.label, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                        if (c.quickReplies.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                c.quickReplies.forEach { r ->
                                    TextButton(onClick = { /* host app handles the reply */ }) {
                                        Text("↩ ${r.label}",
                                            style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
                if (state.pagination.isLoadingMore) {
                    item {
                        Text("loading…", Modifier.padding(8.dp),
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { client.markAllAsRead() }) { Text("Mark all read") }
            TextButton(onClick = { client.refresh() }) { Text("Refresh") }
        }

        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().clickable { showLogs = !showLogs }.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("${if (showLogs) "▼" else "▶"} SDK logs (${logs.size})",
                style = MaterialTheme.typography.labelLarge)
            if (showLogs) TextButton(onClick = { client.clearDiagnostics() }) { Text("Clear") }
        }
        if (showLogs) {
            if (logs.isEmpty()) {
                Text(
                    "No entries yet. diagnosticsEnabled must be true in FynoInAppConfig.",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                LazyColumn(Modifier.heightIn(max = 240.dp).background(Color(0xFF101418))) {
                    items(logs) { e ->
                        Text(
                            e.format(),
                            Modifier.fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            color = when (e.level) {
                                DiagnosticLevel.ERROR -> Color(0xFFFF6B6B)
                                DiagnosticLevel.WARN -> Color(0xFFFFC857)
                                DiagnosticLevel.INFO -> Color(0xFF8FD3F4)
                                DiagnosticLevel.DEBUG -> Color(0xFF9AA5B1)
                            },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
