package io.fyno.inapp

import io.fyno.inapp.core.FynoInAppConfig
import io.fyno.inapp.socket.SocketIoTransport
import org.junit.Assert.*
import org.junit.Test

/**
 * The server validates `socket.handshake.headers.origin`. Native Android sends no
 * browser Origin, so the SDK supplies the app's package name instead.
 */
class HandshakeTest {

    private val packageName = "com.customer.app"

    private fun transport() = SocketIoTransport(
        config = FynoInAppConfig(
            workspaceId = "ws", integrationId = "int", userId = "u1",
            signature = "hmac-super-secret-value", endpoint = "https://inapp.fyno.io",
        ),
        appId = packageName,
    )

    @Test fun `origin header carries the app package name`() {
        val headers = transport().handshakeHeaders()
        assertEquals(listOf(packageName), headers["origin"])
    }

    @Test fun `origin is mirrored into the auth payload`() {
        assertEquals(packageName, transport().handshakeAuth()["origin"])
        assertEquals(packageName, transport().handshakeAuth()["app_id"])
    }

    @Test fun `signature is sent in both auth and header as the server expects`() {
        val t = transport()
        assertEquals("hmac-super-secret-value", t.handshakeAuth()["x-fyno-signature"])
        assertEquals(listOf("hmac-super-secret-value"), t.handshakeHeaders()["x-fyno-signature"])
    }

    @Test fun `platform identifies the client as android`() {
        assertEquals("android", transport().handshakeAuth()["platform"])
    }

    @Test fun `required identity fields are present for integration lookup`() {
        val auth = transport().handshakeAuth()
        assertEquals("u1", auth["user_id"])
        assertEquals("ws", auth["WS_ID"])
        assertEquals("int", auth["Integration_ID"])
    }

    @Test fun `an explicit origin overrides the suffixed applicationId`() {
        // context.packageName would return "io.fyno.inapp.sample.headless" when the
        // build applies an applicationIdSuffix; the registered origin is the base.
        val t = SocketIoTransport(
            config = FynoInAppConfig(
                workspaceId = "ws", integrationId = "int", userId = "u1",
                signature = "hmac-super-secret-value", endpoint = "https://inapp.fyno.io",
                origin = "io.fyno.inapp.sample",
            ),
            appId = "io.fyno.inapp.sample",
        )
        assertEquals(listOf("io.fyno.inapp.sample"), t.handshakeHeaders()["origin"])
        assertFalse(t.handshakeHeaders()["origin"]!!.single().endsWith(".headless"))
    }

    @Test fun `a blank explicit origin is refused at construction`() {
        assertThrows(IllegalArgumentException::class.java) {
            FynoInAppConfig(
                workspaceId = "ws", integrationId = "int", userId = "u1",
                signature = "sig-value-long", endpoint = "https://inapp.fyno.io",
                origin = "   ",
            )
        }
    }

    @Test fun `origin is never blank - a blank one reproduces the undefined crash`() {
        val origin = transport().handshakeHeaders()["origin"]?.single()
        assertNotNull(origin)
        assertTrue(origin!!.isNotBlank())
    }
}
