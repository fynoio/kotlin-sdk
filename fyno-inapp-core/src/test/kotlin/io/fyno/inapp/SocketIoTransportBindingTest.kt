package io.fyno.inapp

import io.fyno.inapp.core.FynoInAppConfig
import io.fyno.inapp.socket.SocketIoTransport
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The real transport, not a fake.
 *
 * `on()` is always called before `connect()` (FynoInApp.connect wires handlers
 * first). The original implementation did `socket?.on(...)`, and `socket` is only
 * created inside `connect()` - so every inbound handler was silently discarded
 * and no message ever reached the SDK.
 */
@RunWith(RobolectricTestRunner::class)
class SocketIoTransportBindingTest {

    private val transports = mutableListOf<SocketIoTransport>()

    private fun transport(): SocketIoTransport = SocketIoTransport(
        config = FynoInAppConfig(
            workspaceId = "ws", integrationId = "int", userId = "u1",
            signature = "sig-value-long",
            // Unroutable by design: the socket object is built and handlers bound
            // without any successful network activity.
            endpoint = "https://127.0.0.1:1",
        ),
        appId = "io.fyno.inapp.sample",
    ).also { transports += it }

    @After fun tearDown() {
        transports.forEach { runCatching { it.removeAllListeners(); it.disconnect() } }
    }

    @Test fun `handlers registered before connect are bound once connect runs`() {
        val t = transport()
        t.on("message") {}
        t.on("messages:state") {}
        t.on("connectionSuccess") {}

        assertTrue("nothing should be bound before connect", t.boundEvents().isEmpty())

        t.connect()

        assertEquals(
            "handlers registered before connect must survive - this is the bug",
            setOf("message", "messages:state", "connectionSuccess"),
            t.boundEvents(),
        )
    }

    @Test fun `handlers registered after connect are bound immediately`() {
        val t = transport()
        t.connect()
        t.on("statusUpdated") {}
        assertTrue(t.boundEvents().contains("statusUpdated"))
    }

    @Test fun `repeated connect does not rebind handlers`() {
        val t = transport()
        t.on("message") {}
        t.connect()
        val first = t.boundEvents()
        // Foregrounding calls connect() again via the lifecycle observer.
        t.connect()
        t.connect()
        assertEquals(first, t.boundEvents())
    }

    @Test fun `removeAllListeners clears binding state for reuse`() {
        val t = transport()
        t.on("message") {}
        t.connect()
        assertTrue(t.boundEvents().isNotEmpty())

        t.removeAllListeners()
        assertTrue(t.boundEvents().isEmpty())
    }
}
