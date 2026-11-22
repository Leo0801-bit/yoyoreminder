package com.yoyo.reminder.core.domain.lists

import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.EventList
import com.yoyo.reminder.core.model.ListType
import java.time.Duration
import java.time.Instant

/** Everything needed to undo a list deletion within five seconds (PRD R1.3, R27.4). */
data class ListDeletion(
    val deletedList: EventList,
    val movedEvents: List<Event>,
    val inboxId: String,
    val undoUntil: Instant,
)

data class DeletionPreview(val listName: String, val eventCount: Int)

/**
 * Deleting a custom list (PRD 29.2, A14): show the list name and how many events it holds; on confirm
 * the events move to the inbox with their rules and reminders untouched (no cascade); a 5-second undo
 * restores the list and every event's membership. The built-in inbox cannot be deleted.
 */
object ListOps {
    val UNDO_WINDOW: Duration = Duration.ofSeconds(5)

    fun preview(list: EventList, events: List<Event>): DeletionPreview =
        DeletionPreview(list.name, events.count { it.listId == list.id && !it.deleted })

    fun delete(list: EventList, inbox: EventList, events: List<Event>, now: Instant): Pair<ListDeletion, List<Event>> {
        require(list.type != ListType.INBOX) { "the inbox cannot be deleted" }
        require(inbox.type == ListType.INBOX) { "events can only move to the inbox" }
        val affected = events.filter { it.listId == list.id }
        val moved = events.map { e ->
            if (e.listId == list.id) e.copy(listId = inbox.id, updatedAt = now, version = e.version + 1) else e
        }
        val deletion = ListDeletion(list.copy(deleted = true, updatedAt = now, version = list.version + 1), affected, inbox.id, now.plus(UNDO_WINDOW))
        return deletion to moved
    }

    /** Returns the restored list and events, or null when the undo window has passed. */
    fun undo(deletion: ListDeletion, events: List<Event>, now: Instant): Pair<EventList, List<Event>>? {
        if (now.isAfter(deletion.undoUntil)) return null
        val original = deletion.movedEvents.associateBy { it.id }
        val restored = events.map { e -> original[e.id]?.let { o -> e.copy(listId = o.listId, version = e.version + 1, updatedAt = now) } ?: e }
        return deletion.deletedList.copy(deleted = false, updatedAt = now, version = deletion.deletedList.version + 1) to restored
    }
}
