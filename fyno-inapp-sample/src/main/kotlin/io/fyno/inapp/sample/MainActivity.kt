package io.fyno.inapp.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.core.FynoInAppConfig

class MainActivity : ComponentActivity() {

    private lateinit var client: FynoInApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // NOTE: the signature must be minted by YOUR backend and fetched at runtime.
        // Hardcoding it (or an integration token) in the APK is a credential leak.
        client = FynoInApp.create(
            context = this,
            config = FynoInAppConfig(
                workspaceId = BuildConfigDefaults.WORKSPACE_ID,
                integrationId = BuildConfigDefaults.INTEGRATION_ID,
                userId = BuildConfigDefaults.USER_ID,
                signature = BuildConfigDefaults.SIGNATURE,
                endpoint = BuildConfigDefaults.ENDPOINT,
                debugLogging = true,
                // Populates client.diagnostics for the in-app log panel.
                diagnosticsEnabled = true,
            ),
        )
        client.connect()

        setContent {
            MaterialTheme { Surface { InboxScreen(client) } }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) client.disconnect()
    }
}

/** Placeholder wiring - replace with values fetched from your backend. */
object BuildConfigDefaults {
    const val WORKSPACE_ID = "FYAPE21C7B113IN"
    const val INTEGRATION_ID = "I85332136E1C7"
    const val USER_ID = "demoapp-user"
    const val SIGNATURE = "4ea8a52252b8a31dc7cbb1bf5a6cedafb0245d1584001cdd583f23f25f8eac7c"
    const val ENDPOINT = "https://inapp.dev.fyno.io"
}
