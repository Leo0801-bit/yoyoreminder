package com.yoyo.reminder.core.data.model

import com.yoyo.reminder.core.model.EventStatus
import com.yoyo.reminder.core.model.OccurrenceOverride
import com.yoyo.reminder.core.model.OverrideAction
import com.yoyo.reminder.core.model.RuleKind
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

/** Snapshot transformations shared by the UI and the notification actions. */
object EventOps {
    /**
     * Marks one occurrence done: a one-off event is completed as a whole, a recurring one gets a COMPLETE
     * override for that occurrence only, so the series keeps going (A12).
     */
    fun complete(d: AppData, eventId: String, occurrenceLocal: LocalDateTime, now: Instant): AppData {
        val e = d.events.firstOrNull { it.id == eventId && !it.deleted } ?: return d
        return if (e.ruleKind == RuleKind.NONE) {
            d.copy(events = d.events.map { if (it.id == eventId) it.copy(status = EventStatus.COMPLETED, updatedAt = now, version = it.version + 1) else it })
        } else {
            setOverride(d, eventId, occurrenceLocal, OverrideAction.COMPLETE, null, now)
        }
    }

    fun setOverride(d: AppData, eventId: String, occurrenceLocal: LocalDateTime, action: OverrideAction, newStart: LocalDateTime?, now: Instant): AppData {
        val rest = d.overrides.filterNot { it.eventId == eventId && it.occurrenceLocal == occurrenceLocal }
        return d.copy(overrides = rest + OccurrenceOverride("ovr-${UUID.randomUUID()}", d.namespace, eventId, occurrenceLocal, action, newStart, now, now))
    }
}
