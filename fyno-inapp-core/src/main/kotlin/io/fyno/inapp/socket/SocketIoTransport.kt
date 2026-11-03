package io.fyno.inapp.socket

import io.fyno.inapp.core.FynoInAppConfig
import io.fyno.inapp.internal.FynoLog
import io.socket.client.IO
import io.socket.client.Socket
import io.socket.engineio.client.transports.WebSocket
import org.json.JSONObject
import java.net.URI

internal class SocketIoTransport(
    private val config: FynoInAppConfig,
    private val platform: String = "android",
    private val appId: String,
) : SocketTransport {

    private var socket: Socket? = null
    private var connectionHandler: ((TransportState) -> Unit)? = null
    private var droppedEmitHandler: ((String) -> Unit)? = null

    /**
     * Event handlers registered by the SDK, kept here because [on] is called
     * before [connect] creates the socket. Binding straight to `socket?.on(...)`
     * silently dropped every inbound listener while the socket was still null.
     */
    private val pendingHandlers = LinkedHashMap<String, MutableList<(JSONObject) -> Unit>>()
    private var handlersBound = false
    private var transportListenersBound = false
    /** True between connect() and the socket reaching a terminal state. */
    private val connecting = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Handshake auth payload.
     *
     * Native clients have no browser Origin. `platform`/`app_id`/`origin` identify
     * the client for integration lookup ONLY - the package name is trivially
     * spoofable and must never be treated as a credential. The HMAC in
     * `x-fyno-signature` remains the authenticator.
     */
    internal fun handshakeAuth(): Map<String, String> = mapOf(
        "user_id" to config.userId,
        "WS_ID" to config.workspaceId,
        "Integration_ID" to config.integrationId,
        "x-fyno-signature" to config.signature,
        "platform" to platform,
        "app_id" to appId,
        // Mirrors the `origin` header so the server can read it from either place
        // without requiring a browser-shaped handshake.
        "origin" to appId,
    )

    /**
     * Handshake headers.
     *
     * The server validates `socket.handshake.headers.origin`; a native client sends
     * none, so the handshake hit `undefined.includes(...)` server-side. The app's
     * package name is the native equivalent, and the SDK derives it from the
     * Context rather than accepting it as input, so it cannot be set wrong.
     */
    internal fun handshakeHeaders(): Map<String, List<String>> = mapOf(
        "x-fyno-signature" to listOf(config.signature),
        "origin" to listOf(appId),
    )

    private fun build(): Socket {
        val opts = IO.Options().apply {
            // WebSocket only: avoids the XHR-polling handshake round-trip.
            transports = arrayOf(WebSocket.NAME)
            reconnection = true
            reconnectionAttempts = Int.MAX_VALUE
            reconnectionDelay = 1_000
            reconnectionDelayMax = 30_000
            randomizationFactor = 0.5
            auth = handshakeAuth()
            extraHeaders = handshakeHeaders()
        }
        return IO.socket(URI.create(config.endpoint), opts)
    }

    override fun connect() {
        if (socket?.connected() == true) {
            FynoLog.d("connect() ignored: already connected")
            return
        }
        // connected() is false while the handshake is still in flight, so without
        // this a second connect() during CONNECTING opens another connection.
        if (!connecting.compareAndSet(false, true)) {
            FynoLog.d("connect() ignored: a connection attempt is already in flight")
            return
        }
        // origin is logged because a server-side origin mismatch is the most
        // likely handshake rejection, and it is invisible without this line.
        FynoLog.i(
            "connecting to ${config.endpoint}",
            detail = "user=${config.userId} ws=${config.workspaceId} " +
                "origin=$appId platform=$platform",
        )
        connectionHandler?.invoke(TransportState.Connecting)
        val s = socket ?: build().also { socket = it }
        bindPendingHandlers(s)

        // connect() runs again on every foreground transition; without this guard
        // each pass would add another copy of these listeners.
        if (transportListenersBound) {
            s.connect()
            return
        }
        transportListenersBound = true

        s.on(Socket.EVENT_CONNECT) {
            connecting.set(false)
            FynoLog.i("socket connected", event = Socket.EVENT_CONNECT)
            connectionHandler?.invoke(TransportState.Connected)
        }

        s.on(Socket.EVENT_DISCONNECT) { args ->
            // Socket.IO supplies the cause here: "io server disconnect" (server
            // kicked us) vs "transport close" / "ping timeout" (network).
            connecting.set(false)
            val reason = args.firstOrNull()?.toString()
            FynoLog.w("socket disconnected", event = Socket.EVENT_DISCONNECT,
                detail = reason ?: "no reason supplied")
            connectionHandler?.invoke(TransportState.Disconnected(reason))
        }

        s.on(Socket.EVENT_CONNECT_ERROR) { args ->
            connecting.set(false)
            val reason = describeError(args.firstOrNull())
            // An auth rejection is fatal - retrying with the same bad signature
            // just hammers the server. Anything else is transient.
            val fatal = FATAL_MARKERS.any { reason.contains(it, ignoreCase = true) }
            FynoLog.e(
                if (fatal) "connection refused (fatal, reconnection disabled)"
                else "connection error (will retry)",
                event = Socket.EVENT_CONNECT_ERROR,
                detail = reason.ifBlank { "no detail supplied by server" },
            )
            if (fatal) s.io().reconnection(false)
            connectionHandler?.invoke(TransportState.Failed(reason, fatal))
        }

        s.io().on("reconnect_attempt") { args ->
            val n = (args.firstOrNull() as? Int) ?: 0
            FynoLog.i("reconnect attempt #$n")
            connectionHandler?.invoke(TransportState.Reconnecting(n))
        }
        s.io().on("reconnect_failed") {
            FynoLog.e("reconnection gave up")
            connectionHandler?.invoke(TransportState.Failed("Reconnection failed", false))
        }
        s.io().on("error") { args ->
            FynoLog.e("manager error", detail = describeError(args.firstOrNull()))
        }

        // Catch-all tracing: shows every event the server actually sends, including
        // ones the SDK does not handle. Debug-only, and redacted like all logging.
        if (FynoLog.verbose || FynoLog.diagnosticsEnabled) {
            s.onAnyIncoming { args ->
                val name = args.firstOrNull()?.toString().orEmpty()
                val body = args.drop(1).joinToString(" | ") { it?.toString().orEmpty() }
                FynoLog.d("<- inbound", event = name, detail = body.take(600))
            }
            s.onAnyOutgoing { args ->
                val name = args.firstOrNull()?.toString().orEmpty()
                val body = args.drop(1).joinToString(" | ") { it?.toString().orEmpty() }
                FynoLog.d("-> outbound", event = name, detail = body.take(600))
            }
        }

        s.connect()
    }

    private fun describePayload(payload: Any?): String = when (payload) {
        null -> "(no args)"
        is JSONObject -> payload.toString().take(400)
        else -> "${payload.javaClass.simpleName}=$payload"
    }

    /**
     * Socket.IO hands back Exception / JSONObject / String depending on failure
     * mode; `toString()` on an Exception alone often yields a bare class name.
     */
    private fun describeError(raw: Any?): String = when (raw) {
        null -> ""
        is Throwable -> buildString {
            append(raw.javaClass.simpleName)
            raw.message?.let { append(": ").append(it) }
            raw.cause?.let { append(" (caused by ").append(it.javaClass.simpleName)
                it.message?.let { m -> append(": ").append(m) }
                append(")") }
        }
        is JSONObject -> raw.optString("message").ifEmpty { raw.toString() }
        else -> raw.toString()
    }

    override fun disconnect() {
        connecting.set(false)
        FynoLog.i("disconnect() requested by host app")
        socket?.disconnect()
        connectionHandler?.invoke(TransportState.Disconnected("client disconnect"))
    }

    override fun emit(event: String, payload: Any?) {
        val s = socket
        if (s == null || !s.connected()) {
            // Silent drops here are why "nothing happened" bugs are hard to chase.
            FynoLog.w("emit dropped: socket not connected", event = event)
            droppedEmitHandler?.invoke(event)
            return
        }
        FynoLog.d("emit", event = event, detail = describePayload(payload))
        if (payload == null) s.emit(event) else s.emit(event, payload)
    }

    override fun on(event: String, handler: (JSONObject) -> Unit) {
        pendingHandlers.getOrPut(event) { mutableListOf() }.add(handler)
        // If the socket already exists, bind immediately; otherwise connect() will.
        socket?.let { bind(it, event, handler) }
    }

    private fun bind(s: Socket, event: String, handler: (JSONObject) -> Unit) {
        s.on(event) { args ->
            when (val first = args.firstOrNull()) {
                is JSONObject -> handler(first)
                is String -> runCatching { handler(JSONObject(first)) }
                    .onFailure { FynoLog.w("unparseable payload", event = event, detail = it.message) }
                else -> FynoLog.w("unexpected payload type", event = event,
                    detail = first?.javaClass?.simpleName ?: "null")
            }
        }
    }

    private fun bindPendingHandlers(s: Socket) {
        if (handlersBound) return
        var count = 0
        pendingHandlers.forEach { (event, list) ->
            list.forEach { bind(s, event, it); count++ }
        }
        handlersBound = true
        FynoLog.d("bound $count inbound handler(s)", detail = pendingHandlers.keys.joinToString())
    }

    /** Visible for tests: events with at least one bound handler. */
    internal fun boundEvents(): Set<String> =
        if (handlersBound) pendingHandlers.keys.toSet() else emptySet()

    override fun onConnectionChange(handler: (TransportState) -> Unit) { connectionHandler = handler }

    override fun onEmitDropped(handler: (String) -> Unit) { droppedEmitHandler = handler }

    override fun removeAllListeners() {
        socket?.offAnyIncoming()
        socket?.offAnyOutgoing()
        socket?.off()
        socket?.io()?.off()
        connectionHandler = null
        droppedEmitHandler = null
        pendingHandlers.clear()
        handlersBound = false
        transportListenersBound = false
        connecting.set(false)
    }

    private companion object {
        private val FATAL_MARKERS = listOf(
            "auth", "signature", "unauthor", "forbidden", "invalid workspace", "403", "401",
        )
    }
}
