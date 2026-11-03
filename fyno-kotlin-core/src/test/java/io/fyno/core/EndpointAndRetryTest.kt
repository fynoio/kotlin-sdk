package io.fyno.core

import io.fyno.core.utils.FynoUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointAndRetryTest {
    private fun url(event: String, base: String) =
        FynoUtils.buildEndpoint(base, event, "ws1", "u1", "u2", "live", "1.0", "com.app")

    @Test fun customBaseUrlAndNoStrayQuote() {
        val base = "https://fyno.corp.example/v2/"
        assertEquals("https://fyno.corp.example/v2/ws1/track/live/profile", url("create_profile", base))
        assertEquals("https://fyno.corp.example/v2/ws1/track/live/profile/u1/channel?appVersion=1.0&package=com.app", url("update_channel", base))
        assertEquals("https://fyno.corp.example/v2/ws1/track/live/profile/u1/merge/u2?appVersion=1.0&package=com.app", url("merge_profile", base))
        listOf("upsert_profile", "update_channel", "delete_channel").forEach { assertFalse(url(it, base).contains("\"")) }
    }

    @Test fun retryClassification() {
        listOf(408, 429, 500, 503).forEach { assertEquals(RequestHandler.Outcome.RETRY, RequestHandler.classify(it)) }
        listOf(400, 401, 404, 422).forEach { assertEquals(RequestHandler.Outcome.DROP, RequestHandler.classify(it)) }
        assertEquals(RequestHandler.Outcome.DONE, RequestHandler.classify(204))
    }

    @Test fun baseUrlMustBeHttps() {
        assertTrue(FynoCore.isValidBaseUrl("https://api.fyno.io/v2"))
        assertFalse(FynoCore.isValidBaseUrl("http://api.fyno.io/v2"))
        assertFalse(FynoCore.isValidBaseUrl("not a url"))
    }
}

class BackoffTest {
    @Test fun backoffGrowsAndIsCapped() {
        repeat(20) {
            assertTrue(RequestHandler.backoffMillis(0) in 500..1000)
            assertTrue(RequestHandler.backoffMillis(1) in 1000..2000)
            assertTrue(RequestHandler.backoffMillis(30) <= 30_000)
        }
    }
}
