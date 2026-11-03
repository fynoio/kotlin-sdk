package io.fyno.core

import io.fyno.core.utils.Logger
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class JWTRequestHandler {
    internal fun fetchAndSetJWTToken(distinctID: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("${FynoUser.getBaseUrl()}/${FynoUser.getWorkspace()}/$distinctID/token")
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 6000
            conn.readTimeout = 6000
            if (conn.responseCode in 200..299) {
                JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    .getString("token").also { FynoUser.setJWTToken(it) }
            } else {
                Logger.d("JWTRequestHandler", "Token request failed with ${conn.responseCode}")
                null
            }
        } catch (e: Exception) {
            Logger.w("JWTRequestHandler", "Error fetching JWT token: ${e.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }
}
