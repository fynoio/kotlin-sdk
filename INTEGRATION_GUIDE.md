# Fyno SDK Integration & Implementation Guide

This guide details the complete implementation for integrating both the **Push SDK** and **In-App SDK** in Android applications using a **custom `FirebaseMessagingService`** with manual status reporting via `updateStatus`.

---

# 1. Push SDK Integration Guide

## 1.1 Overview
When your application manages push notifications using a custom `FirebaseMessagingService`, you intercept FCM push messages directly, extract Fyno's `callback` URL from the message data payload, and invoke `FynoSdk.updateStatus(...)` (or `FynoCallback().updateStatus(...)`) to report delivery states (`RECEIVED`, `OPENED`, `CLICKED`, `DISMISSED`).

---

## 1.2 Prerequisites & Manifest Setup

### `AndroidManifest.xml`
Add the base URL meta-data inside `<application>` if using a custom/on-premise endpoint (defaults to `https://api.fyno.io/v1`):

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />

    <application ...>
        <!-- Optional: Custom API Base URL -->
        <meta-data
            android:name="io.fyno.sdk.BASE_URL"
            android:value="https://api.fyno.io/v1" />

        <!-- Register your custom Firebase Messaging Service -->
        <service
            android:name=".MyFirebaseMessagingService"
            android:exported="false">
            <intent-filter>
                <action android:name="com.google.firebase.MESSAGING_EVENT" />
            </intent-filter>
        </service>
    </application>
</manifest>
```

---

## 1.3 App & User Lifecycle Flow

```
   ┌─────────────────────────────────────────────────────────┐
   │ 1. App Launch                                           │
   │    FynoSdk.initialize(context, workspaceId, integration)│
   └───────────────────────────┬─────────────────────────────┘
                               │
   ┌───────────────────────────▼─────────────────────────────┐
   │ 2. Initial Screen / Token Sync                          │
   │    FynoSdk.registerPush()                               │
   └───────────────────────────┬─────────────────────────────┘
                               │
   ┌───────────────────────────▼─────────────────────────────┐
   │ 3. User Login                                           │
   │    FynoSdk.identify(userId, userName)                   │
   └───────────────────────────┬─────────────────────────────┘
                               │
   ┌───────────────────────────▼─────────────────────────────┐
   │ 4. Logout                                               │
   │    FynoSdk.resetUser()                                  │
   └─────────────────────────────────────────────────────────┘
```

### SDK Code Implementation

```kotlin
import android.app.Application
import io.fyno.kotlin_sdk.FynoSdk

class AppController : Application() {
    override fun onCreate() {
        super.onCreate()

        // 1. Initialize on App Launch (maintains state across restarts)
        FynoSdk.initialize(
            context = this,
            workspaceId = "YOUR_WORKSPACE_ID",
            integrationId = "YOUR_FCM_INTEGRATION_ID"
        )
    }
}

// 2. Register Push on initial/main screen
FynoSdk.registerPush()

// 3. Identify user on Login (merges anonymous state with actual profile)
fun onUserLogin(userId: String, userName: String?) {
    FynoSdk.identify(uniqueId = userId, userName = userName)
}

// 4. Update Profile Name
fun onProfileUpdate(newName: String) {
    FynoSdk.updateName(newName)
}

// 5. Logout User (detaches push tokens & creates temp anonymous profile)
fun onUserLogout() {
    FynoSdk.resetUser()
}
```

---

## 1.4 Custom `FirebaseMessagingService` Implementation

Forward token updates to Fyno via `FynoSdk.onNewToken` and extract the `callback` URL from incoming data payloads to report status updates.

```kotlin
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import io.fyno.callback.models.MessageStatus
import io.fyno.kotlin_sdk.FynoSdk

class MyFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        // Pass the fresh token to Fyno SDK
        FynoSdk.onNewToken(applicationContext, token)
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)

        val data = remoteMessage.data
        val callbackUrl = data["callback"] // Or data["callback_url"]

        // 1. Report RECEIVED status immediately
        if (!callbackUrl.isNullOrEmpty()) {
            FynoSdk.updateStatus(
                context = applicationContext,
                callback_url = callbackUrl,
                status = MessageStatus.RECEIVED
            )
        }

        // 2. Build & display your local notification using PendingIntents
        showLocalNotification(remoteMessage, callbackUrl)
    }

    private fun showLocalNotification(remoteMessage: RemoteMessage, callbackUrl: String?) {
        val notificationId = System.currentTimeMillis().toInt()
        val title = remoteMessage.notification?.title ?: remoteMessage.data["title"] ?: "Notification"
        val body = remoteMessage.notification?.body ?: remoteMessage.data["body"] ?: ""
        val payloadExtra = remoteMessage.data["raw_payload"] ?: remoteMessage.data.toString()

        // Content Intent (Notification Clicked)
        val contentIntent = Intent(this, TargetActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("callback_url", callbackUrl)
            putExtra("notification_payload", payloadExtra)
        }
        val pendingContentIntent = PendingIntent.getActivity(
            this,
            notificationId,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Delete Intent (Notification Dismissed/Swiped away)
        val dismissIntent = Intent(this, NotificationDismissedReceiver::class.java).apply {
            putExtra("callback_url", callbackUrl)
            putExtra("notification_payload", payloadExtra)
        }
        val pendingDismissIntent = PendingIntent.getBroadcast(
            this,
            notificationId,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Build notification
        val builder = NotificationCompat.Builder(this, "default_channel_id")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(pendingContentIntent)
            .setDeleteIntent(pendingDismissIntent)

        // Example Action Button: "Accept"
        val actionIntent = Intent(this, NotificationActionReceiver::class.java).apply {
            putExtra("callback_url", callbackUrl)
            putExtra("action_name", "ACCEPT")
            putExtra("button_label", "Accept")
            putExtra("notification_id", notificationId)
        }
        val pendingActionIntent = PendingIntent.getBroadcast(
            this,
            notificationId + 1,
            actionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.addAction(0, "Accept", pendingActionIntent)

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(notificationId, builder.build())
    }
}
```

---

## 1.5 Handling Notification Events (`CLICKED`, `DISMISSED`, `ACTION_CLICKED`)

### A. Notification Clicked Target Activity

```kotlin
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import io.fyno.callback.models.MessageStatus
import io.fyno.kotlin_sdk.FynoSdk

class TargetActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_target)

        handleNotificationIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleNotificationIntent(intent)
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val callbackUrl = intent?.getStringExtra("callback_url")
        if (!callbackUrl.isNullOrEmpty()) {
            // Report CLICKED / OPENED status
            FynoSdk.updateStatus(
                context = applicationContext,
                callback_url = callbackUrl,
                status = MessageStatus.CLICKED
            )
        }
    }
}
```

### B. Notification Dismissed Broadcast Receiver

```kotlin
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.fyno.callback.models.MessageStatus
import io.fyno.kotlin_sdk.FynoSdk

class NotificationDismissedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val callbackUrl = intent.getStringExtra("callback_url")
        if (!callbackUrl.isNullOrEmpty()) {
            // Report DISMISSED status
            FynoSdk.updateStatus(
                context = context.applicationContext,
                callback_url = callbackUrl,
                status = MessageStatus.DISMISSED
            )
        }
    }
}
```

### C. Action Button Clicked Broadcast Receiver

To send action button details (e.g. button name/label) when a user clicks an action button, pass the action details using `FynoCallback`:

```kotlin
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.fyno.callback.FynoCallback
import io.fyno.callback.models.MessageStatus
import org.json.JSONObject

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val callbackUrl = intent.getStringExtra("callback_url")
        val actionName = intent.getStringExtra("action_name")
        val buttonLabel = intent.getStringExtra("button_label")
        val notificationId = intent.getIntExtra("notification_id", -1)

        if (!callbackUrl.isNullOrEmpty()) {
            val actionDetails = JSONObject().apply {
                put("label", buttonLabel) // Button name (e.g., "Accept")
                put("action", actionName) // Action key (e.g., "ACCEPT")
            }

            // Report CLICKED status with action button details
            FynoCallback().updateStatus(
                context = context.applicationContext,
                callback_url = callbackUrl,
                status = MessageStatus.CLICKED,
                action = actionDetails
            )
        }

        // Cancel notification after action click
        if (notificationId != -1) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(notificationId)
        }
    }
}
```

---

# 2. In-App SDK Integration Guide

## 2.1 Overview
The In-App SDK enables real-time, stateful in-app notification centers and bell widgets over WebSocket / TLS.

---

## 2.2 Initialization & Configuration

Initialize `FynoInAppConfig` and instantiate `FynoInApp`:

```kotlin
import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.core.FynoInAppConfig

val config = FynoInAppConfig(
    wsId = "YOUR_WORKSPACE_ID",
    apiKey = "YOUR_API_KEY",
    integrationId = "YOUR_INAPP_INTEGRATION_ID",
    userId = "USER_DISTINCT_ID", // Or active userId
    signature = "HMAC_SIGNATURE_IF_REQUIRED", // Optional signature security
    endpoint = "https://inapp.fyno.io" // Optional custom endpoint
)

val fynoInApp = FynoInApp(context = applicationContext, config = config)
```

---

## 2.3 User Lifecycle Management (`reset` / Logout)

When the user logs out of the app, invoke `reset()` on `FynoInApp` to close sockets, stop reconnection timers, and purge cached messages:

```kotlin
// Coroutine / Suspend function:
suspend fun logoutInAppUser() {
    fynoInApp.reset()
}

// Java / Callback-friendly:
fun logoutInAppUserAsync() {
    fynoInApp.resetAsync {
        // Cleanup completed
    }
}
```

---

## 2.4 UI Integration Options

### Option A: Jetpack Compose Notification Centre (`fyno-inapp-compose`)

Render the turnkey Jetpack Compose Notification Centre directly into your UI:

```kotlin
import androidx.compose.runtime.Composable
import io.fyno.inapp.compose.NotificationCentre

@Composable
fun InAppNotificationScreen(fynoInApp: FynoInApp) {
    NotificationCentre(
        fynoInApp = fynoInApp,
        onNotificationClick = { message ->
            // Action taken when user taps a notification item
        }
    )
}
```

### Option B: Headless / Custom UI (`fyno-inapp-core`)

Observe real-time state changes and render custom UI:

```kotlin
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

lifecycleScope.launch {
    fynoInApp.state.collectLatest { state ->
        val unreadCount = state.unreadCount
        val messages = state.messages
        // Update custom Badge or Notification List View
    }
}
```

---

# 3. Status Reference Summary

| Status Enum | Trigger Event | Method Call |
| :--- | :--- | :--- |
| `MessageStatus.RECEIVED` | Push received in `onMessageReceived` | `FynoSdk.updateStatus(context, callbackUrl, MessageStatus.RECEIVED)` |
| `MessageStatus.CLICKED` | Notification tapped by user | `FynoSdk.updateStatus(context, callbackUrl, MessageStatus.CLICKED)` |
| `MessageStatus.CLICKED` *(with action details)* | Action button tapped by user | `FynoCallback().updateStatus(context, callbackUrl, MessageStatus.CLICKED, JSONObject().put("label", "Accept"))` |
| `MessageStatus.DISMISSED` | Notification swiped away by user | `FynoSdk.updateStatus(context, callbackUrl, MessageStatus.DISMISSED)` |
