package io.fyno.inapp

import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.core.FynoInAppConfig
import io.fyno.inapp.core.LifecycleMode
import io.fyno.inapp.model.*
import io.fyno.inapp.persistence.NoopMessageCache
import io.fyno.inapp.socket.SocketTransport
import io.fyno.inapp.socket.TransportState
import io.fyno.inapp.store.InAppAction
import io.fyno.inapp.store.InAppReducer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StateManagementTest {

    // ---------- mark all as read must not empty the list ----------

    private fun msg(id: String) = InAppMessage(
        id = id, notificationContent = NotificationContent(title = id),
    )

    @Test fun `markAllAsRead keeps every message and only flips read state`() {
        var s = InAppState()
        repeat(4) { s = InAppReducer.reduce(s, InAppAction.MessageReceived(msg("m$it"))) }
        val before = s.messages.map { it.id }

        s = InAppReducer.reduce(s, InAppAction.AllRead)

        assertEquals("messages must not be removed", before, s.messages.map { it.id })
        assertEquals(4, s.totalCount)
        assertEquals(0, s.unreadCount)
        assertTrue(s.messages.all { it.isRead })
    }

    @Test fun `an unsolicited empty broadcast cannot wipe the inbox`() {
        var s = InAppState()
        repeat(3) { s = InAppReducer.reduce(s, InAppAction.MessageReceived(msg("m$it"))) }

        // This is what markAll:read produced: a broadcast carrying the (now empty)
        // unread set, which the SDK never asked for.
        s = InAppReducer.reduce(s, InAppAction.PageLoaded(
            messages = emptyList(), page = 1, totalCount = 0, unreadCount = 0,
            append = false, solicited = false,
        ))

        assertEquals("a broadcast must never replace the list", 3, s.messages.size)
    }

    @Test fun `an unsolicited broadcast updates known messages in place`() {
        var s = InAppReducer.reduce(InAppState(), InAppAction.MessageReceived(msg("m1")))
        assertEquals(1, s.unreadCount)

        val readVersion = msg("m1").copy(isRead = true, status = listOf(MessageStatus.READ))
        s = InAppReducer.reduce(s, InAppAction.PageLoaded(
            messages = listOf(readVersion), page = 1, totalCount = 0, unreadCount = 0,
            append = false, solicited = false,
        ))

        assertEquals(1, s.messages.size)
        assertTrue(s.messages.single().isRead)
        assertEquals("counts are recomputed locally for broadcasts", 0, s.unreadCount)
    }

    @Test fun `a solicited empty page does clear a genuinely empty inbox`() {
        var s = InAppReducer.reduce(InAppState(), InAppAction.MessageReceived(msg("m1")))
        s = InAppReducer.reduce(s, InAppAction.PageLoaded(
            messages = emptyList(), page = 1, totalCount = 0, unreadCount = 0,
            append = false, solicited = true,
        ))
        assertTrue("a real refresh returning nothing means empty", s.messages.isEmpty())
    }

    // ---------- pagination ----------

    @Test fun `loading more is latched so a fast scroll cannot double-request`() {
        var s = InAppState(pagination = PaginationState(page = 1, hasMore = true))
        s = InAppReducer.reduce(s, InAppAction.LoadingMoreStarted)
        assertTrue(s.pagination.isLoadingMore)

        s = InAppReducer.reduce(s, InAppAction.PageLoaded(
            messages = listOf(msg("m1")), page = 2, totalCount = 10, unreadCount = 1,
            append = true, pageSize = 20,
        ))
        assertFalse("latch must clear once the page lands", s.pagination.isLoadingMore)
    }

    // ---------- connection / event duplication ----------

    private class CountingTransport : SocketTransport {
        val handlers = LinkedHashMap<String, MutableList<(JSONObject) -> Unit>>()
        var connectCalls = 0
        val emitted = mutableListOf<Pair<String, JSONObject>>()
        val rawEmitted = mutableListOf<Pair<String, Any?>>()
        private var connectionHandler: ((TransportState) -> Unit)? = null

        override fun connect() {
            connectCalls++
            connectionHandler?.invoke(TransportState.Connected)
        }
        override fun disconnect() { connectionHandler?.invoke(TransportState.Disconnected("client")) }
        override fun emit(event: String, payload: Any?) {
            emitted += event to (payload as? JSONObject ?: JSONObject())
            rawEmitted += event to payload
        }
        override fun on(event: String, handler: (JSONObject) -> Unit) {
            handlers.getOrPut(event) { mutableListOf() }.add(handler)
        }
        override fun onConnectionChange(handler: (TransportState) -> Unit) { connectionHandler = handler }
        override fun onEmitDropped(handler: (String) -> Unit) = Unit
        override fun removeAllListeners() { handlers.clear() }

        fun deliver(event: String, payload: JSONObject) {
            handlers[event]?.forEach { it(payload) }
        }
        fun handlerCount(event: String) = handlers[event]?.size ?: 0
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

    @Test fun `calling connect twice does not register handlers twice`() = runTest {
        val t = CountingTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()
        sdk.connect(); advanceUntilIdle()

        assertEquals("duplicate handlers deliver every event twice", 1, t.handlerCount("message"))
        assertEquals(1, t.handlerCount("messages:state"))
    }

    @Test fun `a single inbound message produces exactly one state entry and one event`() = runTest {
        val t = CountingTransport()
        val sdk = client(t)
        val received = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            sdk.events.collect { if (it is InAppEvent.MessageReceived) received += it.message.id }
        }
        sdk.connect(); advanceUntilIdle()
        sdk.connect(); advanceUntilIdle() // double connect, as the lifecycle used to cause

        t.deliver("message", JSONObject().put("_id", "m1")
            .put("notification_content", JSONObject().put("title", "One")))
        advanceUntilIdle()

        assertEquals(listOf("m1"), sdk.state.value.messages.map { it.id })
        assertEquals("event must not be emitted twice", listOf("m1"), received)
        assertEquals(1, sdk.state.value.unreadCount)
    }

    @Test fun `first page is requested once per connection`() = runTest {
        val t = CountingTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()

        // Both triggers fire: transport Connected, then the server's connectionSuccess.
        t.deliver("connectionSuccess", JSONObject().put("hasUnseen", false))
        advanceUntilIdle()

        val pageOneRequests = t.emitted.count {
            it.first == "get:messages" && it.second.optInt("page") == 1
        }
        assertEquals("page 1 must be fetched once, not once per trigger", 1, pageOneRequests)
    }

    @Test fun `reconnect resyncs from page 1 again`() = runTest {
        val t = CountingTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()
        t.emitted.clear()

        sdk.disconnect(); advanceUntilIdle()
        t.connect(); advanceUntilIdle() // reconnect

        assertTrue(
            "a new connection must resync page 1",
            t.emitted.any { it.first == "get:messages" && it.second.optInt("page") == 1 },
        )
    }

    @Test fun `updateLastSeen emits a bare true, not an object`() = runTest {
        val t = CountingTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()
        t.rawEmitted.clear()

        sdk.updateLastSeen(); advanceUntilIdle()

        val sent = t.rawEmitted.single { it.first == "updateLastSeen" }
        assertEquals("server expects a bare boolean payload", true, sent.second)
    }

    @Test fun `bulk actions emit with no arguments`() = runTest {
        val t = CountingTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()
        t.rawEmitted.clear()

        sdk.markAllAsRead(); sdk.deleteAllMessages(); advanceUntilIdle()

        assertNull(t.rawEmitted.single { it.first == "markAll:read" }.second)
        assertNull(t.rawEmitted.single { it.first == "markAll:delete" }.second)
    }

    @Test fun `switching tabs keeps messages and sends no request`() = runTest {
        val t = CountingTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()

        t.deliver("messages:state", JSONObject()
            .put("page", 1).put("totalCount", 2).put("unreadCount", 1)
            .put("messages", JSONArray()
                .put(JSONObject().put("_id", "m1").put("isRead", true)
                    .put("notification_content", JSONObject().put("title", "Read one")))
                .put(JSONObject().put("_id", "m2")
                    .put("notification_content", JSONObject().put("title", "Unread one")))))
        advanceUntilIdle()
        assertEquals(2, sdk.state.value.messages.size)
        t.emitted.clear()

        sdk.setReadFilter(ReadFilter.Unread); advanceUntilIdle()

        // The reported bug: the tab switch re-queried and an empty reply wiped it.
        assertEquals("messages must not disappear", 2, sdk.state.value.messages.size)
        assertEquals(listOf("m2"), sdk.state.value.visibleMessages.map { it.id })
        assertTrue(
            "All/Unread are local - no server request",
            t.emitted.none { it.first == "get:messages" },
        )

        sdk.setReadFilter(ReadFilter.All); advanceUntilIdle()
        assertEquals("switching back restores the full list", 2,
            sdk.state.value.visibleMessages.size)
    }

    @Test fun `pages accumulate for lazy loading rather than replacing`() = runTest {
        val t = CountingTransport()
        val sdk = client(t)
        sdk.connect(); advanceUntilIdle()

        fun page(n: Int, ids: List<String>) = JSONObject()
            .put("page", n).put("totalCount", 40).put("unreadCount", 0)
            .put("messages", JSONArray().apply {
                ids.forEach { put(JSONObject().put("_id", it)
                    .put("notification_content", JSONObject().put("title", it))) }
            })

        t.deliver("messages:state", page(1, (1..20).map { "m$it" }))
        advanceUntilIdle()
        assertEquals(20, sdk.state.value.messages.size)
        assertTrue(sdk.state.value.pagination.hasMore)

        // Lazy load asks for the next page, so the reply is solicited.
        sdk.loadNext(); advanceUntilIdle()
        t.deliver("messages:state", page(2, (21..40).map { "m$it" }))
        advanceUntilIdle()
        assertEquals("page 2 must append, not replace", 40, sdk.state.value.messages.size)
        assertEquals("m1", sdk.state.value.messages.first().id)
        assertEquals("m40", sdk.state.value.messages.last().id)
        assertFalse("all 40 loaded - no more pages", sdk.state.value.pagination.hasMore)
    }
}
