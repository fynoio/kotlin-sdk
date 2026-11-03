package io.fyno.inapp.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.model.DiagnosticEntry
import io.fyno.inapp.model.DiagnosticLevel
import io.fyno.inapp.model.InAppError
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon

/** Inline banner describing the current error, with its originating event. */
@Composable
fun FynoErrorBanner(error: InAppError, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    error.type.name + (error.event?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    error.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                error.code?.let {
                    Text(
                        "code: $it",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            if (error.retryable && onRetry != null) {
                TextButton(onClick = onRetry) { Text("Retry") }
            }
        }
    }
}

/**
 * Collapsible live log panel. Populated only when
 * `FynoInAppConfig.diagnosticsEnabled` is true; shows a hint otherwise so a
 * developer is not left staring at an empty box.
 */
@Composable
fun FynoDiagnosticsPanel(client: FynoInApp, modifier: Modifier = Modifier) {
    val entries by client.diagnostics.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }

    Column(modifier.fillMaxWidth()) {
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (expanded) Icons.Filled.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    "SDK logs (${entries.size})",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            if (expanded && entries.isNotEmpty()) {
                TextButton(onClick = { client.clearDiagnostics() }) { Text("Clear") }
            }
        }
        if (expanded) {
            if (entries.isEmpty()) {
                Text(
                    "No entries. Set diagnosticsEnabled = true in FynoInAppConfig.",
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                LazyColumn(Modifier.heightIn(max = 260.dp).background(Color(0xFF101418))) {
                    items(entries) { e -> DiagnosticRow(e) }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(entry: DiagnosticEntry) {
    val color = when (entry.level) {
        DiagnosticLevel.ERROR -> Color(0xFFFF6B6B)
        DiagnosticLevel.WARN -> Color(0xFFFFC857)
        DiagnosticLevel.INFO -> Color(0xFF8FD3F4)
        DiagnosticLevel.DEBUG -> Color(0xFF9AA5B1)
    }
    Text(
        entry.format(),
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
        color = color,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        maxLines = 1,
    )
}
