package io.fyno.inapp

import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.core.FynoInAppConfig
import io.fyno.inapp.core.LifecycleMode
import io.fyno.inapp.model.InAppEvent
import io.fyno.inapp.persistence.NoopMessageCache
import io.fyno.inapp.socket.SocketTransport
import io.fyno.inapp.socket.TransportState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Regression cover for a silent wiring bug: handlers were registered via
 * `socket?.on(...)` before `connect()` had created the socket, so every inbound
 * listener no-opped. Connection state still updated (it is stored in a field),
 * so the socket looked healthy while no messages ever arrived.
 *
 * The fake below models that ordering faithfully - it refuses to deliver events
 * unless the transport actually bound the handler.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InboundWiringTest {

    /** Mimics SocketIoTransport: handlers registered before connect must survive. */
    private class OrderSensitiveTransport : SocketTransport {
        private val pending = LinkedHashMap<String, MutableList<(JSONObject) -> Unit>>()
        private var bound = false
        var connected = false
        val emitted = mutableListOf<Pair<String, JSONObject>>()
        val rawEmitted = mutableListOf<Pair<String, Any?>>()
        private var connectionHandler: ((TransportState) -> Unit)? = null

        override fun connect() {
            connected = true
            bound = true // socket now exists; pending handlers get attached
            connectionHandler?.invoke(TransportState.Connected)
        }
        override fun disconnect() { connected = false }
        override fun emit(event: String, payload: Any?) {
            emitted += event to (payload as? JSONObject ?: JSONObject())
            rawEmitted += event to payload
        }
        override fun on(event: String, handler: (JSONObject) -> Unit) {
            pending.getOrPut(event) { mutableListOf() }.add(handler)
        }
        override fun onConnectionChange(handler: (TransportState) -> Unit) { connectionHandler = handler }
        override fun onEmitDropped(handler: (String) -> Unit) = Unit
        override fun removeAllListeners() { pending.clear(); bound = false }

        /** Delivers an inbound event, only if the handler was actually bound. */
        fun deliver(event: String, payload: JSONObject): Boolean {
            if (!bound) return false
            val handlers = pending[event] ?: return false
            handlers.forEach { it(payload) }
            return true
        }
    }

    private fun TestScope.client(t: SocketTransport) = FynoInApp(
        config = FynoInAppConfig(
            workspaceId = "ws", integrationId = "int", userId = "u1",
            signature = "sig-value-long", endpoint = "https://inapp.fyno.io",
            lifecycleMode = LifecycleMode.Manual, persistenceEnabled = false,
        ),
        transport = t,
        cache = NoopMessageCache,
        scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
    )

    private fun message(id: String, title: String, silent: Boolean = false) = JSONObject()
        .put("_id", id)
        .put("notification_content", JSONObject()
            .put("title", title).put("body", "b").put("silent_message", silent))

    @Test fun `inbound handlers registered before connect still receive events`() {
        val t = OrderSensitiveTransport()
        runTest {
            val sdk = client(t)
            sdk.connect(); advanceUntilIdle()

            assertTrue(
                "connectionSuccess handler was never bound - inbound wiring is broken",
                t.deliver("connectionSuccess", JSONObject().put("hasUnseen", false)),
            )
        }
    }

    @Test fun `the first page is requested on connectionSuccess, not on socket open`() = runTest {
        val t = OrderSensitiveTransport()
        val sdk = client(t)
        sdk.connect()
        runCurrent()

        // The socket being open does not mean the server will answer yet.
        assertTrue(
            "requesting before connectionSuccess loses the reply",
            t.emitted.none { it.first == "get:messages" },
        )

        t.deliver("connectionSuccess", JSONObject().put("hasUnseen", false))
        advanceUntilIdle()

        val reqs = t.emitted.filter { it.first == "get:messages" }
        assertEquals("page 1 must be fetched once per connection", 1, reqs.size)
        assertEquals(1, reqs.single().second.getInt("page"))
        // `filter` carries a TAG. Sending "all" here matched no tag and the server
        // answered with an empty page, so nothing ever loaded.
        assertFalse(
            "no tag selected means no filter field",
            reqs.single().second.has("filter"),
        )
    }

    @Test fun `a server that never sends connectionSuccess still loads via fallback`() = runTest {
        val t = OrderSensitiveTransport()
        val sdk = client(t)
        sdk.connect()
        runCurrent()
        assertTrue(t.emitted.none { it.first == "get:messages" })

        // No connectionSuccess ever arrives.
        advanceTimeBy(4_000); runCurrent()

        assertEquals(
            "the fallback must rescue a server that does not signal readiness",
            1, t.emitted.count { it.first == "get:messages" },
        )
    }

    @Test fun `the fallback does not double-request when connectionSuccess arrives`() = runTest {
        val t = OrderSensitiveTransport()
        val sdk = client(t)
        sdk.connect(); runCurrent()
        t.deliver("connectionSuccess", JSONObject().put("hasUnseen", false))
        advanceTimeBy(10_000); runCurrent()

        assertEquals(1, t.emitted.count { it.first == "get:messages" })
    }

    @Test fun `selecting a tag sends it as the filter`() = runTest {
        val t = OrderSensitiveTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()
        t.emitted.clear()

        sdk.setTagFilter("payments"); advanceUntilIdle()

        val req = t.emitted.single { it.first == "get:messages" }
        assertEquals("payments", req.second.getString("filter"))
        assertEquals(1, req.second.getInt("page"))
    }

    @Test fun `messages state populates the inbox`() = runTest {
        val t = OrderSensitiveTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()

        val payload = JSONObject()
            .put("page", 1)
            .put("totalCount", 2)
            .put("unreadCount", 2)
            .put("messages", JSONArray()
                .put(message("m1", "First"))
                .put(message("m2", "Second")))

        assertTrue(t.deliver("messages:state", payload))
        advanceUntilIdle()

        assertEquals(listOf("m1", "m2"), sdk.state.value.messages.map { it.id })
        assertEquals(2, sdk.state.value.unreadCount)
        assertEquals("First", sdk.state.value.messages.first().notificationContent.title)
    }

    @Test fun `incoming message reaches both state and the event flow`() = runTest {
        val t = OrderSensitiveTransport()
        val sdk = client(t)
        val received = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            sdk.events.collect { if (it is InAppEvent.MessageReceived) received += it.message.id }
        }
        sdk.connect(); advanceUntilIdle()

        assertTrue(t.deliver("message", message("new-1", "Hello")))
        advanceUntilIdle()

        assertEquals(listOf("new-1"), sdk.state.value.messages.map { it.id })
        assertEquals(1, sdk.state.value.unreadCount)
        assertEquals(listOf("new-1"), received)
    }

    @Test fun `silent message fires the callback but stays out of the inbox`() = runTest {
        val t = OrderSensitiveTransport()
        val sdk = client(t)
        val received = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            sdk.events.collect { if (it is InAppEvent.MessageReceived) received += it.message.id }
        }
        sdk.connect(); advanceUntilIdle()

        assertTrue(t.deliver("message", message("silent-1", "Bg", silent = true)))
        advanceUntilIdle()

        assertEquals(listOf("silent-1"), received)
        assertTrue(sdk.state.value.messages.isEmpty())
    }

    @Test fun `statusUpdated from another device updates local state`() = runTest {
        val t = OrderSensitiveTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()
        t.deliver("message", message("m1", "One")); advanceUntilIdle()
        assertEquals(1, sdk.state.value.unreadCount)

        t.deliver("statusUpdated", JSONObject().put("messageId", "m1").put("status", "READ"))
        advanceUntilIdle()

        assertEquals(0, sdk.state.value.unreadCount)
        assertTrue(sdk.state.value.messages.single().isRead)
    }

    @Test fun `server error payload surfaces on state`() = runTest {
        val t = OrderSensitiveTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()

        t.deliver("messages:error", JSONObject()
            .put("message", "Temporary service unavailable, please retry")
            .put("retryable", true))
        advanceUntilIdle()

        val err = sdk.state.value.error
        assertNotNull("server errors must reach state", err)
        assertTrue(err!!.retryable)
        assertEquals("messages:error", err.event)
    }
}
