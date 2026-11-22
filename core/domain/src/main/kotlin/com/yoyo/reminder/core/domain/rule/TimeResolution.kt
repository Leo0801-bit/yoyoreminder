package com.yoyo.reminder.core.domain.rule

import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.WallClockMode
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** A wall-clock value mapped to an instant; [gapShifted] means it fell into a DST gap (PRD 3.2). */
data class ResolvedTime(val local: LocalDateTime, val instant: Instant, val gapShifted: Boolean)

object TimeResolution {
    /**
     * DST rules of PRD 3.2: a time inside a spring-forward gap moves forward by the gap (one hour in
     * practice) and is reported so a diagnostic can be written; a time that occurs twice in an
     * autumn overlap takes the first occurrence (the earlier offset).
     */
    fun resolve(local: LocalDateTime, zone: ZoneId): ResolvedTime {
        val inGap = zone.rules.getValidOffsets(local).isEmpty()
        val zdt = ZonedDateTime.ofLocal(local, zone, null).withEarlierOffsetAtOverlap()
        return ResolvedTime(local, zdt.toInstant(), inGap)
    }

    /** Which zone a wall-clock event is evaluated in (PRD 3.2 as unified by C18). */
    fun zoneFor(event: Event, deviceZone: ZoneId): ZoneId = when (event.wallClockMode) {
        WallClockMode.FLOATING -> deviceZone
        WallClockMode.FIXED_ZONE -> ZoneId.of(requireNotNull(event.tzId) { "FIXED_ZONE event needs tzId" })
        WallClockMode.ABSOLUTE -> ZoneId.of(event.tzId ?: deviceZone.id)
    }

    /** Start instant of a single (non-recurring) event. ABSOLUTE events never move with the zone. */
    fun startInstant(event: Event, deviceZone: ZoneId): Instant? = when (event.wallClockMode) {
        WallClockMode.ABSOLUTE -> event.startAt
        else -> event.startLocal?.let { resolve(it, zoneFor(event, deviceZone)).instant }
    }

    /** An end time earlier than the start time means the event crosses midnight (PRD 3.2). */
    fun endFor(startLocal: LocalDateTime, endTime: LocalTime): LocalDateTime {
        val sameDay = startLocal.toLocalDate().atTime(endTime)
        return if (endTime.isBefore(startLocal.toLocalTime())) sameDay.plusDays(1) else sameDay
    }
}
