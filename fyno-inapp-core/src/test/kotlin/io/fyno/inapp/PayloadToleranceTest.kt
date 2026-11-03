package io.fyno.inapp

import io.fyno.inapp.socket.SocketPayloadMapper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** A page that parses to zero messages is indistinguishable from an empty inbox. */
class PayloadToleranceTest {

    private fun msg(idKey: String, id: String) = JSONObject()
        .put(idKey, id)
        .put("notification_content", JSONObject().put("title", "T"))

    @Test fun `message arrays are found under any common key`() {
        listOf("messages", "notifications", "data", "items", "results", "docs", "list", "records")
            .forEach { key ->
                val o = JSONObject().put(key, JSONArray().put(msg("_id", "m1")))
                assertEquals("array key '$key' not handled", 1, SocketPayloadMapper.messages(o).size)
            }
    }

    @Test fun `message ids are found under any common key`() {
        listOf("_id", "msg_id", "id", "messageId", "message_id", "notification_id", "notificationId")
            .forEach { key ->
                assertEquals("id key '$key' not handled", "m1",
                    SocketPayloadMapper.message(msg(key, "m1"))?.id)
            }
    }

    @Test fun `content is found under any common key`() {
        listOf("notification_content", "notificationContent", "content", "payload", "notification")
            .forEach { key ->
                val o = JSONObject().put("_id", "m1")
                    .put(key, JSONObject().put("title", "Hello"))
                assertEquals("content key '$key' not handled", "Hello",
                    SocketPayloadMapper.message(o)?.notificationContent?.title)
            }
    }

    @Test fun `a nested message array is still found`() {
        val o = JSONObject().put("data",
            JSONObject().put("messages", JSONArray().put(msg("_id", "m1"))))
        assertEquals(1, SocketPayloadMapper.messages(o).size)
    }

    @Test fun `a message with no recognisable id is dropped, not crashed on`() {
        val o = JSONObject().put("messages", JSONArray()
            .put(JSONObject().put("weirdKey", "x"))
            .put(msg("_id", "m1")))
        assertEquals(1, SocketPayloadMapper.messages(o).size)
    }

    @Test fun `an unrecognised payload yields an empty list rather than throwing`() {
        assertTrue(SocketPayloadMapper.messages(JSONObject().put("foo", "bar")).isEmpty())
    }
}
