package io.fyno.inapp.sample

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.fyno.inapp.compose.FynoNotificationBell
import io.fyno.inapp.core.FynoInApp

/**
 * Flavor `withUi`: the parent app renders its own screen and simply places the
 * SDK's bell in its top bar. Tapping the bell opens the notification centre.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(client: FynoInApp) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Your App") },
                actions = {
                    // The whole SDK UI integration is this one line. Tapping it
                    // opens FynoNotificationCenterActivity; attachments open in
                    // the SDK's in-app media viewer.
                    FynoNotificationBell(
                        client = client,
                        onMessageClick = { /* deep-link via notificationContent.actionUrl */ },
                        onButtonClick = { _, button -> println("button: ${button.actionUrl}") },
                        onQuickReply = { _, reply -> println("quick reply: ${reply.payload}") },
                    )
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Parent app content", style = MaterialTheme.typography.titleMedium)
            Text(
                "Tap the bell to open the Fyno notification centre as its own " +
                    "screen. The badge tracks unread count from SDK state.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
