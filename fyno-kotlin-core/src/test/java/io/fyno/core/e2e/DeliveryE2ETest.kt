package io.fyno.core.e2e

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.fyno.core.FynoCore
import io.fyno.core.FynoCoreTestSupport
import io.fyno.core.FynoUser
import io.fyno.core.RequestHandler
import io.fyno.core.helpers.SQLDataHelper
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.HttpsURLConnection

/** Runs the real SDK (queue, SQLite, HTTP) against a local HTTPS server standing in for Fyno. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DeliveryE2ETest {
    private lateinit var server: MockWebServer
    private lateinit var app: Application
    private val seen = CopyOnWriteArrayList<RecordedRequest>()
    @Volatile private var statusFor: (RecordedRequest) -> Int = { 200 }

    @Before fun setUp() {
        FynoCoreTestSupport.allowPatch()
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(cert).addTrustedCertificate(cert.certificate).build()
        HttpsURLConnection.setDefaultSSLSocketFactory(tls.sslSocketFactory())
        server = MockWebServer().apply {
            useHttps(tls.sslSocketFactory(), false)
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    seen += request
                    if (request.path!!.endsWith("/token")) return MockResponse().setBody("""{"token":"jwt-1"}""")
                    return MockResponse().setResponseCode(statusFor(request)).setBody("{}")
                }
            }
            start()
        }
        SQLDataHelper.resetForTests()
        app = ApplicationProvider.getApplicationContext()
        FynoCoreTestSupport.setBaseUrlMeta(app, server.url("/v1").toString())
    }

    @After fun tearDown() {
        server.shutdown()
        SQLDataHelper.resetForTests()
    }

    private fun pending() = FynoCore.pendingRequestCount(app)
    private fun api() = seen.filter { !it.path!!.endsWith("/token") }
    private fun await(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for: $what" }
            Thread.sleep(50)
        }
    }

    @Test fun initializeCreatesAnonymousProfileAndDeliversIt() {
        FynoCore.initialize(app, "ws1", "int1")
        await("queue empty") { pending() == 0 && api().isNotEmpty() }
        val create = api().single()
        assertEquals("POST", create.method)
        assertTrue(create.path!!.startsWith("/v1/ws1/track/live/profile"))
        assertTrue(create.body.readUtf8().contains("\"distinct_id\":\"fytp:"))
        assertEquals("int1", create.getHeader("integration"))
        assertEquals("jwt-1", create.getHeader("verify_token"))
        assertTrue(FynoUser.getIdentity().startsWith("fytp:"))
    }

    @Test fun identifyAfterInitMergesTheAnonymousProfile() {
        FynoCore.initialize(app, "ws1", "int1")
        val anon = FynoUser.getIdentity()
        FynoCore.identify("user-42", "Asha")
        await("both delivered") { pending() == 0 && api().size >= 2 }
        val merge = api()[1]
        assertEquals("PATCH", merge.method)
        assertTrue(merge.path!!.contains("/profile/$anon/merge/user-42"))
        assertEquals("user-42", FynoUser.getIdentity())
    }

    @Test fun requestsSurviveAnOutageAndAreSentInOrderOnceBack() = runBlocking {
        statusFor = { 503 }
        FynoCore.initialize(app, "ws1", "int1")
        FynoCore.identify("user-42")
        await("first attempts") { api().isNotEmpty() }
        assertTrue("drain reports work left", !RequestHandler.drain(app))
        assertTrue("rows are still on the device", pending() >= 2)

        statusFor = { 200 }
        seen.clear()
        assertTrue(RequestHandler.drain(app))
        assertEquals(0, pending())
        assertEquals(listOf("POST", "PATCH"), api().map { it.method })
    }

    @Test fun retriesRateLimitingThenSucceeds() = runBlocking {
        var calls = 0
        statusFor = { if (calls++ == 0) 429 else 200 }
        FynoCore.initialize(app, "ws1", "int1")
        assertTrue(RequestHandler.drain(app))
        assertEquals(0, pending())
        assertTrue("sent more than once", api().size >= 2)
    }

    @Test fun dropsRequestsTheServerRejectsPermanently() = runBlocking {
        statusFor = { 400 }
        FynoCore.initialize(app, "ws1", "int1")
        assertTrue(RequestHandler.drain(app))
        assertEquals(0, pending())
        assertEquals("a 400 is not retried", 1, api().size)
    }

    @Test fun authHeadersGoOnlyToTheConfiguredHost() {
        FynoCore.initialize(app, "ws1", "int1")
        await("init delivered") { pending() == 0 && api().isNotEmpty() }
        seen.clear()
        // Same server, but a different host name than the configured base URL (localhost).
        val foreign = "https://127.0.0.1:${server.port}/cb?x=1"
        RequestHandler.enqueue(foreign, org.json.JSONObject(), "POST", app, callback = true)
        await("callback delivered") { pending() == 0 && seen.isNotEmpty() }
        val cb = seen.single()
        assertNull(cb.getHeader("verify_token"))
        assertNull(cb.getHeader("integration"))
    }

    @Test fun plainHttpBaseUrlIsRejected() {
        FynoCoreTestSupport.setBaseUrlMeta(app, "http://fyno.corp.example/v1")
        val failed = runCatching { FynoCore.initialize(app, "ws1", "int1") }.exceptionOrNull()
        assertTrue(failed is IllegalArgumentException)
    }

    @Test fun expiredTokenIsRefreshedAndTheRequestResent() {
        var first = true
        statusFor = { if (first) { first = false; 401 } else 200 }
        FynoCore.initialize(app, "ws1", "int1")
        await("delivered after refresh") { pending() == 0 && api().size >= 2 }
        assertEquals(listOf("POST", "POST"), api().map { it.method })
        assertTrue(seen.count { it.path!!.endsWith("/token") } >= 2)
    }

    @Test fun persistent401KeepsTheRequestOnTheDevice() = runBlocking {
        statusFor = { 401 }
        FynoCore.initialize(app, "ws1", "int1")
        await("attempted") { api().isNotEmpty() }
        assertTrue(!RequestHandler.drain(app))
        assertTrue("auth failures must not delete data", pending() >= 1)
    }
}
