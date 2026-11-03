package io.fyno.inapp.store

import io.fyno.inapp.model.*

sealed interface InAppAction {
    data class ConnectionChanged(val state: ConnectionState) : InAppAction
    data class CacheLoaded(val messages: List<InAppMessage>, val unreadCount: Int) : InAppAction
    data class MessageReceived(val message: InAppMessage) : InAppAction
    data class PageLoaded(
        val messages: List<InAppMessage>,
        val page: Int,
        val totalCount: Int,
        val unreadCount: Int,
        val append: Boolean,
        val pageSize: Int = 20,
        /**
         * True when this page answers a `get:messages` the SDK sent. An
         * unsolicited server broadcast must never replace the list - that is how
         * `markAll:read` responding with unread-list semantics emptied the UI.
         */
        val solicited: Boolean = true,
    ) : InAppAction
    data class StatusUpdated(val messageId: String, val status: MessageStatus) : InAppAction
    data object AllRead : InAppAction
    data object AllDeleted : InAppAction
    data class LastSeenUpdated(val hasUnseen: Boolean) : InAppAction
    /** Server-side tag selection; triggers a page-1 refetch for that tag. */
    data class TagFilterChanged(val tag: String?) : InAppAction
    /** Local read-state filter; never refetches. */
    data class ReadFilterChanged(val readFilter: ReadFilter) : InAppAction
    data class LoadingChanged(val isLoading: Boolean) : InAppAction
    /** A next-page request left the client; blocks duplicate in-flight requests. */
    data object LoadingMoreStarted : InAppAction
    data class ErrorOccurred(val error: InAppError?) : InAppAction
    data object Cleared : InAppAction
}
