package com.yoyo.reminder.core.domain.reminder

import com.yoyo.reminder.core.domain.rule.RRuleParser
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.RuleKind
import java.time.Instant
import java.time.LocalDateTime

/**
 * Series-level edits (PRD R2.5, R34): "改此后全部" ends the old series just before the chosen
 * occurrence and starts a new one there; "结束重复" is a separate, explicit operation.
 */
object SeriesEditor {
    fun endSeriesBefore(event: Event, occurrenceLocal: LocalDateTime, now: Instant): Event {
        require(event.ruleKind == RuleKind.RRULE) { "only RRULE series can be ended this way" }
        val rule = RRuleParser.parse(requireNotNull(event.rrule))
        val ended = rule.copy(count = null, untilAt = null, untilLocal = occurrenceLocal.minusSeconds(1))
        return event.copy(rrule = RRuleParser.format(ended), updatedAt = now, version = event.version + 1)
    }

    fun splitFrom(event: Event, occurrenceLocal: LocalDateTime, newId: String, edit: (Event) -> Event, now: Instant): Pair<Event, Event> {
        val old = endSeriesBefore(event, occurrenceLocal, now)
        val rule = RRuleParser.parse(requireNotNull(event.rrule))
        val tail = rule.copy(count = null) // a COUNT cannot be carried over meaningfully; the split keeps any UNTIL
        val new = edit(
            event.copy(
                id = newId, startLocal = occurrenceLocal, rrule = RRuleParser.format(tail),
                exDatesLocal = event.exDatesLocal.filter { !it.isBefore(occurrenceLocal) }.toSet(),
                createdAt = now, updatedAt = now, version = 1,
            ),
        )
        return old to new
    }
}
