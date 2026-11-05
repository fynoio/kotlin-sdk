package io.fyno.core

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import io.fyno.core.FynoCore.Companion.TAG
import io.fyno.core.helpers.SQLDataHelper
import io.fyno.core.utils.FynoContextCreator
import io.fyno.core.utils.Logger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import kotlin.math.pow
import kotlin.random.Random

/**
 * Every request is written to SQLite first and only deleted after the server accepts it
 * (or rejects it permanently), so nothing is lost to a crash, process death or no network.
 */
object RequestHandler {
    val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Logger.w(TAG, "Unhandled coroutine exception: ${throwable.localizedMessage}")
    }
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    private const val TIMEOUT = 6000
    private const val MAX_ATTEMPTS = 3
    private const val MAX_BACKOFF_MS = 30_000.0
    private val drainLock = Mutex()
    private val profilePath = Regex(".*/track/[^/]+/profile$")
    private val profileInPath = Regex(".*/track/[^/]+/profile/([^/]+).*")
    private val mergePath = Regex(".*/track/[^/]+/profile/.*/merge/(.*)")

    @Volatile private var appContext: Context? = null

    interface NetworkCallback {
        fun onSuccess(response: String)
        fun onError(error: String)
    }

    data class Request(val url: String?, val postData: JSONObject?, val method: String = "POST")

    internal enum class Outcome { DONE, RETRY, DROP }

    /** Retry network errors, 408, 429 and 5xx; drop other 4xx and anything unexpected. */
    internal fun classify(code: Int) = when {
        code in 200..299 -> Outcome.DONE
        code == 408 || code == 429 || code >= 500 -> Outcome.RETRY
        else -> Outcome.DROP
    }

    internal fun backoffMillis(attempt: Int): Long =
        (minOf(1000.0 * 2.0.pow(attempt), MAX_BACKOFF_MS) * (0.5 + Random.nextDouble() / 2)).toLong()

    /** Persists the request synchronously (a small local write), then delivers in the background. */
    fun enqueue(url: String?, body: JSONObject?, method: String = "POST", context: Context? = null, callback: Boolean = false) {
        val ctx = (context ?: FynoContextCreator.getContext())?.applicationContext
        if (ctx == null) {
            Logger.w(TAG, "enqueue: no context, request not stored")
            return
        }
        appContext = ctx
        try {
            SQLDataHelper.get(ctx).insertRequest(
                Request(url, body, method),
                if (callback) SQLDataHelper.CB_TABLE_NAME else SQLDataHelper.REQ_TABLE_NAME
            )
        } catch (e: Exception) {
            Logger.w(TAG, "enqueue: failed to store request: ${e.message}")
            return
        }
        kickDrain(ctx)
        scheduleWorker(ctx)
    }

    suspend fun requestPOST(r_url: String?, postDataParams: JSONObject?, method: String = "POST", context: Context? = null, callback: Boolean = false) =
        enqueue(r_url, postDataParams, method, context, callback)

    internal fun kickDrain(context: Context?) {
        val ctx = (context ?: appContext)?.applicationContext ?: return
        scope.launch { drain(ctx) }
    }

    private fun scheduleWorker(ctx: Context) {
        try {
            val request = OneTimeWorkRequestBuilder<DrainWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("fyno-drain", ExistingWorkPolicy.KEEP, request)
        } catch (e: Exception) {
            Logger.w(TAG, "scheduleWorker: WorkManager unavailable: ${e.message}")
        }
    }

    /** Single-flight: sends queued rows oldest first. Returns true when both queues are empty. */
    internal suspend fun drain(context: Context): Boolean = drainLock.withLock {
        val db = SQLDataHelper.get(context)
        listOf(SQLDataHelper.CB_TABLE_NAME, SQLDataHelper.REQ_TABLE_NAME).all { drainTable(db, it) }
    }

    private suspend fun drainTable(db: SQLDataHelper, table: String): Boolean {
        val isCallback = table == SQLDataHelper.CB_TABLE_NAME
        db.recoverStuck(table)
        while (true) {
            val (id, request) = db.nextRequest(table) ?: return true
            db.updateStatusAndLastProcessedTime(id, table, "processing")
            var outcome = Outcome.RETRY
            for (attempt in 0 until MAX_ATTEMPTS) {
                outcome = try {
                    send(request, isCallback)
                } catch (e: Exception) {
                    Logger.w(TAG, "send failed: ${e.javaClass.simpleName}")
                    Outcome.RETRY
                }
                if (outcome != Outcome.RETRY) break
                if (attempt < MAX_ATTEMPTS - 1) delay(backoffMillis(attempt))
            }
            if (outcome == Outcome.RETRY) {
                db.updateStatusAndLastProcessedTime(id, table, "not_processed")
                return false
            }
            db.deleteRequestByID(id, table)
        }
    }

    private fun send(request: Request, isCallback: Boolean, refreshed: Boolean = false): Outcome {
        val url = URL(request.url)
        if (url.protocol != "https") return Outcome.DROP
        val path = url.path
        if (!isCallback && path.matches(profilePath)) {
            val id = request.postData?.optString("distinct_id").orEmpty()
            if (id.isEmpty()) return Outcome.DROP
            if (JWTRequestHandler().fetchAndSetJWTToken(id).isNullOrEmpty()) return Outcome.RETRY
        }
        var conn: HttpURLConnection? = null
        try {
            conn = url.openConnection() as HttpURLConnection
            conn.setRequestProperties(url)
            conn.readTimeout = TIMEOUT
            conn.connectTimeout = TIMEOUT
            conn.requestMethod = request.method
            conn.doInput = true
            conn.doOutput = true
            request.postData?.let { conn.outputStream.use { os -> os.write(it.toString().toByteArray()) } }
            val code = conn.responseCode
            Logger.i(TAG, "send: response $code")
            if (code == 401 && !isCallback) {
                // Refresh the token of the profile this request belongs to; if it is still rejected keep the row for later (never drop on auth).
                if (refreshed) return Outcome.RETRY
                val owner = request.postData?.optString("distinct_id")?.takeIf { it.isNotEmpty() }
                    ?: profileInPath.find(path)?.groups?.get(1)?.value?.let { URLDecoder.decode(it, "UTF-8") }
                    ?: FynoUser.getIdentity()
                if (owner.isEmpty() || JWTRequestHandler().fetchAndSetJWTToken(owner).isNullOrEmpty()) return Outcome.RETRY
                return send(request, isCallback, refreshed = true)
            }
            val outcome = classify(code)
            if (outcome == Outcome.DONE && !isCallback) onSuccess(request, path)
            return outcome
        } finally {
            conn?.disconnect()
        }
    }

    private fun onSuccess(request: Request, path: String) {
        mergePath.find(path)?.groups?.get(1)?.value?.let {
            val newId = URLDecoder.decode(it, "UTF-8")
            JWTRequestHandler().fetchAndSetJWTToken(newId)
            FynoUser.identify(newId)
        }
        if (path.matches(profilePath)) {
            request.postData?.optString("distinct_id")?.takeIf { it.isNotEmpty() }?.let { FynoUser.identify(it) }
            request.postData?.optString("name")?.takeIf { it.isNotEmpty() }?.let { FynoUser.setUserName(it) }
        }
    }

    /** Auth headers go only to the configured Fyno API host; callback URLs come from push payloads. */
    private fun HttpURLConnection.setRequestProperties(url: URL) {
        setRequestProperty("Content-Type", "application/json")
        if (!FynoContextCreator.isInitialized()) return
        setRequestProperty("x-fn-app-id", FynoContextCreator.getContext()?.packageName)
        if (url.host == URL(FynoUser.getBaseUrl()).host) {
            setRequestProperty("integration", FynoUser.getFynoIntegration())
            setRequestProperty("verify_token", FynoUser.getJWTToken())
        }
    }
}
