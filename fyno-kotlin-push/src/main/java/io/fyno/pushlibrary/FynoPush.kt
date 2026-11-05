package io.fyno.pushlibrary

import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.RemoteMessage
import io.fyno.callback.FynoCallback
import io.fyno.callback.models.MessageStatus
import io.fyno.pushlibrary.helper.NotificationHelper.isFynoMessage
import io.fyno.pushlibrary.helper.NotificationHelper.rawMessage
import io.fyno.pushlibrary.helper.NotificationHelper.renderFCMMessage
import io.fyno.core.FynoCore
import io.fyno.core.FynoUser
import io.fyno.core.RequestHandler
import io.fyno.core.utils.FynoContextCreator
import io.fyno.core.utils.Logger
import io.fyno.pushlibrary.firebase.FcmHandlerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class FynoPush {
    private lateinit var pushCallbacks: FynoCallbacks

    fun showPermissionDialog(appContext: Context, delay: Long = 0) {
        Log.i(FynoCore.TAG, "showPermissionDialog: Im triggered")
        if (Build.VERSION.SDK_INT <= 24)
            return
        CoroutineScope(Dispatchers.IO + RequestHandler.exceptionHandler).launch {
            delay(delay)
            if(!FynoContextCreator.isInitialized()){
                Logger.w(FcmHandlerService.TAG, "Fyno SDK is not initialized")
                return@launch
            }
            val intent = Intent(appContext, GetPermissions::class.java)
            val mNotificationManager =
                appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!mNotificationManager.areNotificationsEnabled())
                appContext.startActivity(intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK))
            Logger.i(FcmHandlerService.TAG, "Notification Permissions are allowed")
            if(FynoContextCreator.isInitialized())
                FynoUser.getFcmToken()?.let { FynoUser.setFcmToken(it) }
            else
                Logger.w(FcmHandlerService.TAG, "Fyno SDK is not initialized")
        }
    }

    private fun registerFCM(FCM_Integration_Id: String) {
        try {
            if (!FynoContextCreator.isInitialized()) return
            FynoUser.setFynoIntegration(FCM_Integration_Id)
            val app = FynoContextCreator.getContext()!!.applicationContext
            if (FirebaseApp.initializeApp(app) == null && FirebaseApp.getApps(app).isEmpty()) {
                Logger.w(FcmHandlerService.TAG, "Firebase is not configured: add google-services.json (with the google-services plugin) or initialize FirebaseApp before registerPush()")
                return
            }
            saveFcmToken()
        } catch (e: Exception) {
            Logger.w(FcmHandlerService.TAG, "Unable to register FCM: ${e.message}")
        }
    }

    private fun saveFcmToken() {
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val token = task.result.toString()
                    Logger.i(FynoCore.TAG, "Fetching FCM registration token: $token")
                    FynoUser.setFcmToken(token)
                    return@addOnCompleteListener
                } else {
                    Logger.d(
                        ContentValues.TAG,
                        "Fetching FCM registration token failed - ${task.exception}",
                    )
                    return@addOnCompleteListener
                }
            }
        } catch (e: Exception) {
            e.message?.let { Logger.d(FynoCore.TAG, it) }
        }
    }

    fun registerPush() {
        if (!FynoContextCreator.isInitialized()) {
            Logger.w(
                "FynoSDK",
                "registerPush: Fyno SDK is not initialized",
            )
            return;
        }
        val fynoIntegrationId = FynoUser.getFynoIntegration();
        if (fynoIntegrationId.isEmpty()) {
            Logger.w(
                "FynoSDK",
                "registerPush: FCM Integration ID is required, received null",
            )
            return;
        }
        registerFCM(fynoIntegrationId)
    }

    fun registerInapp(integration: String) {
        if (!FynoContextCreator.isInitialized()) {
            Logger.w(
                "FynoSDK",
                "Fyno context is not initialised",
            )
            return;
        }

        if (FynoUser.getIdentity().isEmpty()) {
            Logger.w(
                "FynoSDK",
                "User is not identified",
            )
            return;
        }

        FynoUser.setInapp(FynoUser.getIdentity(), integration)
    }


    fun setPushNotificationCallback(callback: FynoCallbacks) {
        this.pushCallbacks = callback
        FcmHandlerService().setNotificationCallbacks(callback)
    }

    fun getPushNotificationCallback(): FynoCallbacks? {
        if (this::pushCallbacks.isInitialized)
            return pushCallbacks

        return null
    }

    companion object {
        /**
         * For apps with their own FirebaseMessagingService: call from its onNewToken so the token reaches Fyno.
         */
        @JvmStatic
        fun onNewToken(context: Context, token: String) {
            FynoCore.attach(context)
            FynoUser.setFcmToken(token)
        }

        /**
         * For apps with their own FirebaseMessagingService: call from onMessageReceived.
         * Returns true if it was a Fyno message and has been shown; otherwise the app should handle it.
         */
        @JvmStatic
        fun onMessageReceived(context: Context, message: RemoteMessage): Boolean {
            FynoCore.attach(context)
            if (message.isFynoMessage()) {
                renderFCMMessage(context, message.rawMessage())
                return true
            }
            message.data["callback"]?.takeIf { it.isNotEmpty() }?.let {
                FynoCallback().updateStatus(context.applicationContext, it, MessageStatus.RECEIVED)
            }
            return false
        }
    }
}
