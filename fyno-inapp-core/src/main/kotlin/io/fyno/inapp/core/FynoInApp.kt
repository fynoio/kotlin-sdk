package io.fyno.inapp.core

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.fyno.inapp.internal.FynoLog
import io.fyno.inapp.internal.OriginResolver
import io.fyno.inapp.internal.Redactor
import io.fyno.inapp.model.*
import io.fyno.inapp.model.DiagnosticEntry
import io.fyno.inapp.persistence.EncryptedMessageCache
import io.fyno.inapp.persistence.MessageCache
import io.fyno.inapp.persistence.NoopMessageCache
import io.fyno.inapp.socket.*
import io.fyno.inapp.store.InAppAction
import io.fyno.inapp.store.InAppReducer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Headless, lifecycle-aware in-app inbox client.
 *
 * Consume [state] for rendering and [events] for one-shot signals (including
 * silent messages, which never enter the inbox).
 */
class FynoInApp internal constructor(
    private val config: FynoInAppConfig,
    private val transport: SocketTransport,
    private val cache: MessageCache,
    private val scope: CoroutineScope,
) {

    private val _state = MutableStateFlow(InAppState())
    val state: StateFlow<InAppState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<InAppEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<InAppEvent> = _events.asSharedFlow()

    /**
     * Rolling transport/protocol diagnostics for display in an in-app debug panel.
     * Empty unless [FynoInAppConfig.diagnosticsEnabled] is set. Never contains
     * notification content or the signature.
     */
    val diagnostics: StateFlow<List<DiagnosticEntry>> = FynoLog.diagnostics

    /** Clears the in-memory diagnostics buffer. */
    fun clearDiagnostics() = FynoLog.clear()

    private val mutex = Mutex()
    private var lifecycleObserver: DefaultLifecycleObserver? = null
    private var handlersWired = false
    /** Guards the once-per-connection first-page fetch. */
    private val firstPageRequested = java.util.concurrent.atomic.AtomicBoolean(false)
    /** Outstanding `get:messages` requests, used to tell responses from broadcasts. */
    private val pendingPageRequests = java.util.concurrent.atomic.AtomicInteger(0)
    /**
     * Page the SDK last asked for. The server's echoed `page` is treated as
     * confirmation at most: a server that omits it would otherwise pin state at
     * page 1 forever and `loadNext()` would re-request page 2 indefinitely.
     */
    private val lastRequestedPage = java.util.concurrent.atomic.AtomicInteger(1)
    /** True from deleteAllMessages() until the server confirms (empty page) or fails. */
    @Volatile private var awaitingDeleteAll = false
    /** get:messages replies requested before a delete-all: they describe the old inbox and must not resurrect it. */
    private val staleReplies = java.util.concurrent.atomic.AtomicInteger(0)
    private var backgroundJob: Job? = null
    private var firstPageFallbackJob: Job? = null
    @Volatile private var isReset = false

    // ---------------- lifecycle ----------------

    fun connect() {
        check(!isReset) { "This FynoInApp instance was reset(). Create a new one." }
        // Registering twice would deliver every inbound event twice.
        if (!handlersWired) {
            wireHandlers()
            handlersWired = true
        }
        // Automatic mode: the observer fires onStart immediately when the app is
        // already foregrounded and connects there. Connecting here as well is what
        // produced two connections.
        val connectHere = config.lifecycleMode == LifecycleMode.Manual
        scope.launch {
            if (config.persistenceEnabled) {
                val cached = cache.load()
                if (cached.isNotEmpty()) {
                    dispatch(InAppAction.CacheLoaded(cached, cached.count { !it.isRead }))
                }
            }
            if (connectHere) transport.connect()
        }
        if (config.lifecycleMode == LifecycleMode.Automatic) attachLifecycle()
    }

    /** Keeps the encrypted cache. Use for backgrounding, not logout. */
    fun disconnect() {
        backgroundJob?.cancel()
        transport.disconnect()
        scope.launch { dispatch(InAppAction.ConnectionChanged(ConnectionState.Disconnected)) }
    }

    /**
     * Logout. Irreversible: destroys the encryption key, deletes the cache file and
     * zeroes in-memory state. The instance is unusable afterwards.
     *
     * Suspending on purpose: the purge does disk I/O and key destruction, which
     * must never block the main thread from a logout tap.
     */
    suspend fun reset() {
        isReset = true
        detachLifecycle()
        backgroundJob?.cancel()
        firstPageFallbackJob?.cancel()
        transport.disconnect()
        transport.removeAllListeners()
        // Purge on a scope that outlives `scope`, so cancelling the SDK scope
        // can never abort a half-finished key/file teardown.
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { cache.purge() }
                .onFailure { FynoLog.e("cache purge failed during reset", it) }
        }
        _state.value = InAppState()
        // FynoLog and Redactor are process-wide singletons: leaving the previous
        // user's connect lines (user=, ws=, origin=) in the buffer would leak
        // across a logout -> login on the same device.
        handlersWired = false
        firstPageRequested.set(false)
        FynoLog.clear()
        Redactor.clear()
        scope.cancel()
    }

    /** Java/callback-friendly [reset]. Runs off the main thread. */
    @JvmOverloads
    fun resetAsync(onComplete: () -> Unit = {}) {
        val resetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resetScope.launch {
            try {
                reset()
                onComplete()
            } finally {
                resetScope.cancel()
            }
        }
    }

    // ---------------- actions ----------------

    fun refresh() {
        dispatchAsync(InAppAction.LoadingChanged(true))
        requestPage(1)
    }

    fun loadNext() {
        val s = _state.value
        if (!s.pagination.hasMore || s.pagination.isLoadingMore || s.isLoading) return
        dispatchAsync(InAppAction.LoadingMoreStarted)
        requestPage(s.pagination.page + 1)
    }

    /**
     * Selects the server-side tag filter, or null for every tag. Refetches page 1.
     */
    fun setTagFilter(tag: String?) {
        val normalized = tag?.trim()?.takeIf { it.isNotEmpty() }
        if (_state.value.tagFilter == normalized) return
        dispatchAsync(InAppAction.TagFilterChanged(normalized))
        firstPageRequested.set(true) // this request replaces the connection's page 1
        requestPage(1, tagOverride = normalized)
    }

    /**
     * Selects All / Unread. Applied locally to loaded messages - the server's
     * `filter` argument carries a tag, not a read state - so this never refetches
     * and can never empty the list.
     */
    fun setReadFilter(readFilter: ReadFilter) {
        dispatchAsync(InAppAction.ReadFilterChanged(readFilter))
    }

    fun markAsRead(message: InAppMessage) = markAsRead(message.id)
    fun markAsRead(messageId: String) {
        // Optimistic: server broadcast is authoritative and will confirm.
        dispatchAsync(InAppAction.StatusUpdated(messageId, MessageStatus.READ))
        emit(Outbound.MESSAGE_READ, idPayload(messageId))
    }

    fun markAsClicked(messageId: String) {
        dispatchAsync(InAppAction.StatusUpdated(messageId, MessageStatus.CLICKED))
        emit(Outbound.MESSAGE_CLICKED, idPayload(messageId))
    }
    fun markAsOpened(messageId: String) {
        dispatchAsync(InAppAction.StatusUpdated(messageId, MessageStatus.OPENED))
        emit(Outbound.MESSAGE_OPENED, idPayload(messageId))
    }
    fun markAsSeen(messageId: String) {
        dispatchAsync(InAppAction.StatusUpdated(messageId, MessageStatus.SEEN))
        emit(Outbound.MESSAGE_SEEN, idPayload(messageId))
    }

    fun deleteMessage(message: InAppMessage) = deleteMessage(message.id)
    fun deleteMessage(messageId: String) {
        dispatchAsync(InAppAction.StatusUpdated(messageId, MessageStatus.DELETED))
        emit(Outbound.MESSAGE_DELETED, idPayload(messageId))
    }

    fun markAllAsRead() {
        dispatchAsync(InAppAction.AllRead)
        emit(Outbound.MARK_ALL_READ)
    }

    fun deleteAllMessages() {
        awaitingDeleteAll = true
        staleReplies.addAndGet(pendingPageRequests.getAndSet(0))
        dispatchAsync(InAppAction.AllDeleted)
        emit(Outbound.MARK_ALL_DELETE)
    }

    fun updateLastSeen() {
        dispatchAsync(InAppAction.LastSeenUpdated(false))
        // The server expects a bare `true` here, not an object.
        emit(Outbound.UPDATE_LAST_SEEN, true)
    }

    // ---------------- internals ----------------

    private fun wireHandlers() {
        transport.onConnectionChange { ts ->
            val mapped = when (ts) {
                is TransportState.Connecting -> ConnectionState.Connecting
                is TransportState.Connected -> ConnectionState.Connected
                is TransportState.Disconnected -> ConnectionState.Disconnected
                is TransportState.Reconnecting -> ConnectionState.Reconnecting(ts.attempt)
                is TransportState.Failed -> ConnectionState.Failed(
                    Redactor.redact(ts.reason)?.ifBlank { "Connection failed" } ?: "Connection failed"
                )
            }
            dispatchAsync(InAppAction.ConnectionChanged(mapped))
            when (ts) {
                is TransportState.Connected -> {
                    // A stale banner next to "Connected" makes errors less clear,
                    // not more. Clear on recovery.
                    dispatchAsync(InAppAction.ErrorOccurred(null))
                    // Do NOT request here: the socket being open does not mean the
                    // server has finished authenticating the session. It signals
                    // readiness with connectionSuccess, and a get:messages sent
                    // before that is silently ignored. Only fall back if that
                    // signal never arrives.
                    scheduleFirstPageFallback()
                }
                is TransportState.Failed -> emitError(InAppError(
                    type = if (ts.fatal) ErrorType.AUTH else ErrorType.NETWORK,
                    message = Redactor.redact(ts.reason)?.ifBlank { null }
                        ?: if (ts.fatal) "Connection refused by server" else "Connection failed",
                    retryable = !ts.fatal,
                    event = "connect_error",
                ))
                is TransportState.Disconnected -> {
                    // Allow the next connection to resync from page 1.
                    firstPageRequested.set(false)
                    pendingPageRequests.set(0)
                    staleReplies.set(0)
                    // Unconfirmed delete-all: the page-1 resync on reconnect shows what the server kept.
                    awaitingDeleteAll = false
                    firstPageFallbackJob?.cancel()
                    // "io server disconnect" means the server kicked us: that is not
                    // a normal close and the host app should be able to see it.
                    if (ts.reason == "io server disconnect") emitError(InAppError(
                        type = ErrorType.NETWORK,
                        message = "Server closed the connection",
                        retryable = true,
                        event = "disconnect",
                    ))
                }
                else -> Unit
            }
        }

        transport.onEmitDropped { event ->
            // Never reached the server; the reconnect resync restores the inbox.
            if (event == Outbound.MARK_ALL_DELETE) awaitingDeleteAll = false
            if (event == Outbound.GET_MESSAGES) {
                // No reply is coming; leaving this armed would make the next
                // unsolicited broadcast look like a response and replace the list.
                pendingPageRequests.updateAndGet { (it - 1).coerceAtLeast(0) }
            }
            emitError(InAppError(
                type = ErrorType.NETWORK,
                message = "Action could not be sent - not connected",
                retryable = true,
                event = event,
            ))
        }

        transport.on(Inbound.CONNECTION_SUCCESS) { o ->
            dispatchAsync(InAppAction.LastSeenUpdated(o.optBoolean("hasUnseen", false)))
            firstPageFallbackJob?.cancel()
            // The server is ready. Pagination is untrustworthy across a reconnect,
            // so resync from page 1.
            requestFirstPageOnce("connectionSuccess")
        }

        transport.on(Inbound.MESSAGE) { o ->
            SocketPayloadMapper.message(o)?.let { msg ->
                // Callback fires for silent messages too; the reducer keeps them out of the inbox.
                scope.launch { _events.emit(InAppEvent.MessageReceived(msg)) }
                dispatchAsync(InAppAction.MessageReceived(msg))
            }
        }

        val pageHandler: (JSONObject) -> Unit = handler@{ o ->
            // The server answers markAll:delete by broadcasting an empty page to every
            // session of this user. A merge would never remove anything, so apply it
            // as a delete-all - without consuming a pending get:messages slot.
            if (isDeleteAllBroadcast(o) && (awaitingDeleteAll || pendingPageRequests.get() == 0)) {
                awaitingDeleteAll = false
                FynoLog.d("delete-all confirmed by server")
                dispatchAsync(InAppAction.AllDeleted)
                return@handler
            }
            if (staleReplies.getAndUpdate { (it - 1).coerceAtLeast(0) } > 0) {
                FynoLog.d("dropping a page requested before delete-all")
                return@handler
            }
            // Was this a reply to a get:messages we sent, or an unsolicited
            // broadcast (e.g. the server's answer to markAll:read)?
            val solicited = pendingPageRequests.getAndUpdate { (it - 1).coerceAtLeast(0) } > 0
            // Trust our own request over the server's echo; fall back to the echo
            // only for unsolicited payloads.
            val page = if (solicited) lastRequestedPage.get() else o.optInt("page", 1)
            // Parsed once: the argument to FynoLog is eager, so calling the mapper
            // inside the log line would re-parse every page even with logging off.
            val parsed = SocketPayloadMapper.messages(o)
            val total = SocketPayloadMapper.totalCount(o)
            if (parsed.isEmpty()) {
                // The most common cause is a payload whose keys the mapper does not
                // recognise; without this the failure is invisible.
                FynoLog.w(
                    "page parsed to 0 messages",
                    event = Inbound.MESSAGES_STATE,
                    detail = "solicited=$solicited page=$page totalCount=$total " +
                        "keys=${o.keys().asSequence().joinToString()}",
                )
            } else {
                FynoLog.d("page received",
                    detail = "page=$page count=${parsed.size} solicited=$solicited")
            }
            dispatchAsync(InAppAction.ErrorOccurred(null))
            dispatchAsync(InAppAction.PageLoaded(
                messages = parsed,
                page = page,
                totalCount = total,
                unreadCount = SocketPayloadMapper.unreadCount(o),
                append = solicited && page > 1,
                pageSize = config.pageSize,
                solicited = solicited,
            ))
        }
        transport.on(Inbound.MESSAGES_STATE, pageHandler)
        transport.on(Inbound.MESSAGES_STATE_REF, pageHandler)

        transport.on(Inbound.STATUS_UPDATED) { o ->
            val id = o.optString("messageId").ifEmpty { o.optString("msg_id") }
            val st = SocketPayloadMapper.status(o.optString("status"))
            if (id.isNotEmpty() && st != null) {
                dispatchAsync(InAppAction.StatusUpdated(id, st))
                scope.launch { _events.emit(InAppEvent.MessageStatusChanged(id, st)) }
            }
        }

        transport.on(Inbound.LAST_SEEN_UPDATED) { o ->
            dispatchAsync(InAppAction.LastSeenUpdated(o.optBoolean("hasUnseen", false)))
        }
        transport.on(Inbound.MESSAGES_ERROR) { o ->
            if (awaitingDeleteAll) {
                // markAll:delete failed server-side: undo the optimistic clear.
                awaitingDeleteAll = false
                requestPage(1)
            }
            emitError(SocketPayloadMapper.error(o, ErrorType.SERVER, Inbound.MESSAGES_ERROR))
        }
        transport.on(Inbound.STATUS_UPDATE_ERROR) { o ->
            emitError(SocketPayloadMapper.error(o, ErrorType.SERVER, Inbound.STATUS_UPDATE_ERROR))
        }
    }

    /**
     * Fetches page 1 exactly once per connection. Both `connectionSuccess` and the
     * transport's Connected state trigger it, so that a server which does not emit
     * `connectionSuccess` still populates - without requesting twice when it does.
     */
    private fun requestFirstPageOnce(trigger: String) {
        if (firstPageRequested.compareAndSet(false, true)) {
            FynoLog.i("requesting first page", detail = "trigger=$trigger")
            dispatchAsync(InAppAction.LoadingChanged(true))
            requestPage(1)
        } else {
            FynoLog.d("first page already requested", detail = "trigger=$trigger")
        }
    }

    /**
     * Safety net for a server that never emits `connectionSuccess`: request the
     * first page anyway once the grace period elapses, so the inbox is not empty
     * forever. A server that does emit it cancels this before it fires.
     */
    private fun scheduleFirstPageFallback() {
        firstPageFallbackJob?.cancel()
        firstPageFallbackJob = scope.launch {
            delay(CONNECTION_SUCCESS_GRACE_MS)
            if (!firstPageRequested.get()) {
                FynoLog.w(
                    "no connectionSuccess within ${CONNECTION_SUCCESS_GRACE_MS}ms - " +
                        "requesting first page anyway",
                )
                requestFirstPageOnce("fallback")
            }
        }
    }

    private fun requestPage(page: Int, tagOverride: String? = _state.value.tagFilter) {
        lastRequestedPage.set(page)
        pendingPageRequests.incrementAndGet()
        val payload = JSONObject().put("page", page).put("limit", config.pageSize)
        // `filter` carries a TAG. Sending "all"/"unread" here matched no tag and
        // the server answered with an empty page every time.
        tagOverride?.let { payload.put("filter", it) }
        emit(Outbound.GET_MESSAGES, payload)
    }

    /** Requires an explicit zero total, so a payload the mapper cannot read never wipes the inbox. */
    private fun isDeleteAllBroadcast(o: JSONObject): Boolean {
        val body = o.optJSONObject("messages") ?: o
        val list = body.optJSONArray("messages") ?: o.optJSONArray("messages")
        return list != null && list.length() == 0 &&
            (body.optInt("total", -1) == 0 || body.optInt("totalCount", -1) == 0) &&
            o.optString("filter", "all") == "all" && o.optInt("page", 1) == 1
    }

    private fun idPayload(id: String) = JSONObject().put("messageId", id).put("msg_id", id)

    private fun emit(event: String, payload: Any? = null) {
        if (isReset) return
        transport.emit(event, payload)
    }

    private fun emitError(e: InAppError) {
        val safe = e.copy(message = Redactor.redact(e.message) ?: e.message)
        FynoLog.e(safe.describe(), event = safe.event)
        dispatchAsync(InAppAction.ErrorOccurred(safe))
        scope.launch { _events.emit(InAppEvent.Error(safe)) }
    }

    private fun dispatchAsync(action: InAppAction) { scope.launch { dispatch(action) } }

    /** Serialized: all state transitions go through one mutex, so updates cannot interleave. */
    private suspend fun dispatch(action: InAppAction) = mutex.withLock {
        val next = InAppReducer.reduce(_state.value, action)
        _state.value = next
        if (config.persistenceEnabled && shouldPersist(action)) {
            cache.save(next.messages)
        }
    }

    /**
     * Persist only when inbox membership or read-state actually changed.
     * Tracking-only statuses (SEEN/OPENED/CLICKED) fire constantly while
     * scrolling; rewriting the whole encrypted file for each would mean a full
     * serialize + AES encrypt + rename per visible row.
     */
    private fun shouldPersist(action: InAppAction) = when (action) {
        is InAppAction.MessageReceived,
        is InAppAction.PageLoaded,
        is InAppAction.AllRead,
        is InAppAction.AllDeleted -> true
        is InAppAction.StatusUpdated ->
            action.status == MessageStatus.READ || action.status == MessageStatus.DELETED
        else -> false
    }

    // ---------------- process lifecycle ----------------

    private fun attachLifecycle() {
        if (lifecycleObserver != null) return
        val obs = object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                backgroundJob?.cancel()
                if (!isReset) transport.connect()
            }
            override fun onStop(owner: LifecycleOwner) {
                // Grace period: short backgrounding (permission dialog, camera)
                // should not tear down the socket.
                backgroundJob = scope.launch {
                    delay(BACKGROUND_GRACE_MS)
                    transport.disconnect()
                    dispatch(InAppAction.ConnectionChanged(ConnectionState.Disconnected))
                }
            }
        }
        lifecycleObserver = obs
        ProcessLifecycleOwner.get().lifecycle.addObserver(obs)
    }

    private fun detachLifecycle() {
        lifecycleObserver?.let { ProcessLifecycleOwner.get().lifecycle.removeObserver(it) }
        lifecycleObserver = null
    }

    companion object {
        private const val BACKGROUND_GRACE_MS = 30_000L
        /** How long to wait for `connectionSuccess` before requesting anyway. */
        private const val CONNECTION_SUCCESS_GRACE_MS = 3_000L

        @JvmStatic
        fun create(
            context: Context,
            config: FynoInAppConfig,
        ): FynoInApp {
            FynoLog.verbose = config.debugLogging
            FynoLog.diagnosticsEnabled = config.diagnosticsEnabled
            Redactor.register(config.signature)

            val appContext = context.applicationContext
            // context.packageName is the applicationId and includes any
            // applicationIdSuffix; see OriginResolver for the resolution order.
            val resolved = OriginResolver.resolve(appContext, config.origin)
            FynoLog.i(
                "origin resolved to ${resolved.origin}",
                detail = "source=${resolved.source} packageName=${appContext.packageName}",
            )
            if (resolved.source == OriginResolver.Source.PACKAGE_NAME &&
                resolved.origin.count { it == '.' } > 2
            ) {
                FynoLog.d(
                    "if this build applies an applicationIdSuffix, declare " +
                        "${OriginResolver.META_DATA_KEY} in the manifest"
                )
            }
            val cache: MessageCache = if (config.persistenceEnabled) {
                EncryptedMessageCache(appContext, config.workspaceId, config.userId)
            } else NoopMessageCache
            return FynoInApp(
                config = config,
                transport = SocketIoTransport(config, appId = resolved.origin),
                cache = cache,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            )
        }
    }
}
