package io.fyno.callback

import android.content.Context
import android.os.Build
import io.fyno.callback.models.MessageStatus
import io.fyno.core.RequestHandler
import io.fyno.core.utils.Logger
import org.json.JSONObject
import java.time.*
import java.time.format.*
import java.util.*

class FynoCallback {
    private val TAG = "FYNO_CALLBACK"

    /** Stores the callback on the device first, so it survives crashes and being offline, then sends it. */
    fun updateStatus(context: Context, callback_url: String, status: MessageStatus, action: JSONObject? = JSONObject("{}")) {
        try {
            val deviceState = JSONObject().apply {
                put("brand", Build.BRAND)
                put("deviceName", Build.DEVICE)
                put("deviceClass", "")
                put("manufacturer", Build.MANUFACTURER)
                put("deviceModel", Build.MODEL)
                put("OsVersion", Build.VERSION.SDK_INT)
            }
            val message = JSONObject()
            if (action != null && action.length() > 0) message.put("action", action)
            message.put("deviceDetails", deviceState)

            val formattedDate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX"))
            } else {
                Date()
            }

            val postDataParams = JSONObject().apply {
                put("status", status)
                put("eventType", "Delivery")
                put("timestamp", "$status at $formattedDate")
                put("message", message)
                put("dlr_params", callback_url.substringAfter('?', ""))
            }
            RequestHandler.enqueue(callback_url, postDataParams, "POST", context, callback = true)
        } catch (e: Exception) {
            Logger.w(TAG, "Unable to update message delivery status: ${e.message}")
        }
    }
}
