package io.fyno.inapp

import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.core.FynoInAppConfig
import io.fyno.inapp.core.LifecycleMode
import io.fyno.inapp.persistence.NoopMessageCache
import io.fyno.inapp.socket.SocketTransport
import io.fyno.inapp.socket.TransportState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** markAll:delete is answered by an empty `messages:state` broadcast to every session of the user (inapp/ws/socket.ts). */
@OptIn(ExperimentalCoroutinesApi::class)
class DeleteAllTest {

    private class FakeTransport : SocketTransport {
        private val handlers = LinkedHashMap<String, MutableList<(JSONObject) -> Unit>>()
        private var connection: ((TransportState) -> Unit)? = null
        val emitted = mutableListOf<Pair<String, Any?>>()
        override fun connect() { connection?.invoke(TransportState.Connected) }
        override fun disconnect() = Unit
        override fun emit(event: String, payload: Any?) { emitted += event to payload }
        override fun on(event: String, handler: (JSONObject) -> Unit) { handlers.getOrPut(event) { mutableListOf() }.add(handler) }
        override fun onConnectionChange(handler: (TransportState) -> Unit) { connection = handler }
        override fun onEmitDropped(handler: (String) -> Unit) = Unit
        override fun removeAllListeners() = handlers.clear()
        fun deliver(event: String, payload: JSONObject) = handlers[event].orEmpty().forEach { it(payload) }
    }

    private fun TestScope.client(t: SocketTransport) = FynoInApp(
        config = FynoInAppConfig(
            workspaceId = "ws", integrationId = "int", userId = "u1",
            signature = "sig-value-long", endpoint = "https://inapp.fyno.io",
            lifecycleMode = LifecycleMode.Manual, persistenceEnabled = false,
        ),
        transport = t, cache = NoopMessageCache,
        scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
    )

    /** Same nesting the server sends for get:messages. */
    private fun page(vararg ids: String) = JSONObject()
        .put("messages", JSONObject()
            .put("messages", JSONArray().apply { ids.forEach { put(JSONObject().put("_id", it).put("notification_content", JSONObject().put("title", it))) } })
            .put("total", ids.size).put("unread", ids.size))
        .put("filter", "all").put("page", 1)

    /** Exactly what the server broadcasts after markAll:delete. */
    private val deleteAllBroadcast get() = JSONObject()
        .put("messages", JSONObject().put("messages", JSONArray()).put("unreadCount", 0).put("count", 0).put("total", 0).put("unread", 0))
        .put("filter", "all").put("page", 1)

    private fun TestScope.loaded(t: FakeTransport): FynoInApp {
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()
        t.deliver("connectionSuccess", JSONObject())
        t.deliver("messages:state", page("m1", "m2")); advanceUntilIdle()
        assertEquals(listOf("m1", "m2"), sdk.state.value.messages.map { it.id })
        return sdk
    }

    @Test fun `delete-all from another session empties this inbox`() = runTest {
        val t = FakeTransport()
        val sdk = loaded(t)
        t.deliver("messages:state", deleteAllBroadcast); advanceUntilIdle()
        assertTrue(sdk.state.value.messages.isEmpty())
        assertEquals(0, sdk.state.value.unreadCount)
    }

    @Test fun `a page requested before delete-all does not bring messages back`() = runTest {
        val t = FakeTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()
        t.deliver("connectionSuccess", JSONObject()) // page 1 now in flight
        sdk.deleteAllMessages(); advanceUntilIdle()
        t.deliver("messages:state", deleteAllBroadcast)
        t.deliver("messages:state", page("m1", "m2")) // the stale reply lands last
        advanceUntilIdle()
        assertTrue("stale page resurrected deleted messages", sdk.state.value.messages.isEmpty())

        // Later broadcasts are handled normally again.
        t.deliver("message", JSONObject().put("_id", "m3").put("notification_content", JSONObject().put("title", "new"))); advanceUntilIdle()
        assertEquals(listOf("m3"), sdk.state.value.messages.map { it.id })
    }

    @Test fun `a failed delete-all restores the inbox from the server`() = runTest {
        val t = FakeTransport()
        val sdk = loaded(t)
        sdk.deleteAllMessages(); advanceUntilIdle()
        assertTrue(sdk.state.value.messages.isEmpty())
        t.emitted.clear()

        t.deliver("messages:error", JSONObject().put("message", "Temporary service unavailable, please retry").put("retryable", true))
        advanceUntilIdle()
        assertEquals("must resync page 1", 1, t.emitted.count { it.first == "get:messages" })
        t.deliver("messages:state", page("m1", "m2")); advanceUntilIdle()
        assertEquals(listOf("m1", "m2"), sdk.state.value.messages.map { it.id })
    }

    @Test fun `an unreadable empty payload never wipes the inbox`() = runTest {
        val t = FakeTransport()
        val sdk = loaded(t)
        t.deliver("messages:state", JSONObject().put("page", 1).put("unexpected", JSONArray())); advanceUntilIdle()
        assertEquals(listOf("m1", "m2"), sdk.state.value.messages.map { it.id })
    }
}
