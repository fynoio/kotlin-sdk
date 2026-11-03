package io.fyno.inapp

import io.fyno.inapp.internal.FynoLog
import io.fyno.inapp.internal.Redactor
import io.fyno.inapp.model.*
import io.fyno.inapp.socket.SocketPayloadMapper
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class DiagnosticsTest {

    @After fun tearDown() {
        Redactor.clear()
        FynoLog.clear()
        FynoLog.diagnosticsEnabled = false
    }

    // ---- ring buffer ----

    @Test fun `buffer records newest first and is capped`() {
        FynoLog.diagnosticsEnabled = true
        repeat(100) { FynoLog.w("entry $it", event = "e$it") }
        val entries = FynoLog.diagnostics.value
        assertEquals("buffer must stay bounded", 64, entries.size)
        assertEquals("newest entry must be first", "entry 99", entries.first().message)
        assertEquals("entry 36", entries.last().message)
    }

    @Test fun `nothing is retained while diagnostics are disabled`() {
        FynoLog.diagnosticsEnabled = false
        repeat(5) { FynoLog.w("should not be retained") }
        assertTrue(FynoLog.diagnostics.value.isEmpty())
    }

    @Test fun `levels are recorded distinctly`() {
        FynoLog.diagnosticsEnabled = true
        FynoLog.d("d"); FynoLog.i("i"); FynoLog.w("w"); FynoLog.e("e")
        val levels = FynoLog.diagnostics.value.map { it.level }.toSet()
        assertEquals(
            setOf(DiagnosticLevel.DEBUG, DiagnosticLevel.INFO,
                  DiagnosticLevel.WARN, DiagnosticLevel.ERROR),
            levels,
        )
    }

    @Test fun `buffered entries are redacted, not just logcat output`() {
        val sig = "hmac-9f3c1d55-super-secret"
        Redactor.register(sig)
        FynoLog.diagnosticsEnabled = true
        FynoLog.e("connection refused", detail = "invalid signature $sig")
        val entry = FynoLog.diagnostics.value.first()
        assertFalse(entry.detail!!.contains(sig))
        assertFalse(entry.format().contains(sig))
    }

    @Test fun `clear empties the buffer`() {
        FynoLog.diagnosticsEnabled = true
        FynoLog.w("something")
        assertTrue(FynoLog.diagnostics.value.isNotEmpty())
        FynoLog.clear()
        assertTrue(FynoLog.diagnostics.value.isEmpty())
    }

    // ---- redaction: the reason "add logs" is risky in the first place ----

    @Test fun `signature is stripped from anything logged`() {
        val sig = "hmac-9f3c1d55-super-secret"
        Redactor.register(sig)
        // Mirrors a 401 body echoing the rejected header back to the client.
        val serverReason = """{"message":"invalid x-fyno-signature: $sig"}"""
        val redacted = Redactor.redact(serverReason)!!
        assertFalse("signature leaked into a diagnostic", redacted.contains(sig))
        assertTrue(redacted.contains("REDACTED"))
    }

    @Test fun `redactor ignores short values that would mangle unrelated text`() {
        Redactor.register("abc")
        assertEquals("abc appears here", Redactor.redact("abc appears here"))
    }

    @Test fun `redactor is a no-op when nothing is registered`() {
        assertEquals("plain text", Redactor.redact("plain text"))
        assertNull(Redactor.redact(null))
    }

    // ---- error描述 / context ----

    @Test fun `describe names the type, event, code and retryability`() {
        val e = InAppError(
            type = ErrorType.SERVER, message = "Temporary service unavailable, please retry",
            retryable = true, event = "get:messages", code = "503",
        )
        val d = e.describe()
        assertTrue(d.contains("SERVER"))
        assertTrue(d.contains("get:messages"))
        assertTrue(d.contains("503"))
        assertTrue(d.contains("retryable"))
    }

    @Test fun `server error payload keeps its event and retryable flag`() {
        val payload = JSONObject()
            .put("message", "Temporary service unavailable, please retry")
            .put("retryable", true)
            .put("code", "E_TIMEOUT")
        val err = SocketPayloadMapper.error(payload, ErrorType.SERVER, "messages:error")
        assertEquals("messages:error", err.event)
        assertEquals("E_TIMEOUT", err.code)
        assertTrue(err.retryable)
    }

    @Test fun `missing message falls back rather than showing an empty banner`() {
        val err = SocketPayloadMapper.error(JSONObject(), ErrorType.SERVER, "messages:error")
        assertEquals("Unknown server error", err.message)
        assertFalse(err.retryable)
    }

    // ---- diagnostic entry formatting ----

    @Test fun `entry format includes time, level and event`() {
        val e = DiagnosticEntry(
            timestamp = 0L, level = DiagnosticLevel.ERROR,
            message = "emit dropped: socket not connected", event = "message:read",
        )
        val f = e.format()
        assertTrue(f.contains("E"))
        assertTrue(f.contains("[message:read]"))
        assertTrue(f.contains("emit dropped"))
    }

    @Test fun `entry detail is appended when present`() {
        val e = DiagnosticEntry(0L, DiagnosticLevel.WARN, "socket disconnected",
            event = "disconnect", detail = "ping timeout")
        assertTrue(e.format().contains("ping timeout"))
    }
}
