package com.yoyo.reminder.core.data.actions

import com.yoyo.reminder.core.data.agenda.EventOccurrence
import com.yoyo.reminder.core.data.diag.ActivityLog
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.data.model.EventOps
import com.yoyo.reminder.core.data.model.INBOX_ID
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.reminder.MAX_REMINDERS_PER_EVENT
import com.yoyo.reminder.core.domain.reminder.SeriesEditor
import com.yoyo.reminder.core.domain.validation.FieldLimits
import com.yoyo.reminder.core.domain.validation.LimitedField
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.EventStatus
import com.yoyo.reminder.core.model.EventTag
import com.yoyo.reminder.core.model.OverrideAction
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.model.Tag
import com.yoyo.reminder.core.model.WallClockMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Undo handle for the 5-second undo bar after save and delete (R1.3, R27.4). */
class Undo internal constructor(val until: Instant, internal val revert: (AppData) -> AppData)

/** A reminder of an event: relative offset or absolute instant (R2.2), and how it alerts. */
data class ReminderDraft(val offsetMinutes: Long? = null, val absoluteAt: Instant? = null, val mode: AlertMode = AlertMode.RING)

/** How far an edit of one occurrence of a repeating event reaches (R2.5). */
enum class EditScope { THIS_ONLY, THIS_AND_FOLLOWING, WHOLE_SERIES }

/**
 * Event and reminder writes. Each call is one snapshot change, persisted in one transaction. Completing,
 * postponing or skipping touches one occurrence only; the series anchor never moves (A12, R34).
 */
class EventActions(private val repo: Repository, private val log: ActivityLog) {
    private val time get() = repo.time
    private fun id(prefix: String) = "$prefix-${UUID.randomUUID()}"
    private fun undo(revert: (AppData) -> AppData) = Undo(time.now().plusSeconds(UNDO_SECONDS), revert)

    fun newDraft(namespace: String, date: LocalDate?, nowLocal: LocalDateTime, listId: String = INBOX_ID): Event {
        val now = time.now()
        val start = date?.atTime(nowLocal.plusHours(1).truncatedTo(ChronoUnit.HOURS).toLocalTime())
        return Event(id("event"), namespace, "", startLocal = start, listId = listId, createdAt = now, updatedAt = now)
    }

    fun validate(e: Event): Boolean = FieldLimits.check(LimitedField.EVENT_TITLE, e.title).ok && FieldLimits.check(LimitedField.EVENT_NOTE, e.note).ok

    /** Creates or replaces an event with its reminders and tags; returns an undo that restores the previous state. */
    fun save(draft: Event, reminders: List<ReminderDraft>, tagIds: Set<String> = emptySet()): Undo {
        require(validate(draft)) { "title or note out of limits (29.3)" }
        val now = time.now()
        var revert: (AppData) -> AppData = { it }
        repo.update { d ->
            val existing = d.events.firstOrNull { it.id == draft.id }
            val oldSpecs = d.specsOf(draft.id)
            val oldTags = d.eventTags.filter { it.eventId == draft.id }
            val event = if (existing == null) {
                draft.copy(namespace = d.namespace, createdAt = now, updatedAt = now, wallClockMode = WallClockMode.FLOATING)
            } else {
                draft.copy(createdAt = existing.createdAt, updatedAt = now, version = existing.version + 1)
            }
            val specs = reminders.distinct().take(MAX_REMINDERS_PER_EVENT).map {
                ReminderSpec(id("spec"), d.namespace, SourceType.EVENT, event.id, offsetMinutes = it.offsetMinutes, absoluteAt = it.absoluteAt, alertMode = it.mode, createdAt = now, updatedAt = now)
            }
            revert = { cur ->
                cur.copy(
                    events = if (existing == null) cur.events.filterNot { it.id == event.id } else cur.events.map { if (it.id == event.id) existing else it },
                    specs = cur.specs.filterNot { it.sourceType == SourceType.EVENT && it.sourceId == event.id } + oldSpecs,
                    eventTags = cur.eventTags.filterNot { it.eventId == event.id } + oldTags,
                )
            }
            d.copy(
                events = d.events.filterNot { it.id == event.id } + event,
                specs = d.specs.filterNot { it.sourceType == SourceType.EVENT && it.sourceId == event.id } + specs,
                eventTags = d.eventTags.filterNot { it.eventId == event.id } + tagIds.map { EventTag(event.id, it) },
            )
        }
        log.log(repo.namespace, "saved event \"${draft.title}\" rule=${draft.ruleKind} reminders=${reminders.size}")
        return undo(revert)
    }

