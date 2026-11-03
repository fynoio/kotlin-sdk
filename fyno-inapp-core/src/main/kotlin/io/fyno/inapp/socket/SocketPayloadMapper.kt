package io.fyno.inapp.socket

import io.fyno.inapp.internal.FynoLog
import io.fyno.inapp.model.*
import kotlinx.serialization.json.*
import org.json.JSONArray
import org.json.JSONObject

/** Converts untyped socket JSON into typed models. No JSONObject escapes to public API. */
internal object SocketPayloadMapper {

    private val ID_KEYS = listOf(
        "_id", "msg_id", "id", "messageId", "message_id",
        "notification_id", "notificationId",
    )
    private val CONTENT_KEYS = listOf(
        "notification_content", "notificationContent", "content", "payload", "notification",
    )
    private val LIST_KEYS = listOf(
        "messages", "notifications", "data", "items", "results", "docs", "list", "records",
    )

    fun message(o: JSONObject): InAppMessage? {
        val id = ID_KEYS.firstNotNullOfOrNull { o.optStringOrNull(it) }
        if (id == null) {
            // Dropping silently here is how a whole page becomes "no messages".
            FynoLog.w(
                "message dropped: no id field",
                detail = "looked for ${ID_KEYS.joinToString("/")}; " +
                    "keys=${o.keys().asSequence().joinToString()}",
            )
            return null
        }
        val content = CONTENT_KEYS.firstNotNullOfOrNull { o.optJSONObject(it) }
        return InAppMessage(
            id = id,
            to = o.optStringOrNull("to"),
            isRead = o.optBoolean("isRead", false) || statuses(o).contains(MessageStatus.READ),
            status = statuses(o),
            notificationContent = content(content),
            createdAt = o.optLongOrNull("createdAt"),
            expireAt = o.optLongOrNull("expireAt"),
        )
    }

