package io.fyno.core.utils

import io.fyno.core.FynoCore
import io.fyno.core.FynoUser
import java.net.URLEncoder

class FynoUtils {
    /** `env` is ignored: set the manifest meta-data io.fyno.sdk.BASE_URL to target another environment. */
    @Suppress("UNUSED_PARAMETER")
    fun getEndpoint(
        event: String,
        ws: String,
        env: String? = null,
        profile: String? = null,
        newId: String? = null,
        version: String? = "live"
    ): String = buildEndpoint(
        FynoUser.getBaseUrl(), event, ws, profile, newId, version ?: "live",
        FynoCore.getString("appVersionName"), FynoCore.getString("appPackageName")
    )

    companion object {
        internal fun buildEndpoint(
            baseUrl: String, event: String, ws: String, profile: String?, newId: String?,
            version: String, appVersion: String, appPackage: String
        ): String {
            val common = "${baseUrl.trimEnd('/')}/$ws/track/$version/${FynoConstants.PROFILE}"
            val query = "appVersion=${enc(appVersion)}&package=${enc(appPackage)}"
            return when (event) {
                "create_profile" -> common
                "merge_profile" -> "$common/$profile/merge/$newId?$query"
                "upsert_profile" -> "$common/$profile?$query"
                "update_channel" -> "$common/$profile/channel?$query"
                "delete_channel" -> "$common/$profile/channel/delete?$query"
                else -> ""
            }
        }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    }
}
