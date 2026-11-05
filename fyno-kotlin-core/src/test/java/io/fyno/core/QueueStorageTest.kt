package io.fyno.core

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.fyno.core.helpers.SQLDataHelper
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class QueueStorageTest {
    private lateinit var db: SQLDataHelper
    private val req = SQLDataHelper.REQ_TABLE_NAME

    @Before fun setUp() {
        SQLDataHelper.resetForTests()
        db = SQLDataHelper.get(ApplicationProvider.getApplicationContext<Application>())
    }

    @After fun tearDown() = SQLDataHelper.resetForTests()

    private fun add(url: String) = db.insertRequest(RequestHandler.Request(url, JSONObject().put("k", url), "POST"), req)

    @Test fun rowsComeBackOldestFirstWithTheirBody() {
        add("https://h/1"); add("https://h/2")
        val (_, first) = db.nextRequest(req)!!
        assertEquals("https://h/1", first.url)
        assertEquals("https://h/1", first.postData!!.getString("k"))
    }

    @Test fun processingRowsAreSkippedUntilRecovered() {
        add("https://h/1")
        val (id, _) = db.nextRequest(req)!!
        db.updateStatusAndLastProcessedTime(id, req, "processing")
        assertNull(db.nextRequest(req))
        db.recoverStuck(req)
        assertEquals(id, db.nextRequest(req)!!.first)
    }

    @Test fun pendingCountCoversBothQueuesAndDropsOnDelete() {
        add("https://h/1")
        db.insertRequest(RequestHandler.Request("https://cb/1", null), SQLDataHelper.CB_TABLE_NAME)
        assertEquals(2, db.pendingCount())
        db.deleteRequestByID(db.nextRequest(req)!!.first, req)
        assertEquals(1, db.pendingCount())
    }

    @Test fun upgradeKeepsQueuedRows() {
        add("https://h/1")
        db.onUpgrade(db.writableDatabase, 1, 2)
        assertEquals(1, db.pendingCount())
    }

    @Test fun configRoundTripAndBaseUrlDefault() {
        FynoCoreTestSupport.attach(ApplicationProvider.getApplicationContext())
        assertEquals("https://api.fyno.io/v1", FynoUser.getBaseUrl())
        FynoUser.setBaseUrl("https://fyno.corp.example/v1")
        assertEquals("https://fyno.corp.example/v1", FynoUser.getBaseUrl())
    }
}
