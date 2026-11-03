package io.fyno.pushlibrary.firebase

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import io.fyno.core.utils.Logger
import io.fyno.pushlibrary.FynoCallbacks
import io.fyno.pushlibrary.FynoPush

open class FcmHandlerService : FirebaseMessagingService() {
    lateinit var fynoCallback: FynoCallbacks;

    companion object {
        private var instance: FcmHandlerService? = null
        const val TAG = "FYNO_FCM"

        fun getInstance(): FcmHandlerService {
            if (instance == null) {
                instance = FcmHandlerService()
            }
            return instance!!
        }
    }

    fun setNotificationCallbacks(callback: FynoCallbacks) {
        getInstance().fynoCallback = callback
    }

    override fun onNewToken(token: String) {
        FynoPush.onNewToken(applicationContext, token)
        super.onNewToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        try {
            if (!FynoPush.onMessageReceived(applicationContext, message)) super.onMessageReceived(message)
            if (getInstance()::fynoCallback.isInitialized)
                getInstance().fynoCallback.onNotificationReceived(message)
        } catch (e: Exception) {
            Logger.w(TAG, e.message.toString())
        }
    }
}
