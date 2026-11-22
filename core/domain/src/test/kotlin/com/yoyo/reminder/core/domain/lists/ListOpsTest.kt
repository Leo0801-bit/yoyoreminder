package com.yoyo.reminder.core.domain.lists

import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.EventList
import com.yoyo.reminder.core.model.ListType
import com.yoyo.reminder.core.model.RuleKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime

/** A14: deleting a list with events moves them to the inbox, keeps their rules, and can be undone for 5 s. */
class ListOpsTest {
    private val t = Instant.parse("2027-01-20T08:00:00Z")
    private val inbox = EventList("inbox", "guest", "收件箱", 0, ListType.INBOX, 0, t, t)
    private val work = EventList("work", "guest", "工作", 1, ListType.NORMAL, 1, t, t)
    private val events = listOf(
        Event("e1", "guest", "周会", startLocal = LocalDateTime.of(2027, 1, 25, 10, 0), ruleKind = RuleKind.RRULE, rrule = "FREQ=WEEKLY", listId = "work", createdAt = t, updatedAt = t),
        Event("e2", "guest", "报销", listId = "work", createdAt = t, updatedAt = t),
        Event("e3", "guest", "买菜", listId = "inbox", createdAt = t, updatedAt = t),
    )

    @Test
    fun deletionMovesEventsToInboxWithoutCascading() {
        assertEquals(DeletionPreview("工作", 2), ListOps.preview(work, events))
        val (deletion, after) = ListOps.delete(work, inbox, events, t)
        assertTrue(deletion.deletedList.deleted)
        assertEquals(listOf("inbox", "inbox", "inbox"), after.map { it.listId })
        assertEquals("FREQ=WEEKLY", after.single { it.id == "e1" }.rrule)
        assertTrue(after.none { it.deleted })
    }

    @Test
    fun undoWithinFiveSecondsRestoresListAndMembership() {
        val (deletion, after) = ListOps.delete(work, inbox, events, t)
        val (list, restored) = ListOps.undo(deletion, after, t.plusSeconds(5))!!
        assertFalse(list.deleted)
        assertEquals(listOf("work", "work", "inbox"), restored.map { it.listId })
        assertNull(ListOps.undo(deletion, after, t.plusSeconds(6)))
    }

    @Test
    fun inboxCannotBeDeleted() {
        try {
            ListOps.delete(inbox, inbox, events, t)
            fail("the inbox is built in")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