    /**
     * Saves an edit made on one occurrence of a repeating event (R2.5): only this occurrence (moved with a MODIFY
     * override), this and all following (the series is split), or the whole series.
     */
    fun saveOccurrence(original: Event, occurrenceLocal: LocalDateTime, edited: Event, reminders: List<ReminderDraft>, scope: EditScope, tagIds: Set<String>): Undo {
        val now = time.now()
        return when {
            scope == EditScope.WHOLE_SERIES || original.ruleKind == RuleKind.NONE -> save(edited, reminders, tagIds)
            scope == EditScope.THIS_ONLY -> {
                val newStart = edited.startLocal ?: occurrenceLocal
                val before = repo.data.value?.overrides?.filter { it.eventId == original.id && it.occurrenceLocal == occurrenceLocal }.orEmpty()
                repo.update { d -> EventOps.setOverride(d, original.id, occurrenceLocal, OverrideAction.MODIFY, newStart, now) }
                undo { cur -> cur.copy(overrides = cur.overrides.filterNot { it.eventId == original.id && it.occurrenceLocal == occurrenceLocal } + before) }
            }
            original.ruleKind == RuleKind.RRULE -> {
                // The old series ends before this occurrence; a new series with the edited fields starts here.
                val (ended, tail) = SeriesEditor.splitFrom(original, occurrenceLocal, id("event"), { base ->
                    edited.copy(
                        id = base.id,
                        startLocal = base.startLocal?.let { s -> edited.startLocal?.let { s.with(it.toLocalTime()) } ?: s },
                        rrule = edited.rrule ?: base.rrule, exDatesLocal = base.exDatesLocal,
                        createdAt = base.createdAt, updatedAt = base.updatedAt, version = 1,
                    )
                }, now)
                val beforeEvent = original
                repo.update { d ->
                    val tailSpecs = reminders.distinct().take(MAX_REMINDERS_PER_EVENT).map {
                        ReminderSpec(id("spec"), d.namespace, SourceType.EVENT, tail.id, it.offsetMinutes, it.absoluteAt, it.mode, null, now, now)
                    }
                    d.copy(
                        events = d.events.map { if (it.id == ended.id) ended else it } + tail,
                        specs = d.specs + tailSpecs,
                        eventTags = d.eventTags + tagIds.map { EventTag(tail.id, it) },
                    )
                }
                log.log(repo.namespace, "split series at $occurrenceLocal")
                undo { cur ->
                    cur.copy(
                        events = cur.events.filterNot { it.id == tail.id }.map { if (it.id == beforeEvent.id) beforeEvent else it },
                        specs = cur.specs.filterNot { it.sourceId == tail.id },
                        eventTags = cur.eventTags.filterNot { it.eventId == tail.id },
                    )
                }
            }
            else -> save(edited, reminders, tagIds) // workday / lunar series have no RRULE to split; edit the whole series
        }
    }

    /** "结束重复" (R34): the series stops before [occurrenceLocal]; past occurrences stay. */
    fun endRepeat(event: Event, occurrenceLocal: LocalDateTime): Undo? {
        if (event.ruleKind != RuleKind.RRULE) return null
        val ended = SeriesEditor.endSeriesBefore(event, occurrenceLocal, time.now())
        return save(ended, repo.data.value?.specsOf(event.id).orEmpty().map { ReminderDraft(it.offsetMinutes, it.absoluteAt, it.alertMode) })
    }

    /** Soft delete with 5-second undo (R27.4); deleted reminders are cancelled on the next rebuild. */
    fun delete(ids: Collection<String>): Undo {
        val now = time.now()
        val set = ids.toSet()
        repo.update { d ->
            d.copy(
                events = d.events.map { if (it.id in set && !it.deleted) it.copy(deleted = true, updatedAt = now, version = it.version + 1) else it },
                specs = d.specs.map { if (it.sourceId in set && !it.deleted) it.copy(deleted = true, updatedAt = now) else it },
            )
        }
        log.log(repo.namespace, "deleted ${set.size} event(s)")
        return undo { cur ->
            cur.copy(
                events = cur.events.map { if (it.id in set) it.copy(deleted = false, updatedAt = now, version = it.version + 1) else it },
                specs = cur.specs.map { if (it.sourceId in set) it.copy(deleted = false) else it },
            )
        }
    }

