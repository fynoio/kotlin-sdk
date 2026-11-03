package io.fyno.inapp.compose

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.model.Attachment
import io.fyno.inapp.model.InAppMessage
import io.fyno.inapp.model.MessageButton
import io.fyno.inapp.model.QuickReply

/**
 * Drop-in entry point: a bell with an unread badge that opens the notification
 * centre as its own screen.
 *
 * ```kotlin
 * TopAppBar(actions = { FynoNotificationBell(client) })
 * ```
 */
@Composable
fun FynoNotificationBell(
    client: FynoInApp,
    modifier: Modifier = Modifier,
    /** Custom icon slot. Defaults to a Material bell. */
    icon: @Composable () -> Unit = {
        Icon(Icons.Filled.Notifications, contentDescription = null)
    },
    /** Cap shown on the badge before it becomes "N+". */
    maxBadgeCount: Int = 99,
    onMessageClick: (InAppMessage) -> Unit = {},
    onButtonClick: (InAppMessage, MessageButton) -> Unit = { _, _ -> },
    onQuickReply: (InAppMessage, QuickReply) -> Unit = { _, _ -> },
    /** Null uses the built-in in-app media viewer. */
    onAttachmentClick: ((InAppMessage, Attachment) -> Unit)? = null,
) {
    val state by client.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val label = when {
        state.unreadCount > 0 -> "Notifications, ${state.unreadCount} unread"
        state.hasUnseenNotifications -> "Notifications, new items"
        else -> "Notifications"
    }

    BadgedBox(
        modifier = modifier,
        badge = {
            if (state.unreadCount > 0) {
                Badge {
                    Text(
                        if (state.unreadCount > maxBadgeCount) "$maxBadgeCount+"
                        else "${state.unreadCount}"
                    )
                }
            } else if (state.hasUnseenNotifications) {
                // Arrived, but the centre has not been opened yet.
                Badge()
            }
        },
    ) {
        IconButton(
            onClick = {
                client.updateLastSeen()
                FynoCenterHost.open(
                    context = context,
                    client = client,
                    onMessageClick = onMessageClick,
                    onButtonClick = onButtonClick,
                    onQuickReply = onQuickReply,
                    onAttachmentClick = onAttachmentClick,
                )
            },
            // Meets the 48dp minimum touch target.
            modifier = Modifier.size(48.dp),
        ) {
            // The slot renders the glyph; the label lives on the button so a
            // custom icon cannot lose it.
            androidx.compose.foundation.layout.Box(
                Modifier.semantics { contentDescription = label },
            ) { icon() }
        }
    }
}
