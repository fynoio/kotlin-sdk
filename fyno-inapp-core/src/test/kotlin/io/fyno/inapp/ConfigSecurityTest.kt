package io.fyno.inapp

import io.fyno.inapp.core.FynoInAppConfig
import org.junit.Assert.*
import org.junit.Test

class ConfigSecurityTest {

    private fun config(endpoint: String = "https://inapp.fyno.io") = FynoInAppConfig(
        workspaceId = "ws", integrationId = "int", userId = "u1",
        signature = "super-secret-hmac", endpoint = endpoint,
    )

    @Test fun `toString redacts the signature`() {
        val s = config().toString()
        assertFalse("signature leaked via toString", s.contains("super-secret-hmac"))
        assertTrue(s.contains("REDACTED"))
    }

    @Test fun `cleartext endpoints are refused`() {
        assertThrows(IllegalArgumentException::class.java) { config("http://inapp.fyno.io") }
        assertThrows(IllegalArgumentException::class.java) { config("ws://inapp.fyno.io") }
    }

    @Test fun `tls endpoints are accepted`() {
        assertEquals("https://inapp.fyno.io", config().endpoint)
        assertEquals("wss://inapp.fyno.io", config("wss://inapp.fyno.io").endpoint)
    }

    @Test fun `blank required fields are refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            FynoInAppConfig("", "int", "u", "sig", "https://x.io")
        }
        assertThrows(IllegalArgumentException::class.java) {
            FynoInAppConfig("ws", "int", "u", "", "https://x.io")
        }
    }
}
