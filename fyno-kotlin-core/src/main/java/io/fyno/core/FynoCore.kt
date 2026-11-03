package io.fyno.core

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import io.fyno.core.helpers.SQLDataHelper
import io.fyno.core.utils.FynoConstants
import io.fyno.core.utils.FynoContextCreator
import io.fyno.core.utils.FynoUtils
import io.fyno.core.utils.LogLevel
import io.fyno.core.utils.Logger
import io.fyno.core.utils.NetworkDetails
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

/**
 * Every call only writes to the local queue and returns; delivery happens in the background
 * (see [RequestHandler]). Calls must be made in order from one thread, as [FynoSdk] does.
 */
class FynoCore {
    companion object {
        const val TAG = "FynoSDK"
        lateinit var appContext: Context
        private lateinit var fynoPreferences: SharedPreferences

        /** Makes the SDK usable without [initialize], e.g. from a push service in a fresh process. */
        fun attach(context: Context) {
            appContext = context.applicationContext
            FynoContextCreator.setContext(appContext)
            fynoPreferences = appContext.getSharedPreferences("${appContext.packageName}-fynoio", ContextWrapper.MODE_PRIVATE)
        }

        internal fun isValidBaseUrl(url: String) = try {
            val uri = URI(url)
            uri.scheme == "https" && !uri.host.isNullOrEmpty()
        } catch (e: Exception) {
            false
        }

        const val BASE_URL_META_KEY = "io.fyno.sdk.BASE_URL"

        /**
         * The API root comes from the optional manifest meta-data [BASE_URL_META_KEY]
         * (on-prem example: `https://fyno.corp.example/v2`); it must be https.
         * @throws IllegalArgumentException if [wsid] is empty or the configured base URL is not https.
         */
        fun initialize(
            context: Context,
            wsid: String,
            integration: String,
            version: String = "live",
            userId: String? = null
        ) {
            require(wsid.isNotEmpty()) { "Workspace Id is empty" }
            attach(context)
            val baseUrl = appContext.packageManager
                .getApplicationInfo(appContext.packageName, PackageManager.GET_META_DATA)
                .metaData?.getString(BASE_URL_META_KEY)?.takeIf { it.isNotBlank() }
                ?: FynoConstants.DEFAULT_BASE_URL
            require(isValidBaseUrl(baseUrl)) { "$BASE_URL_META_KEY must be an https URL" }
            NetworkDetails.getNetworkType()
            ConnectionStateMonitor().enable(appContext)

            setString("WS_ID", wsid)
            setString("VERSION", version)
            val pInfo = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            setString("appVersionName", pInfo.versionName ?: "")
            setString("appPackageName", pInfo.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                setString("appVersion", pInfo.longVersionCode.toString())
            }
            FynoUser.setFynoIntegration(integration)
            FynoUser.setWorkspace(wsid)
            FynoUser.setBaseUrl(baseUrl.trimEnd('/'))

            val current = FynoUser.getIdentity()
            if (current.isEmpty() && userId.isNullOrBlank()) {
                val uuid = "fytp:" + UUID.randomUUID()
                send("create_profile", params(uuid))
                FynoUser.identify(uuid)
            } else if (!userId.isNullOrBlank()) {
                identify(userId)
            }
            FynoUser.syncTokens()
            RequestHandler.kickDrain(appContext) // rows left from a previous session
        }

        fun identify(uniqueId: String, name: String? = "", update: Boolean = true) {
            if (!FynoContextCreator.isInitialized()) {
                Logger.d(TAG, "Fyno context not initialized - identify rejected/failed")
                return
            }
            if (uniqueId.isEmpty()) {
                Logger.d(TAG, "Distinct ID can not be empty - ignoring identify call")
                return
            }
            val old = FynoUser.getIdentity()
            if (!update) {
                FynoUser.identify(uniqueId)
                return
            }
            if (old == uniqueId) return
            when {
                old.startsWith("fytp:") -> {
                    send("merge_profile", null, "PATCH", profile = old, newId = uniqueId)
                    if (!name.isNullOrBlank()) send("upsert_profile", params(uniqueId, name), "PUT", profile = uniqueId)
                }
                old.isNotBlank() -> {
                    deleteTokensFrom(old)
                    send("create_profile", params(uniqueId, name))
                }
                else -> {
                    send("create_profile", params(uniqueId, name))
                    send("upsert_profile", params(uniqueId, name), "PUT", profile = uniqueId)
                }
            }
            FynoUser.identify(uniqueId)
            if (!name.isNullOrBlank()) FynoUser.setUserName(name)
            FynoUser.syncTokens()
        }

        fun updateName(name: String?) {
            if (!FynoContextCreator.isInitialized()) {
                Logger.d(TAG, "Fyno context not initialized - update name failed")
                return
            }
            val id = FynoUser.getIdentity()
            if (id.isEmpty()) {
                Logger.d(TAG, "Fyno distinct id is not set - update name failed")
                return
            }
            if (name.isNullOrBlank() || FynoUser.getUserName() == name) return
            send("upsert_profile", params(id, name), "PUT", profile = id)
            FynoUser.setUserName(name)
        }

        fun resetUser() {
            if (!FynoContextCreator.isInitialized()) {
                Logger.d(TAG, "Fyno context not initialized - reset rejected/failed")
                return
            }
            val old = FynoUser.getIdentity()
            if (old.startsWith("fytp:")) return
            val uuid = "fytp:" + UUID.randomUUID()
            if (old.isNotEmpty()) deleteTokensFrom(old)
            send("create_profile", params(uuid))
            FynoUser.identify(uuid)
            FynoUser.syncTokens()
        }

        fun resetConfig() {
            if (!FynoContextCreator.isInitialized()) {
                Logger.d(TAG, "Fyno context not initialized - resetConfig rejected/failed")
                return
            }
            FynoUser.setWorkspace("")
            FynoUser.setApi("")
            FynoUser.setFynoIntegration("")
        }

        fun setLogLevel(level: LogLevel) {
            Logger.Level = level
        }

        fun mergeProfile(oldDistinctId: String, newDistinctId: String) {
            if (!FynoContextCreator.isInitialized()) {
                Logger.i(TAG, "Fyno context not initialized - mergeProfile rejected/failed")
                return
            }
            if (oldDistinctId.isBlank() || newDistinctId.isBlank()) {
                Logger.i(TAG, "mergeProfile: Failed as Both old id and new id are required to merge profile")
                return
            }
            if (oldDistinctId == newDistinctId) {
                Logger.i(TAG, "mergeProfile: No need to merge as both old id and new id are same")
                return
            }
            send("merge_profile", null, "PATCH", profile = oldDistinctId, newId = newDistinctId)
        }

        /** Number of requests stored on the device and not yet accepted by the server. */
        fun pendingRequestCount(context: Context): Int = SQLDataHelper.get(context).pendingCount()

        internal fun send(event: String, body: JSONObject?, method: String = "POST", profile: String? = null, newId: String? = null) {
            val url = FynoUtils().getEndpoint(event, FynoUser.getWorkspace(), profile = profile, newId = newId, version = getString("VERSION"))
            RequestHandler.enqueue(url, body, method)
        }

        private fun deleteTokensFrom(profile: String) {
            val tokens = JSONArray()
            FynoUser.getFcmToken()?.takeIf { it.isNotEmpty() }?.let { tokens.put("fcm_token:$it") }
            FynoUser.getMiToken()?.takeIf { it.isNotEmpty() }?.let { tokens.put("mi_token:$it") }
            if (tokens.length() > 0) send("delete_channel", JSONObject().put("push", tokens), profile = profile)
        }

        private fun params(uniqueId: String, name: String? = null) = JSONObject().apply {
            put("distinct_id", uniqueId)
            if (!name.isNullOrEmpty()) put("name", name)
        }

        fun areNotificationPermissionsEnabled(): Boolean =
            NotificationManagerCompat.from(appContext).areNotificationsEnabled()

        private fun setString(key: String, value: String) {
            fynoPreferences.edit { putString(key, value) }
        }

        fun getString(key: String) =
            if (::fynoPreferences.isInitialized) fynoPreferences.getString(key, "") ?: "" else ""
    }
}
