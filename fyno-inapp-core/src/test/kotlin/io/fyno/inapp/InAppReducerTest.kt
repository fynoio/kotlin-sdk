package io.fyno.inapp

import io.fyno.inapp.model.*
import io.fyno.inapp.store.InAppAction
import io.fyno.inapp.store.InAppReducer
import org.junit.Assert.*
import org.junit.Test

class InAppReducerTest {

    private fun msg(id: String, read: Boolean = false, silent: Boolean = false, title: String = id) =
        InAppMessage(
            id = id,
            isRead = read,
            notificationContent = NotificationContent(title = title, silentMessage = silent),
        )

    private fun reduce(s: InAppState, a: InAppAction) = InAppReducer.reduce(s, a)

    @Test fun `new message increments counts and lands on top`() {
        val s = reduce(InAppState(), InAppAction.MessageReceived(msg("a")))
        assertEquals(1, s.messages.size)
        assertEquals(1, s.unreadCount)
        assertEquals(1, s.totalCount)
        assertTrue(s.hasUnseenNotifications)
    }

    @Test fun `silent message never enters the inbox`() {
        val s = reduce(InAppState(), InAppAction.MessageReceived(msg("a", silent = true)))
        assertTrue(s.messages.isEmpty())
        assertEquals(0, s.unreadCount)
        assertEquals(0, s.totalCount)
    }

    @Test fun `duplicate id replaces in place without inflating counts`() {
        var s = reduce(InAppState(), InAppAction.MessageReceived(msg("a", title = "old")))
        s = reduce(s, InAppAction.MessageReceived(msg("a", title = "new")))
        assertEquals(1, s.messages.size)
        assertEquals(1, s.totalCount)
        assertEquals("new", s.messages.first().notificationContent.title)
    }

    @Test fun `read decrements unread exactly once`() {
        var s = reduce(InAppState(), InAppAction.MessageReceived(msg("a")))
        s = reduce(s, InAppAction.StatusUpdated("a", MessageStatus.READ))
        assertEquals(0, s.unreadCount)
        // Re-delivery of the same broadcast must not drive the count negative.
        s = reduce(s, InAppAction.StatusUpdated("a", MessageStatus.READ))
        assertEquals(0, s.unreadCount)
        assertTrue(s.messages.first().isRead)
    }

    @Test fun `delete of unread drops both counts, delete of read drops only total`() {
        var s = InAppState()
        s = reduce(s, InAppAction.MessageReceived(msg("a")))
        s = reduce(s, InAppAction.MessageReceived(msg("b")))
        s = reduce(s, InAppAction.StatusUpdated("a", MessageStatus.READ))
        assertEquals(1, s.unreadCount); assertEquals(2, s.totalCount)

        s = reduce(s, InAppAction.StatusUpdated("a", MessageStatus.DELETED)) // read one
        assertEquals(1, s.unreadCount); assertEquals(1, s.totalCount)

        s = reduce(s, InAppAction.StatusUpdated("b", MessageStatus.DELETED)) // unread one
        assertEquals(0, s.unreadCount); assertEquals(0, s.totalCount)
    }

    @Test fun `unreadMessages never contradicts unreadCount`() {
        var s = InAppState()
        repeat(5) { s = reduce(s, InAppAction.MessageReceived(msg("m$it"))) }
        s = reduce(s, InAppAction.StatusUpdated("m1", MessageStatus.READ))
        s = reduce(s, InAppAction.StatusUpdated("m3", MessageStatus.DELETED))
        assertEquals(s.unreadMessages.size, s.unreadCount)
    }

    @Test fun `markAllRead zeroes unread and marks every message`() {
        var s = InAppState()
        repeat(3) { s = reduce(s, InAppAction.MessageReceived(msg("m$it"))) }
        s = reduce(s, InAppAction.AllRead)
        assertEquals(0, s.unreadCount)
        assertTrue(s.messages.all { it.isRead })
        assertEquals(s.unreadMessages.size, s.unreadCount)
    }

    @Test fun `status update for unknown id is ignored`() {
        val s = reduce(InAppState(), InAppAction.StatusUpdated("ghost", MessageStatus.READ))
        assertEquals(0, s.unreadCount)
        assertTrue(s.messages.isEmpty())
    }

    @Test fun `pagination appends without duplicating overlapping ids`() {
        var s = reduce(InAppState(), InAppAction.PageLoaded(
            listOf(msg("a"), msg("b")), page = 1, totalCount = 4, unreadCount = 2, append = false))
        s = reduce(s, InAppAction.PageLoaded(
            listOf(msg("b"), msg("c")), page = 2, totalCount = 4, unreadCount = 3, append = true))
        assertEquals(listOf("a", "b", "c"), s.messages.map { it.id })
    }

    @Test fun `read filter is local - it keeps the list and never refetches`() {
        var s = reduce(InAppState(), InAppAction.PageLoaded(
            listOf(msg("a"), msg("b", read = true)),
            page = 2, totalCount = 2, unreadCount = 1, append = false))
        s = reduce(s, InAppAction.ReadFilterChanged(ReadFilter.Unread))

        assertEquals("the loaded page must survive a tab switch", 2, s.messages.size)
        assertEquals(listOf("a"), s.visibleMessages.map { it.id })
        assertEquals("no refetch, so pagination is untouched", 2, s.pagination.page)
        assertFalse(s.isLoading)
    }

    @Test fun `tag filter restarts pagination but keeps the list visible`() {
        var s = reduce(InAppState(), InAppAction.PageLoaded(
            listOf(msg("a"), msg("b", read = true)),
            page = 2, totalCount = 2, unreadCount = 1, append = false))
        s = reduce(s, InAppAction.TagFilterChanged("payments"))

        assertEquals("messages are kept until the tag's page lands", 2, s.messages.size)
        assertEquals(1, s.pagination.page)
        assertTrue(s.isLoading)
        assertEquals("payments", s.tagFilter)
    }

    @Test fun `cache seeds empty state but never overwrites server data`() {
        val cached = listOf(msg("c1"), msg("c2", read = true))
        var s = reduce(InAppState(), InAppAction.CacheLoaded(cached, 1))
        assertEquals(2, s.messages.size)
        assertTrue(s.isFromCache)

        s = reduce(s, InAppAction.PageLoaded(
            listOf(msg("s1")), page = 1, totalCount = 1, unreadCount = 1, append = false))
        assertFalse(s.isFromCache)
        assertEquals(listOf("s1"), s.messages.map { it.id })

        // Late cache load after server data must be a no-op.
        s = reduce(s, InAppAction.CacheLoaded(cached, 1))
        assertEquals(listOf("s1"), s.messages.map { it.id })
    }

    @Test fun `deleteAll and Cleared both empty the state`() {
        var s = reduce(InAppState(), InAppAction.MessageReceived(msg("a")))
        assertEquals(InAppState().copy(), reduce(s, InAppAction.Cleared))
        s = reduce(s, InAppAction.AllDeleted)
        assertTrue(s.messages.isEmpty())
        assertEquals(0, s.totalCount)
        assertFalse(s.pagination.hasMore)
    }
}