    /** Applies an undo if its window is still open; false when it expired. */
    fun undo(u: Undo): Boolean {
        if (time.now().isAfter(u.until)) return false
        repo.update(u.revert)
        return true
    }

    fun toggleDone(occ: EventOccurrence) {
        val e = occ.event
        val now = time.now()
        when {
            !occ.done -> repo.update { d -> EventOps.complete(d, e.id, occ.originalLocal, now) }
            e.ruleKind == RuleKind.NONE -> repo.update { d -> d.copy(events = d.events.map { if (it.id == e.id) it.copy(status = EventStatus.ACTIVE, updatedAt = now) else it }) }
            else -> repo.update { d -> d.copy(overrides = d.overrides.filterNot { it.eventId == e.id && it.occurrenceLocal == occ.originalLocal }) }
        }
    }

    fun completeAll(occurrences: Collection<EventOccurrence>) {
        val now = time.now()
        repo.update { d -> occurrences.filter { !it.done }.fold(d) { acc, o -> EventOps.complete(acc, o.event.id, o.originalLocal, now) } }
    }

    fun postpone(occ: EventOccurrence, by: java.time.Duration) =
        repo.update { d -> EventOps.setOverride(d, occ.event.id, occ.originalLocal, OverrideAction.POSTPONE, occ.startLocal.plus(by), time.now()) }

    /** Calendar drag (22.4): one-off events move; a repeating event moves this occurrence only. */
    fun reschedule(occ: EventOccurrence, toDate: LocalDate) {
        val e = occ.event
        val now = time.now()
        if (e.ruleKind == RuleKind.NONE) {
            repo.update { d ->
                d.copy(events = d.events.map { ev ->
                    if (ev.id != e.id) ev else ev.copy(
                        startLocal = ev.startLocal?.let { toDate.atTime(it.toLocalTime()) },
                        endLocal = ev.endLocal?.let { end -> ev.startLocal?.let { s -> toDate.atTime(s.toLocalTime()).plus(java.time.Duration.between(s, end)) } },
                        dueDateLocal = ev.dueDateLocal?.let { toDate },
                        updatedAt = now, version = ev.version + 1,
                    )
                })
            }
        } else {
            repo.update { d -> EventOps.setOverride(d, e.id, occ.originalLocal, OverrideAction.MODIFY, toDate.atTime(occ.startLocal.toLocalTime()), now) }
        }
    }

    fun skip(occ: EventOccurrence) = repo.update { d -> EventOps.setOverride(d, occ.event.id, occ.originalLocal, OverrideAction.SKIP, null, time.now()) }

    /** Batch "改提醒" (page 24): replaces the reminders of every selected event, in one transaction. */
    fun setReminders(ids: Collection<String>, reminders: List<ReminderDraft>) {
        val now = time.now()
        val set = ids.toSet()
        repo.update { d ->
            val kept = d.specs.filterNot { it.sourceType == SourceType.EVENT && it.sourceId in set }
            val added = set.flatMap { eid ->
                reminders.take(MAX_REMINDERS_PER_EVENT).map {
                    ReminderSpec(id("spec"), d.namespace, SourceType.EVENT, eid, it.offsetMinutes, it.absoluteAt, it.mode, null, now, now)
                }
            }
            d.copy(specs = kept + added)
        }
    }

    fun moveToList(ids: Collection<String>, listId: String) {
        val now = time.now()
        repo.update { d -> d.copy(events = d.events.map { if (it.id in ids) it.copy(listId = listId, updatedAt = now, version = it.version + 1) else it }) }
    }

    fun createTag(name: String, color: Int): Tag {
        val tag = Tag(id("tag"), repo.namespace, name.trim(), color)
        repo.update { d -> d.copy(tags = d.tags + tag) }
        return tag
    }

    companion object {
        const val UNDO_SECONDS = 5L
    }
}
