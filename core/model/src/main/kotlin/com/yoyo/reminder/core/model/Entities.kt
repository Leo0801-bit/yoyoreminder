package com.yoyo.reminder.core.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/*
 * Entities follow PRD v2.4 chapter 21 as revised by 31.4.1.
 * Naming rule (PRD 1.6): absolute instants end with "At", wall-clock values with "Local",
 * durations with "Minutes" / "Days". NamingConventionTest enforces it.
 */

/** Fields every synced entity carries (PRD R31.1, R37). */
interface Syncable {
    val id: String
    val namespace: String
    val createdAt: Instant
    val updatedAt: Instant
    val version: Long
    val deleted: Boolean
}

data class EventList(
    override val id: String,
    override val namespace: String,
    val name: String,
    val color: Int,
    val type: ListType,
    val sortOrder: Int,
    override val createdAt: Instant,
    override val updatedAt: Instant,
    override val version: Long = 1,
    override val deleted: Boolean = false,
) : Syncable

data class Event(
    override val id: String,
    override val namespace: String,
    val title: String,
    val note: String = "",
    /** Wall-clock start; null together with [dueDateLocal] means an undated inbox task. */
    val startLocal: LocalDateTime? = null,
    val endLocal: LocalDateTime? = null,
    /** Date-only task without a time of day. */
    val dueDateLocal: LocalDate? = null,
    /** Authoritative only for ABSOLUTE events; a derived cache otherwise. */
    val startAt: Instant? = null,
    val endAt: Instant? = null,
    val allDay: Boolean = false,
    val tzId: String? = null,
    val wallClockMode: WallClockMode = WallClockMode.FLOATING,
    val ruleKind: RuleKind = RuleKind.NONE,
    val rrule: String? = null,
    val exDatesLocal: Set<LocalDateTime> = emptySet(),
    /** Target lunar date for RuleKind.LUNAR_YEARLY (birthdays, anniversaries; C11). Not listed in PRD 31.4.1. */
    val lunarAnchor: LunarAnchor? = null,
    val listId: String,
    val priority: Int = 0,
    val status: EventStatus = EventStatus.ACTIVE,
    val pinned: Boolean = false,
    val favorite: Boolean = false,
    val sourceType: SourceType = SourceType.EVENT,
    override val createdAt: Instant,
    override val updatedAt: Instant,
    override val version: Long = 1,
    override val deleted: Boolean = false,
) : Syncable

data class LunarAnchor(val month: Int, val day: Int, val isLeapMonth: Boolean = false, val leapPolicy: LeapPolicy = LeapPolicy.SKIP)

data class OccurrenceOverride(
    override val id: String,
    override val namespace: String,
    val eventId: String,
    /** Original wall-clock start of the occurrence this override targets. */
    val occurrenceLocal: LocalDateTime,
    val action: OverrideAction,
    val newStartLocal: LocalDateTime? = null,
    override val createdAt: Instant,
    override val updatedAt: Instant,
    override val version: Long = 1,
    override val deleted: Boolean = false,
) : Syncable

data class Tag(val id: String, val namespace: String, val name: String, val color: Int)

data class EventTag(val eventId: String, val tagId: String)

data class ReminderSpec(
    override val id: String,
    override val namespace: String,
    val sourceType: SourceType,
    val sourceId: String,
    /** Relative reminder: minutes before the occurrence start. */
    val offsetMinutes: Long? = null,
    /** Absolute reminder: a fixed instant. */
    val absoluteAt: Instant? = null,
    val alertMode: AlertMode = AlertMode.RING,
    val soundUri: String? = null,
    override val createdAt: Instant,
    override val updatedAt: Instant,
    override val version: Long = 1,
    override val deleted: Boolean = false,
) : Syncable {
    init {
        require((offsetMinutes == null) != (absoluteAt == null)) { "exactly one of offsetMinutes / absoluteAt" }
    }
}

/** A future, not-yet-fired instance. Rebuildable cache (PRD R27.8 as revised by C19). */
data class ReminderInstance(
    val id: String,
    val namespace: String,
    val specId: String,
    val sourceType: SourceType,
    val sourceId: String,
    val dedupeKey: String,
    val occurrenceLocal: LocalDateTime,
    val scheduledAt: Instant,
    val alertMode: AlertMode,
    val scheduleTier: ScheduleTier,
    val snoozeCount: Int = 0,
)

