package io.fyno.inapp.compose

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.model.Attachment
import io.fyno.inapp.model.InAppMessage
import io.fyno.inapp.model.MessageButton
import io.fyno.inapp.model.QuickReply

/**
 * Holds the client and callbacks for [FynoNotificationCenterActivity].
 *
 * An Activity is created by the system, so it cannot be handed a client through
 * its constructor, and [FynoInApp] is not serialisable into an Intent. The host
 * app sets this once; the bell does it automatically.
 */
object FynoCenterHost {
    @Volatile var client: FynoInApp? = null
    @Volatile var onMessageClick: (InAppMessage) -> Unit = {}
    @Volatile var onButtonClick: (InAppMessage, MessageButton) -> Unit = { _, _ -> }
    @Volatile var onQuickReply: (InAppMessage, QuickReply) -> Unit = { _, _ -> }
    @Volatile var onAttachmentClick: ((InAppMessage, Attachment) -> Unit)? = null

    /** Registers [client] and launches the notification centre. */
    fun open(
        context: Context,
        client: FynoInApp,
        onMessageClick: (InAppMessage) -> Unit = {},
        onButtonClick: (InAppMessage, MessageButton) -> Unit = { _, _ -> },
        onQuickReply: (InAppMessage, QuickReply) -> Unit = { _, _ -> },
        onAttachmentClick: ((InAppMessage, Attachment) -> Unit)? = null,
    ) {
        this.client = client
        this.onMessageClick = onMessageClick
        this.onButtonClick = onButtonClick
        this.onQuickReply = onQuickReply
        this.onAttachmentClick = onAttachmentClick
        context.startActivity(
            Intent(context, FynoNotificationCenterActivity::class.java).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }
}

/**
 * Full-screen notification centre.
 *
 * Launch with [FynoCenterHost.open], or place [FynoNotificationBell] which does
 * it for you. Declared in the library manifest, so host apps add nothing.
 */
class FynoNotificationCenterActivity : ComponentActivity() {

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val client = FynoCenterHost.client
        if (client == null) {
            // Nothing to show without a client; closing beats an empty screen.
            finish()
            return
        }

        setContent {
            FynoTheme {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text("Notifications") },
                            navigationIcon = {
                                IconButton(onClick = { finish() }) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back",
                                    )
                                }
                            },
                        )
                    },
                ) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding)) {
                        FynoNotificationCenter(
                            client = client,
                            onMessageClick = FynoCenterHost.onMessageClick,
                            onButtonClick = FynoCenterHost.onButtonClick,
                            onQuickReply = FynoCenterHost.onQuickReply,
                            onAttachmentClick = FynoCenterHost.onAttachmentClick,
                        )
                    }
                }
            }
        }
    }
}
