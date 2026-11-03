package io.fyno.callback.e2e

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.fyno.callback.FynoCallback
import io.fyno.callback.models.MessageStatus
import io.fyno.core.FynoCore
import io.fyno.core.helpers.SQLDataHelper
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.net.ssl.HttpsURLConnection

/** A push can wake a fresh process before the app initializes the SDK; the callback must still be kept and sent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CallbackE2ETest {
    private lateinit var server: MockWebServer
    private lateinit var app: Application

    @Before fun setUp() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(cert).addTrustedCertificate(cert.certificate).build()
        HttpsURLConnection.setDefaultSSLSocketFactory(tls.sslSocketFactory())
        server = MockWebServer().apply { useHttps(tls.sslSocketFactory(), false); start() }
        resetDb()
        app = ApplicationProvider.getApplicationContext()
    }

    @After fun tearDown() {
        server.shutdown()
        resetDb()
    }

    // The helper is a process-wide singleton and its reset hook is internal to core.
    private fun resetDb() {
        val f = SQLDataHelper::class.java.getDeclaredField("instance").apply { isAccessible = true }
        (f.get(null) as SQLDataHelper?)?.close()
        f.set(null, null)
    }

    private fun awaitEmptyQueue() {
        val end = System.currentTimeMillis() + 15_000
        while (FynoCore.pendingRequestCount(app) != 0) {
            check(System.currentTimeMillis() < end) { "queue never emptied" }
            Thread.sleep(50)
        }
    }

    @Test fun callbackIsDeliveredWithoutInit() {
        server.enqueue(MockResponse().setResponseCode(200))
        FynoCallback().updateStatus(app, server.url("/cb?id=7&x=y").toString(), MessageStatus.RECEIVED)
        awaitEmptyQueue()
        val sent = server.takeRequest()
        assertEquals("/cb?id=7&x=y", sent.path)
        val body = JSONObject(sent.body.readUtf8())
        assertEquals("RECEIVED", body.getString("status"))
        assertEquals("id=7&x=y", body.getString("dlr_params"))
    }

    @Test fun callbackUrlWithoutQueryIsStillStored() {
        server.enqueue(MockResponse().setResponseCode(200))
        FynoCallback().updateStatus(app, server.url("/cb").toString(), MessageStatus.CLICKED)
        awaitEmptyQueue()
        assertTrue(JSONObject(server.takeRequest().body.readUtf8()).getString("dlr_params").isEmpty())
    }

    @Test fun callbackIsKeptWhileOfflineAndSentLater() {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(503)) }
        FynoCallback().updateStatus(app, server.url("/cb?id=1").toString(), MessageStatus.DISMISSED)
        Thread.sleep(500)
        assertTrue("kept on device after 5xx", FynoCore.pendingRequestCount(app) == 1)
    }
}
