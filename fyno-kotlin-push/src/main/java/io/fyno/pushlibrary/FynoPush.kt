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
import com.xiaomi.channel.commonutils.android.Region
import com.xiaomi.channel.commonutils.logger.LoggerInterface
import com.xiaomi.mipush.sdk.MiPushClient
import io.fyno.core.FynoCore
import io.fyno.core.FynoUser
import io.fyno.core.RequestHandler
import io.fyno.core.utils.FynoContextCreator
import io.fyno.core.utils.Logger
import io.fyno.pushlibrary.firebase.FcmHandlerService
import io.fyno.pushlibrary.mipush.MiPushHelper
import io.fyno.pushlibrary.models.PushRegion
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
            FirebaseApp.initializeApp(FynoContextCreator.getContext()!!.applicationContext)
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

    fun setMiRegion(region: PushRegion) {
        try {
            var miRegion = Region.Global
            when (region) {
                PushRegion.INDIA -> {
                    miRegion = Region.India
                }

                PushRegion.EUROPE -> {
                    miRegion = Region.Europe
                }

                PushRegion.RUSSIA -> {
                    miRegion = Region.Russia
                }

                PushRegion.GLOBAL -> {
                    miRegion = Region.Global
                }

                else -> {
                    Logger.w(
                        FynoCore.TAG + "MiHelper",
                        "setMiRegion: Region not found, Mi supports India,Europe,Russia and Global regions"
                    )
                }
            }
            MiPushClient.setRegion(miRegion)
        } catch (e: Throwable) {
            Logger.w(FynoCore.TAG + "MiHelper", "setMiRegion: Failed to set region")
        }
    }

    /** Returns false when MiPush is not on the classpath or registration throws, so callers can fall back to FCM. */
    fun registerMiPush(App_Id: String, App_Key: String, Integration_Id: String): Boolean {
        if (!hasMiPush()) return false
        return try {
            MiPushClient.registerPush(FynoCore.appContext, App_Id, App_Key)
            FynoUser.setFynoIntegration(Integration_Id)
            com.xiaomi.mipush.sdk.Logger.setLogger(FynoCore.appContext, object : LoggerInterface {
                override fun setTag(tag: String?) {
                    Logger.i(MiPushHelper.TAG, "XMPushTag : $tag")
                }

                override fun log(message: String?) {
                    Logger.i(MiPushHelper.TAG, "$message")
                }

                override fun log(message: String?, throwable: Throwable?) {
                    Logger.w(MiPushHelper.TAG, "$message")
                }
            })
            // The reg id usually arrives later through MiPushHelper.onReceiveRegisterResult.
            MiPushClient.getRegId(FynoCore.appContext)?.takeIf { it.isNotEmpty() }?.let { FynoUser.setMiToken(it) }
            true
        } catch (e: Throwable) { // NoClassDefFoundError is not an Exception
            Logger.w("MiToken", "Mi Push registration failed: ${e.message}")
            false
        }
    }

    private fun hasMiPush() = try {
        Class.forName("com.xiaomi.mipush.sdk.MiPushClient")
        true
    } catch (e: Throwable) {
        false
    }

    private fun identifyOem(model: String): Boolean {
        val brands = listOf(
            "xiaomi",
            "oppo",
            "vivo",
            "huawei",
            "honor",
            "meizu",
            "oneplus",
            "realme",
            "tecno",
            "infinix"
        )
        return brands.contains(model)
    }

    fun registerPush(
        appId: String? = "",
        appKey: String? = "",
        pushRegion: PushRegion? = PushRegion.INDIA
    ) {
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
        // MiPush on listed OEMs when keys are given; FCM otherwise and whenever MiPush is unavailable.
        val miRegistered = identifyOem(Build.MANUFACTURER.lowercase()) &&
            !appId.isNullOrEmpty() && !appKey.isNullOrEmpty() &&
            run {
                setMiRegion(pushRegion ?: PushRegion.INDIA)
                registerMiPush(appId, appKey, fynoIntegrationId)
            }
        if (!miRegistered) registerFCM(fynoIntegrationId)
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