    fun messages(o: JSONObject): List<InAppMessage> {
        val arr = LIST_KEYS.firstNotNullOfOrNull { o.optJSONArray(it) }
            // Some servers reply with a bare array under a nested object.
            ?: LIST_KEYS.firstNotNullOfOrNull { k ->
                o.optJSONObject(k)?.let { nested ->
                    LIST_KEYS.firstNotNullOfOrNull { nested.optJSONArray(it) }
                }
            }
        if (arr == null) {
            FynoLog.w(
                "no message array in payload",
                detail = "looked for ${LIST_KEYS.joinToString("/")}; " +
                    "keys=${o.keys().asSequence().joinToString()}",
            )
            return emptyList()
        }
        val parsed = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::message) }
        if (parsed.size < arr.length()) {
            FynoLog.w("dropped ${arr.length() - parsed.size} of ${arr.length()} messages")
        }
        return parsed
    }

    fun totalCount(o: JSONObject): Int =
        o.optIntOrNull("totalCount") ?: o.optIntOrNull("total") ?: 0

    fun unreadCount(o: JSONObject): Int =
        o.optIntOrNull("unreadCount") ?: o.optIntOrNull("unread") ?: 0

    fun status(raw: String?): MessageStatus? = when (raw?.uppercase()) {
        "READ" -> MessageStatus.READ
        "DELETED" -> MessageStatus.DELETED
        "CLICKED" -> MessageStatus.CLICKED
        "OPENED" -> MessageStatus.OPENED
        "SEEN" -> MessageStatus.SEEN
        "DELIVERED" -> MessageStatus.DELIVERED
        else -> null
    }

    fun error(o: JSONObject, type: ErrorType, event: String? = null): InAppError = InAppError(
        type = type,
        message = o.optStringOrNull("message") ?: "Unknown server error",
        retryable = o.optBoolean("retryable", false),
        event = o.optStringOrNull("event") ?: event,
        code = o.optStringOrNull("code") ?: o.optStringOrNull("status"),
    )

    private fun statuses(o: JSONObject): List<MessageStatus> {
        val arr: JSONArray = o.optJSONArray("status") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            when (val v = arr.opt(i)) {
                is String -> status(v)
                is JSONObject -> status(v.optStringOrNull("status"))
                else -> null
            }
        }.distinct()
    }

    private fun content(o: JSONObject?): NotificationContent {
        if (o == null) return NotificationContent()
        val known = setOf("title", "body", "action_url", "actionUrl", "tag",
            "silent_message", "silentMessage", "notify_tag_update", "notifyTagUpdate",
            "attachments", "media", "buttons", "actions", "quick_replies", "quickReplies")
        val extras = buildJsonObject {
            o.keys().forEach { k -> if (k !in known) put(k, toJsonElement(o.opt(k))) }
        }
        return NotificationContent(
            title = o.optStringOrNull("title"),
            body = o.optStringOrNull("body"),
            actionUrl = o.optStringOrNull("action_url") ?: o.optStringOrNull("actionUrl"),
            tag = o.optStringOrNull("tag")?.takeUnless(::isPlaceholder),
            silentMessage = o.optBoolean("silent_message", false) || o.optBoolean("silentMessage", false),
            notifyTagUpdate = o.optBoolean("notify_tag_update", false) || o.optBoolean("notifyTagUpdate", false),
            attachments = attachments(o.optJSONArray("attachments") ?: o.optJSONArray("media")),
            buttons = buttons(o.optJSONArray("buttons") ?: o.optJSONArray("actions")),
            quickReplies = quickReplies(
                o.optJSONArray("quick_replies") ?: o.optJSONArray("quickReplies")
            ),
            additionalData = extras.takeIf { it.isNotEmpty() },
        )
    }

    /** Tolerant of both `["https://..."]` and `[{url, type, name}]` shapes. */
    private fun attachments(arr: JSONArray?): List<Attachment> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            when (val v = arr.opt(i)) {
                is String -> v.takeIf { it.isNotBlank() }
                    ?.let { Attachment(url = it, type = typeFromUrl(it)) }
                is JSONObject -> {
                    val url = v.optStringOrNull("url") ?: v.optStringOrNull("src")
                        ?: v.optStringOrNull("link")
                    url?.let {
                        Attachment(
                            url = it,
                            type = attachmentType(v.optStringOrNull("type")) ?: typeFromUrl(it),
                            name = v.optStringOrNull("name") ?: v.optStringOrNull("filename"),
                            mimeType = v.optStringOrNull("mime_type") ?: v.optStringOrNull("mimeType"),
                        )
                    }
                }
                else -> null
            }
        }
    }

    private fun attachmentType(raw: String?): AttachmentType? = when {
        raw == null -> null
        raw.startsWith("image", true) -> AttachmentType.IMAGE
        raw.startsWith("video", true) -> AttachmentType.VIDEO
        raw.startsWith("audio", true) -> AttachmentType.AUDIO
        raw.equals("file", true) || raw.startsWith("application", true) -> AttachmentType.FILE
        else -> null
    }

    private fun typeFromUrl(url: String): AttachmentType {
        val path = url.substringBefore('?').lowercase()
        return when {
            listOf(".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp").any(path::endsWith) ->
                AttachmentType.IMAGE
            listOf(".mp4", ".mov", ".webm", ".mkv").any(path::endsWith) -> AttachmentType.VIDEO
            listOf(".mp3", ".wav", ".ogg", ".m4a").any(path::endsWith) -> AttachmentType.AUDIO
            listOf(".pdf", ".doc", ".docx", ".xls", ".xlsx", ".zip").any(path::endsWith) ->
                AttachmentType.FILE
            else -> AttachmentType.OTHER
        }
    }

    private fun buttons(arr: JSONArray?): List<MessageButton> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val label = o.optStringOrNull("label") ?: o.optStringOrNull("title")
                ?: o.optStringOrNull("text") ?: return@mapNotNull null
            MessageButton(
                label = label,
                actionUrl = o.optStringOrNull("action_url") ?: o.optStringOrNull("actionUrl")
                    ?: o.optStringOrNull("url"),
                id = o.optStringOrNull("id") ?: o.optStringOrNull("key"),
            )
        }
    }

    private fun quickReplies(arr: JSONArray?): List<QuickReply> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            when (val v = arr.opt(i)) {
                is String -> v.takeIf { it.isNotBlank() }?.let { QuickReply(label = it) }
                is JSONObject -> {
                    val label = v.optStringOrNull("label") ?: v.optStringOrNull("title")
                        ?: v.optStringOrNull("text")
                    label?.let {
                        QuickReply(
                            label = it,
                            payload = v.optStringOrNull("payload") ?: v.optStringOrNull("value"),
                            id = v.optStringOrNull("id") ?: v.optStringOrNull("key"),
                        )
                    }
                }
                else -> null
            }
        }
    }

    private fun toJsonElement(v: Any?): JsonElement = when (v) {
        null, JSONObject.NULL -> JsonNull
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is String -> JsonPrimitive(v)
        is JSONObject -> buildJsonObject { v.keys().forEach { put(it, toJsonElement(v.opt(it))) } }
        is JSONArray -> buildJsonArray { (0 until v.length()).forEach { add(toJsonElement(v.opt(it))) } }
        else -> JsonPrimitive(v.toString())
    }

    /** JS clients serialise missing values as these; they are not real tags. */
    private fun isPlaceholder(v: String): Boolean =
        v.equals("undefined", ignoreCase = true) || v.equals("null", ignoreCase = true)

    private fun JSONObject.optStringOrNull(k: String): String? =
        if (isNull(k)) null else optString(k, "").takeIf { it.isNotEmpty() }
    private fun JSONObject.optIntOrNull(k: String): Int? = if (has(k) && !isNull(k)) optInt(k) else null
    private fun JSONObject.optLongOrNull(k: String): Long? = if (has(k) && !isNull(k)) optLong(k) else null
}