/** An instance that came due. Never rebuilt, kept 90 days, not backed up or synced (C19). */
data class DeliveryLog(
    val dedupeKey: String,
    val namespace: String,
    val alertMode: AlertMode,
    val scheduleTier: ScheduleTier,
    val scheduledAt: Instant,
    val firedAt: Instant? = null,
    val postedAt: Instant? = null,
    val ackAt: Instant? = null,
    val ackType: AckType? = null,
    val snoozeCount: Int = 0,
    val failReason: FailReason? = null,
    /** Deleted or switched off by the user before it came due; excluded from the delivery denominator. */
    val cancelledByUserAt: Instant? = null,
)

data class Semester(
    override val id: String,
    override val namespace: String,
    val name: String,
    val firstMondayLocal: LocalDate,
    val totalWeeks: Int,
    val active: Boolean,
    override val createdAt: Instant,
    override val updatedAt: Instant,
    override val version: Long = 1,
    override val deleted: Boolean = false,
) : Syncable {
    init {
        require(firstMondayLocal.dayOfWeek == DayOfWeek.MONDAY) { "firstMondayLocal must be a Monday" }
        require(totalWeeks in 1..30) { "totalWeeks out of range" }
    }
}

data class Section(
    val id: String,
    val semesterId: String,
    val index: Int,
    val startLocal: LocalTime,
    val endLocal: LocalTime,
) {
    init {
        require(index in 1..12) { "section index must be 1..12" }
    }
}

data class Course(
    override val id: String,
    override val namespace: String,
    val semesterId: String,
    val name: String,
    val teacher: String = "",
    val location: String = "",
    val color: Int = 0,
    /** Up to two lead times, default 15 minutes (PRD 8.3). */
    val leadMinutes: List<Long> = listOf(15),
    val alertMode: AlertMode = AlertMode.RING,
    override val createdAt: Instant,
    override val updatedAt: Instant,
    override val version: Long = 1,
    override val deleted: Boolean = false,
) : Syncable {
    init {
        require(leadMinutes.size in 0..2) { "a course supports at most two lead times" }
    }
}

data class CourseSlot(
    val id: String,
    val courseId: String,
    val weekday: DayOfWeek,
    val startSection: Int,
    val endSection: Int,
    /** Raw week pattern as typed or imported, parsed with WeekPatternParser (PRD 3.4). */
    val weekPattern: String,
    val locationOverride: String? = null,
) {
    init {
        require(startSection <= endSection) { "startSection must not exceed endSection" }
    }
}

data class CourseException(
    val id: String,
    val courseId: String?,
    val dateLocal: LocalDate,
    val type: CourseExceptionType,
    /** For WORKDAY_FOLLOW: which weekday's timetable this date follows. */
    val targetWeekday: DayOfWeek? = null,
    /** For MOVE: the slot that replaces the course on this date. */
    val newSlot: CourseSlot? = null,
)

data class HolidayRule(
    override val id: String,
    override val namespace: String,
    val name: String,
    val category: HolidayCategory,
    val lunar: Boolean,
    val month: Int,
    val day: Int,
    val isLeapMonth: Boolean = false,
    val leapPolicy: LeapPolicy = LeapPolicy.SKIP,
    val leadDays: List<Int> = listOf(0),
    val fireTimeLocal: LocalTime,
    val alertMode: AlertMode = AlertMode.RING,
    val enabled: Boolean = false,
    val userDisabled: Boolean = false,
    override val createdAt: Instant,
    override val updatedAt: Instant,
    override val version: Long = 1,
    override val deleted: Boolean = false,
) : Syncable

data class OutboxEntry(
    val entityType: String,
    val entityId: String,
    val baseVersion: Long?,
    /** Latest full state; null means a delete (tombstone). */
    val payload: String?,
    val idempotencyKey: String,
    val enqueuedAt: Instant,
)

data class Draft(val namespace: String, val formType: String, val payload: String, val updatedAt: Instant)
