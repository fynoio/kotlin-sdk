package io.fyno.inapp

import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.core.FynoInAppConfig
import io.fyno.inapp.core.LifecycleMode
import io.fyno.inapp.internal.FynoLog
import io.fyno.inapp.model.InAppMessage
import io.fyno.inapp.model.NotificationContent
import io.fyno.inapp.persistence.MessageCache
import io.fyno.inapp.socket.SocketTransport
import io.fyno.inapp.socket.TransportState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class LogoutCleanupTest {

    private class FakeCache(var stored: List<InAppMessage> = emptyList()) : MessageCache {
        val purgeCount = AtomicInteger(0)
        val saveCount = AtomicInteger(0)
        override suspend fun load() = stored
        override suspend fun save(messages: List<InAppMessage>) {
            stored = messages; saveCount.incrementAndGet()
        }
        override suspend fun purge() { stored = emptyList(); purgeCount.incrementAndGet() }
    }

    private class FakeTransport : SocketTransport {
        var connected = false
        var listenersRemoved = false
        val emitted = mutableListOf<String>()
        override fun connect() { connected = true }
        override fun disconnect() { connected = false }
        override fun emit(event: String, payload: Any?) { emitted += event }
        override fun on(event: String, handler: (JSONObject) -> Unit) = Unit
        var connectionHandler: ((TransportState) -> Unit)? = null
        override fun onConnectionChange(handler: (TransportState) -> Unit) { connectionHandler = handler }
        override fun onEmitDropped(handler: (String) -> Unit) = Unit
        override fun removeAllListeners() { listenersRemoved = true }
    }

    private fun config() = FynoInAppConfig(
        workspaceId = "ws", integrationId = "int", userId = "u1",
        signature = "sig", endpoint = "https://inapp.fyno.io",
        lifecycleMode = LifecycleMode.Manual,
    )

    private fun TestScope.client(cache: MessageCache, transport: SocketTransport) =
        FynoInApp(
            config = config(),
            transport = transport,
            cache = cache,
            scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
        )

    @Test fun `disconnect keeps the cache`() = runTest {
        val cache = FakeCache(listOf(InAppMessage(id = "m1")))
        val transport = FakeTransport()
        val sdk = client(cache, transport)

        sdk.connect(); advanceUntilIdle()
        sdk.disconnect(); advanceUntilIdle()

        assertEquals("disconnect must not purge the inbox cache", 0, cache.purgeCount.get())
        assertFalse(transport.connected)
        assertFalse("disconnect must not tear down listeners", transport.listenersRemoved)
    }

    @Test fun `reset purges the cache exactly once and zeroes state`() = runTest {
        val cache = FakeCache(listOf(InAppMessage(id = "m1"), InAppMessage(id = "m2")))
        val transport = FakeTransport()
        val sdk = client(cache, transport)

        sdk.connect(); advanceUntilIdle()
        assertTrue("cache should have seeded state", sdk.state.value.messages.isNotEmpty())

        sdk.reset(); advanceUntilIdle()

        assertEquals(1, cache.purgeCount.get())
        assertTrue(cache.stored.isEmpty())
        assertTrue("state must be zeroed on logout", sdk.state.value.messages.isEmpty())
        assertEquals(0, sdk.state.value.unreadCount)
        assertEquals(0, sdk.state.value.totalCount)
        assertFalse(transport.connected)
        assertTrue("listeners must be removed on logout", transport.listenersRemoved)
    }

    @Test fun `reset wipes diagnostics so they cannot leak to the next user`() = runTest {
        FynoLog.diagnosticsEnabled = true
        try {
            val sdk = client(FakeCache(), FakeTransport())
            sdk.connect(); advanceUntilIdle()
            FynoLog.i("connecting", detail = "user=u1 ws=ws origin=com.customer.app")
            assertTrue(sdk.diagnostics.value.isNotEmpty())

            sdk.reset(); advanceUntilIdle()

            assertTrue(
                "previous user's session lines must not survive logout",
                sdk.diagnostics.value.isEmpty(),
            )
        } finally {
            FynoLog.diagnosticsEnabled = false
            FynoLog.clear()
        }
    }

    @Test fun `a reset instance refuses to reconnect`() = runTest {
        val sdk = client(FakeCache(), FakeTransport())
        sdk.connect(); advanceUntilIdle()
        sdk.reset(); advanceUntilIdle()
        assertThrows(IllegalStateException::class.java) { sdk.connect() }
    }

    @Test fun `a reset instance emits nothing further`() = runTest {
        val transport = FakeTransport()
        val sdk = client(FakeCache(), transport)
        sdk.connect(); advanceUntilIdle()
        sdk.reset(); advanceUntilIdle()

        transport.emitted.clear()
        sdk.markAllAsRead()
        sdk.deleteAllMessages()
        sdk.updateLastSeen()
        advanceUntilIdle()
        assertTrue("no traffic may leave a logged-out client", transport.emitted.isEmpty())
    }

    @Test fun `tracking-only statuses do not rewrite the encrypted cache`() = runTest {
        val cache = FakeCache()
        val sdk = client(cache, FakeTransport())
        sdk.connect(); advanceUntilIdle()

        sdk.markAsRead("m1"); advanceUntilIdle()
        val afterRead = cache.saveCount.get()

        // SEEN/OPENED/CLICKED fire constantly while scrolling.
        repeat(10) { sdk.markAsSeen("m$it"); sdk.markAsOpened("m$it"); sdk.markAsClicked("m$it") }
        advanceUntilIdle()

        assertEquals("tracking statuses must not trigger cache writes", afterRead, cache.saveCount.get())
    }
}
