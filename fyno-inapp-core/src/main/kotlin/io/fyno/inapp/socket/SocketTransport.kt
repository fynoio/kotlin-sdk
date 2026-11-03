package io.fyno.inapp.socket

import org.json.JSONObject

internal interface SocketTransport {
    fun connect()
    fun disconnect()
    /**
     * @param payload emitted as a single Socket.IO argument. Not every event takes
     * an object - `updateLastSeen` expects a bare `true`. Pass null to emit the
     * event with no arguments.
     */
    fun emit(event: String, payload: Any? = null)
    fun on(event: String, handler: (JSONObject) -> Unit)
    fun onConnectionChange(handler: (TransportState) -> Unit)
    /** Notified when an emit is dropped because the socket is not connected. */
    fun onEmitDropped(handler: (String) -> Unit)
    fun removeAllListeners()
}

internal sealed interface TransportState {
    data object Connecting : TransportState
    data object Connected : TransportState
    /** [reason] is Socket.IO's disconnect cause, e.g. "io server disconnect",
     *  "transport close", "ping timeout" - a server kick and a network drop
     *  otherwise look identical. */
    data class Disconnected(val reason: String? = null) : TransportState
    data class Reconnecting(val attempt: Int) : TransportState
    data class Failed(val reason: String, val fatal: Boolean) : TransportState
}
