package io.fyno.inapp.store

import io.fyno.inapp.model.*

/**
 * Single source of truth. There is deliberately no separate `unreadList`:
 * unread is derived, so counts and lists cannot drift apart.
 */
internal object InAppReducer {

    fun reduce(state: InAppState, action: InAppAction): InAppState = when (action) {

        is InAppAction.ConnectionChanged -> state.copy(connection = action.state)

        is InAppAction.CacheLoaded ->
            // Cache only seeds an empty inbox; server data always wins.
            if (state.messages.isNotEmpty()) state
            else state.copy(
                messages = action.messages,
                unreadCount = action.unreadCount,
                totalCount = action.messages.size,
                isFromCache = true,
            )

        is InAppAction.MessageReceived -> {
            val msg = action.message
            when {
                msg.notificationContent.silentMessage -> state // callback only, never inboxed
                state.messages.any { it.id == msg.id } ->
                    // Tag update / redelivery: replace in place, counts unchanged.
                    state.copy(messages = state.messages.map { if (it.id == msg.id) msg else it })
                else -> state.copy(
                    messages = listOf(msg) + state.messages,
                    totalCount = state.totalCount + 1,
                    unreadCount = if (msg.isRead) state.unreadCount else state.unreadCount + 1,
                    hasUnseenNotifications = true,
                    isFromCache = false,
                )
            }
        }

        is InAppAction.PageLoaded -> {
            if (!action.solicited) {
                // Unsolicited broadcast: merge by id, never replace. Counts are
                // recomputed locally because a broadcast answering a bulk action
                // may describe only a subset (e.g. the now-empty unread set).
                val byId = action.messages.associateBy { it.id }
                val updated = state.messages.map { byId[it.id] ?: it }
                val known = state.messages.map { it.id }.toHashSet()
                val merged = updated + action.messages.filterNot { it.id in known }
                state.copy(
                    messages = merged,
                    totalCount = maxOf(action.totalCount, merged.size),
                    unreadCount = merged.count { !it.isRead },
                    isLoading = false,
                    isFromCache = false,
                    pagination = state.pagination.copy(isLoadingMore = false),
                )
            } else {
                val merged = if (action.append) {
                    val existing = state.messages.map { it.id }.toHashSet()
                    state.messages + action.messages.filterNot { it.id in existing }
                } else action.messages
                state.copy(
                    messages = merged,
                    totalCount = action.totalCount,
                    unreadCount = action.unreadCount,
                    isLoading = false,
                    isFromCache = false,
                    pagination = state.pagination.copy(
                        page = action.page,
                        isLoadingMore = false,
                        // A short page is the sturdy end-of-list signal.
                        hasMore = action.messages.size >= action.pageSize &&
                            merged.size < action.totalCount,
                    ),
                )
            }
        }

        is InAppAction.StatusUpdated -> applyStatus(state, action.messageId, action.status)

        is InAppAction.AllRead -> state.copy(
            messages = state.messages.map {
                if (it.isRead) it else it.copy(isRead = true, status = it.status + MessageStatus.READ)
            },
            unreadCount = 0,
        )

        is InAppAction.AllDeleted ->
            state.copy(messages = emptyList(), unreadCount = 0, totalCount = 0,
                pagination = PaginationState(hasMore = false))

        is InAppAction.LastSeenUpdated -> state.copy(hasUnseenNotifications = action.hasUnseen)

        is InAppAction.TagFilterChanged ->
            // Messages are kept so the list does not blank while the tag's first
            // page is in flight; visibleMessages hides the other tags meanwhile.
            state.copy(
                tagFilter = action.tag,
                pagination = PaginationState(),
                isLoading = true,
            )

        is InAppAction.ReadFilterChanged ->
            // Purely local - no refetch, so nothing can empty the list.
            state.copy(readFilter = action.readFilter)

        is InAppAction.LoadingChanged -> state.copy(isLoading = action.isLoading)

        is InAppAction.LoadingMoreStarted ->
            state.copy(pagination = state.pagination.copy(isLoadingMore = true))

        is InAppAction.ErrorOccurred -> state.copy(error = action.error, isLoading = false)

        is InAppAction.Cleared -> InAppState()
    }

    private fun applyStatus(state: InAppState, id: String, status: MessageStatus): InAppState {
        val target = state.messages.firstOrNull { it.id == id } ?: return state
        return when (status) {
            MessageStatus.READ -> {
                if (target.isRead) state // idempotent: never double-decrement
                else state.copy(
                    messages = state.messages.map {
                        if (it.id == id) it.copy(isRead = true, status = it.status + status) else it
                    },
                    unreadCount = (state.unreadCount - 1).coerceAtLeast(0),
                )
            }
            MessageStatus.DELETED -> state.copy(
                messages = state.messages.filterNot { it.id == id },
                totalCount = (state.totalCount - 1).coerceAtLeast(0),
                unreadCount = if (target.isRead) state.unreadCount
                              else (state.unreadCount - 1).coerceAtLeast(0),
            )
            else -> state.copy(
                messages = state.messages.map {
                    if (it.id == id && status !in it.status) it.copy(status = it.status + status) else it
                },
            )
        }
    }
}
