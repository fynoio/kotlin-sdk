package io.fyno.inapp

import io.fyno.inapp.model.*
import io.fyno.inapp.socket.SocketPayloadMapper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RichContentTest {

    private fun content(build: JSONObject.() -> Unit): NotificationContent {
        val c = JSONObject().apply(build)
        val msg = JSONObject().put("_id", "m1").put("notification_content", c)
        return SocketPayloadMapper.message(msg)!!.notificationContent
    }

    // ---- attachments ----

    @Test fun `attachments parse from objects and infer type from url`() {
        val c = content {
            put("attachments", JSONArray()
                .put(JSONObject().put("url", "https://x/a.png").put("name", "shot"))
                .put(JSONObject().put("url", "https://x/clip.mp4"))
                .put(JSONObject().put("url", "https://x/doc.pdf")))
        }
        assertEquals(3, c.attachments.size)
        assertEquals(AttachmentType.IMAGE, c.attachments[0].type)
        assertEquals("shot", c.attachments[0].name)
        assertEquals(AttachmentType.VIDEO, c.attachments[1].type)
        assertEquals(AttachmentType.FILE, c.attachments[2].type)
    }

    @Test fun `attachments accept a bare url array`() {
        val c = content { put("attachments", JSONArray().put("https://x/a.jpeg")) }
        assertEquals(AttachmentType.IMAGE, c.attachments.single().type)
    }

    @Test fun `explicit mime type wins over the url extension`() {
        val c = content {
            put("attachments", JSONArray().put(
                JSONObject().put("url", "https://x/file").put("type", "image/png")))
        }
        assertEquals(AttachmentType.IMAGE, c.attachments.single().type)
    }

    @Test fun `media key is accepted as an alias`() {
        val c = content { put("media", JSONArray().put("https://x/a.png")) }
        assertEquals(1, c.attachments.size)
    }

    @Test fun `attachments without a url are dropped rather than rendered blank`() {
        val c = content {
            put("attachments", JSONArray()
                .put(JSONObject().put("name", "no url here"))
                .put(JSONObject().put("url", "https://x/a.png")))
        }
        assertEquals(1, c.attachments.size)
    }

    // ---- buttons ----

    @Test fun `buttons parse label and action url across key spellings`() {
        val c = content {
            put("buttons", JSONArray()
                .put(JSONObject().put("label", "Pay").put("action_url", "app://pay"))
                .put(JSONObject().put("title", "View").put("url", "app://view")))
        }
        assertEquals(listOf("Pay", "View"), c.buttons.map { it.label })
        assertEquals("app://pay", c.buttons[0].actionUrl)
        assertEquals("app://view", c.buttons[1].actionUrl)
    }

    @Test fun `buttons without a label are dropped`() {
        val c = content {
            put("actions", JSONArray()
                .put(JSONObject().put("url", "app://x"))
                .put(JSONObject().put("label", "Ok")))
        }
        assertEquals(1, c.buttons.size)
    }

    // ---- quick replies ----

    @Test fun `quick replies parse from strings and objects`() {
        val c = content {
            put("quick_replies", JSONArray()
                .put("Yes")
                .put(JSONObject().put("label", "No").put("payload", "decline")))
        }
        assertEquals(listOf("Yes", "No"), c.quickReplies.map { it.label })
        assertEquals("decline", c.quickReplies[1].payload)
    }

    @Test fun `rich content is absent when the template omits it`() {
        val c = content { put("title", "plain") }
        assertTrue(c.attachments.isEmpty())
        assertTrue(c.buttons.isEmpty())
        assertTrue(c.quickReplies.isEmpty())
    }

    @Test fun `rich content keys are not duplicated into additionalData`() {
        val c = content {
            put("title", "t")
            put("buttons", JSONArray().put(JSONObject().put("label", "Ok")))
            put("customField", "keep-me")
        }
        assertEquals("keep-me", c.additionalData?.get("customField")?.toString()?.trim('"'))
        assertNull(c.additionalData?.get("buttons"))
    }

    // ---- tag filtering ----

    private fun tagged(id: String, tag: String?, read: Boolean = false) = InAppMessage(
        id = id, isRead = read,
        notificationContent = NotificationContent(title = id, tag = tag),
    )

    @Test fun `availableTags lists distinct sorted tags`() {
        val s = InAppState(messages = listOf(
            tagged("a", "payments"), tagged("b", "offers"),
            tagged("c", "payments"), tagged("d", null),
        ))
        assertEquals(listOf("offers", "payments"), s.availableTags)
    }

    @Test fun `visible messages apply the selected tag`() {
        val s = InAppState(
            messages = listOf(tagged("a", "payments"), tagged("b", "offers")),
            tagFilter = "payments",
        )
        assertEquals(listOf("a"), s.visibleMessages.map { it.id })
    }

    @Test fun `unread filter hides read messages`() {
        val s = InAppState(
            messages = listOf(tagged("a", null, read = true), tagged("b", null)),
            readFilter = ReadFilter.Unread,
        )
        assertEquals(listOf("b"), s.visibleMessages.map { it.id })
    }

    @Test fun `tag and unread combine`() {
        val s = InAppState(
            messages = listOf(
                tagged("a", "payments", read = true),
                tagged("b", "payments"),
                tagged("c", "offers"),
            ),
            tagFilter = "payments",
            readFilter = ReadFilter.Unread,
        )
        assertEquals("All/Unread must apply within the selected tag",
            listOf("b"), s.visibleMessages.map { it.id })
    }

    @Test fun `no filters shows everything`() {
        val s = InAppState(messages = listOf(tagged("a", "x"), tagged("b", null)))
        assertEquals(2, s.visibleMessages.size)
    }

    @Test fun `switching read filter never empties the list`() {
        var s = InAppState(messages = listOf(
            tagged("a", null, read = true), tagged("b", null),
        ))
        s = io.fyno.inapp.store.InAppReducer.reduce(
            s, io.fyno.inapp.store.InAppAction.ReadFilterChanged(ReadFilter.Unread),
        )
        assertEquals(2, s.messages.size)
        assertEquals(listOf("b"), s.visibleMessages.map { it.id })
        assertFalse("no server round trip means nothing can blank it", s.isLoading)
    }

    // ---- placeholder tags ----

    @Test fun `an undefined tag is treated as no tag`() {
        listOf("undefined", "UNDEFINED", "null", "  ", "").forEach { raw ->
            val c = content { put("title", "t"); put("tag", raw) }
            assertNull("tag '$raw' must not become a real tag", c.normalizedTag)
        }
    }

    @Test fun `placeholder tags never appear as filter options`() {
        val s = InAppState(messages = listOf(
            tagged("a", "undefined"), tagged("b", "payments"),
            tagged("c", "null"), tagged("d", "  "),
        ))
        assertEquals(listOf("payments"), s.availableTags)
    }

    @Test fun `a real tag is preserved and trimmed`() {
        val c = content { put("tag", "  payments  ") }
        assertEquals("payments", c.normalizedTag)
    }
}
