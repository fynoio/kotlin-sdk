package io.fyno.inapp.socket

internal object Inbound {
    const val CONNECTION_SUCCESS = "connectionSuccess"
    const val MESSAGE = "message"
    const val MESSAGES_STATE = "messages:state"
    const val MESSAGES_STATE_REF = "messages:state-ref"
    const val STATUS_UPDATED = "statusUpdated"
    const val LAST_SEEN_UPDATED = "lastSeenUpdated"
    const val MESSAGES_ERROR = "messages:error"
    const val STATUS_UPDATE_ERROR = "statusUpdate:error"
}

internal object Outbound {
    const val GET_MESSAGES = "get:messages"
    const val GET_MESSAGES_REF = "get:messages-ref"
    const val MESSAGE_READ = "message:read"
    const val MESSAGE_CLICKED = "message:clicked"
    const val MESSAGE_OPENED = "message:opened"
    const val MESSAGE_SEEN = "message:seen"
    const val MESSAGE_DELETED = "message:deleted"
    const val MARK_ALL_READ = "markAll:read"
    const val MARK_ALL_DELETE = "markAll:delete"
    const val UPDATE_LAST_SEEN = "updateLastSeen"
}
