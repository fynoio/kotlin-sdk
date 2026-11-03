package io.fyno.kotlin_sdk

import android.content.Context
import com.google.firebase.messaging.RemoteMessage
import io.fyno.callback.FynoCallback
import io.fyno.callback.models.MessageStatus
import io.fyno.core.FynoCore
import io.fyno.core.RequestHandler
import io.fyno.core.utils.LogLevel
import io.fyno.pushlibrary.FynoPush
import io.fyno.pushlibrary.models.PushRegion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

public object FynoSdk {
    // One thread: init -> identify -> registerPush run in call order and never race.
    // Each step only writes to the local queue, so this thread is never held up by the network.
    private val ops = CoroutineScope(
        SupervisorJob() + Executors.newSingleThreadExecutor().asCoroutineDispatcher() + RequestHandler.exceptionHandler
    )

    /** On-prem: set manifest meta-data `io.fyno.sdk.BASE_URL` to your https API root. */
    fun initialize(
        context: Context,
        workspaceId: String,
        integrationId: String,
        userId: String? = null,
        version: String = "live"
    ) {
        val app = context.applicationContext
        ops.launch { FynoCore.initialize(app, workspaceId, integrationId, version, userId) }
    }

    fun updateStatus(context: Context, callback_url: String, status: MessageStatus) {
        FynoCallback().updateStatus(context.applicationContext, callback_url, status)
    }

    fun registerPush(
        xiaomiApplicationId: String? = "",
        xiaomiApplicationKey: String? = "",
        pushRegion: PushRegion? = PushRegion.INDIA,
    ) {
        ops.launch { FynoPush().registerPush(xiaomiApplicationId, xiaomiApplicationKey, pushRegion) }
    }

    fun registerInapp(integrationId: String) {
        ops.launch { FynoPush().registerInapp(integrationId) }
    }

    fun identify(uniqueId: String, userName: String? = null) {
        ops.launch { FynoCore.identify(uniqueId, userName, true) }
    }

    fun resetUser() {
        ops.launch { FynoCore.resetUser() }
    }

    fun resetConfig() {
        ops.launch { FynoCore.resetConfig() }
    }

    fun setLogLevel(level: LogLevel) {
        FynoCore.setLogLevel(level)
    }

    fun mergeProfile(oldDistinctId: String, newDistinctId: String) {
        ops.launch { FynoCore.mergeProfile(oldDistinctId, newDistinctId) }
    }

    fun updateName(name: String) {
        ops.launch { FynoCore.updateName(name) }
    }

    /** Requests stored on the device that Fyno has not accepted yet. Call off the main thread. */
    fun pendingRequestCount(context: Context): Int = FynoCore.pendingRequestCount(context)

    /** For apps with their own FirebaseMessagingService: forward from onNewToken. */
    fun onNewToken(context: Context, token: String) = FynoPush.onNewToken(context, token)

    /** Forward from onMessageReceived. Returns true if Fyno handled (showed) the message. */
    fun onMessageReceived(context: Context, message: RemoteMessage): Boolean =
        FynoPush.onMessageReceived(context, message)
}
