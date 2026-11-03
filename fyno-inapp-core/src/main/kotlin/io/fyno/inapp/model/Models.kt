package io.fyno.inapp.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class Attachment(
    val url: String,
    val type: AttachmentType = AttachmentType.OTHER,
    val name: String? = null,
    val mimeType: String? = null,
)

enum class AttachmentType { IMAGE, VIDEO, AUDIO, FILE, OTHER }

/** A tappable button rendered under the notification body. */
@Serializable
data class MessageButton(
    val label: String,
    val actionUrl: String? = null,
    val id: String? = null,
)

/** A quick-reply chip. Selecting one is reported back to the host app. */
@Serializable
data class QuickReply(
    val label: String,
    val payload: String? = null,
    val id: String? = null,
)

@Serializable
data class NotificationContent(
    val title: String? = null,
    val body: String? = null,
    val actionUrl: String? = null,
    val tag: String? = null,
    val silentMessage: Boolean = false,
    val notifyTagUpdate: Boolean = false,
    val attachments: List<Attachment> = emptyList(),
    val buttons: List<MessageButton> = emptyList(),
    val quickReplies: List<QuickReply> = emptyList(),
    val additionalData: JsonObject? = null,
) {
    /**
     * [tag] with blanks and the literal strings "undefined"/"null" removed.
     * Use this for display and filtering so a placeholder never becomes a tab.
     */
    val normalizedTag: String?
        get() = tag?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.takeUnless { it.equals("undefined", true) || it.equals("null", true) }
}

enum class MessageStatus { DELIVERED, READ, CLICKED, OPENED, SEEN, DELETED }

@Serializable
data class InAppMessage(
    val id: String,
    val to: String? = null,
    val isRead: Boolean = false,
    val status: List<MessageStatus> = emptyList(),
    val notificationContent: NotificationContent = NotificationContent(),
    val createdAt: Long? = null,
    val expireAt: Long? = null,
)

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    data object Connected : ConnectionState
    data class Reconnecting(val attempt: Int) : ConnectionState
    data class Failed(val reason: String) : ConnectionState
}

/**
 * Read-state filter. Applied **locally** to loaded messages - the server's
 * `filter` argument carries a tag, not a read state.
 */
enum class ReadFilter { All, Unread }

@Serializable
data class PaginationState(
    val page: Int = 1,
    val hasMore: Boolean = true,
    val isLoadingMore: Boolean = false,
)

enum class ErrorType { AUTH, NETWORK, SERVER, PROTOCOL, PERSISTENCE }

data class InAppError(
    val type: ErrorType,
    val message: String,
    val retryable: Boolean = false,
    /** Socket event that failed, when the failure is tied to one. */
    val event: String? = null,
    /** Server-supplied error code, when present. */
    val code: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
) {
    /** Single-line summary for display: `NETWORK on get:messages: timeout (retryable)`. */
    fun describe(): String = buildString {
        append(type.name)
        event?.let { append(" on ").append(it) }
        code?.let { append(" [").append(it).append("]") }
        append(": ").append(message)
        if (retryable) append(" (retryable)")
    }
}

sealed interface InAppEvent {
    data class MessageReceived(val message: InAppMessage) : InAppEvent
    data class MessageStatusChanged(val messageId: String, val status: MessageStatus) : InAppEvent
    data class Error(val error: InAppError) : InAppEvent
}

data class InAppState(
    val connection: ConnectionState = ConnectionState.Disconnected,
    val messages: List<InAppMessage> = emptyList(),
    val unreadCount: Int = 0,
    val totalCount: Int = 0,
    /** Server-side filter: the selected tag, or null for every tag. */
    val tagFilter: String? = null,
    /** Client-side filter over loaded messages. */
    val readFilter: ReadFilter = ReadFilter.All,
    val pagination: PaginationState = PaginationState(),
    val hasUnseenNotifications: Boolean = false,
    val isLoading: Boolean = false,
    val isFromCache: Boolean = false,

    val error: InAppError? = null,
) {
    val unreadMessages: List<InAppMessage> get() = messages.filterNot { it.isRead }

    /** Distinct tags across loaded messages, for building filter tabs. */
    val availableTags: List<String>
        get() = messages.mapNotNull { it.notificationContent.normalizedTag }
            .distinct().sorted()

    /**
     * What the UI should render: loaded messages with [readFilter] applied.
     *
     * [tagFilter] is applied by the server, and re-applied here so that messages
     * from a previous tag do not flash while the new page is in flight.
     */
    val visibleMessages: List<InAppMessage>
        get() = messages
            .filter { tagFilter == null || it.notificationContent.normalizedTag == tagFilter }
            .filter { readFilter == ReadFilter.All || !it.isRead }
}
