package com.yoyo.reminder.core.domain.rule

import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.WallClockMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** PRD 3.1 steps and every boundary rule of PRD 3.2. */
class RecurrenceBoundaryTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val newYork = ZoneId.of("America/New_York")

    private fun series(rule: String, start: LocalDateTime, ex: Set<LocalDateTime> = emptySet(), zone: ZoneId = shanghai) =
        RecurrenceSeries(RRuleParser.parse(rule), start, zone, ex)

    private fun first(rule: String, start: LocalDateTime, n: Int) = series(rule, start).sequenceFrom().take(n).map { it.toLocalDate() }.toList()

    private fun d(y: Int, m: Int, day: Int) = LocalDate.of(y, m, day)

    @Test
    fun monthly31stSkipsShortMonthsInsteadOfRollingOver() {
        assertEquals(
            listOf(d(2027, 1, 31), d(2027, 3, 31), d(2027, 5, 31), d(2027, 7, 31), d(2027, 8, 31), d(2027, 10, 31), d(2027, 12, 31)),
            first("FREQ=MONTHLY", LocalDateTime.of(2027, 1, 31, 9, 0), 7),
        )
    }

    @Test
    fun yearlyLeapDaySkipsCommonYears() {
        assertEquals(
            listOf(d(2028, 2, 29), d(2032, 2, 29), d(2036, 2, 29)),
            first("FREQ=YEARLY", LocalDateTime.of(2028, 2, 29, 8, 0), 3),
        )
    }

    @Test
    fun lastDayOfMonthUsesActualMonthLength() {
        assertEquals(
            listOf(d(2028, 1, 31), d(2028, 2, 29), d(2028, 3, 31), d(2028, 4, 30)),
            first("FREQ=MONTHLY;BYMONTHDAY=-1", LocalDateTime.of(2028, 1, 1, 9, 0), 4),
        )
    }

    @Test
    fun nthWeekdayOfMonthAndSkipWhenAbsent() {
        assertEquals(listOf(d(2027, 1, 27), d(2027, 2, 24), d(2027, 3, 24)), first("FREQ=MONTHLY;BYDAY=4WE", LocalDateTime.of(2027, 1, 1, 9, 0), 3))
        // Months without a fifth Wednesday are skipped, not moved.
        val fifth = first("FREQ=MONTHLY;BYDAY=5WE", LocalDateTime.of(2027, 1, 1, 9, 0), 2)
        assertEquals(listOf(d(2027, 3, 31), d(2027, 6, 30)), fifth)
        fifth.forEach { assertEquals(java.time.DayOfWeek.WEDNESDAY, it.dayOfWeek) }
    }

    @Test
    fun bySetPosGivesLastWeekdayOfMonth() {
        assertEquals(
            listOf(d(2027, 1, 29), d(2027, 2, 26), d(2027, 3, 31)),
            first("FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1", LocalDateTime.of(2027, 1, 1, 18, 0), 3),
        )
    }

    @Test
    fun yearlyNthWeekdayWithoutMonthCountsInYear() {
        // The 20th Monday of 2027 and 2028.
        assertEquals(listOf(d(2027, 5, 17), d(2028, 5, 15)), first("FREQ=YEARLY;BYDAY=20MO", LocalDateTime.of(2027, 1, 1, 9, 0), 2))
    }

    @Test
    fun countIsTakenBeforeExdateAndUntilIsInclusive() {
        val start = LocalDateTime.of(2027, 3, 1, 8, 0)
        val withEx = series("FREQ=DAILY;COUNT=5", start, setOf(LocalDateTime.of(2027, 3, 3, 8, 0))).sequenceFrom().toList()
        assertEquals(listOf(1, 2, 4, 5), withEx.map { it.dayOfMonth })
        val until = series("FREQ=WEEKLY;UNTIL=20270315T080000", start).sequenceFrom().toList()
        assertEquals(listOf(1, 8, 15), until.map { it.dayOfMonth })
    }

    @Test
    fun weeklyMultipleDaysAndInterval() {
        assertEquals(listOf(1, 3, 5, 8), first("FREQ=WEEKLY;BYDAY=MO,WE,FR", LocalDateTime.of(2027, 3, 1, 7, 0), 4).map { it.dayOfMonth })
        assertEquals(listOf(1, 15, 29), first("FREQ=WEEKLY;INTERVAL=2", LocalDateTime.of(2027, 3, 1, 7, 0), 3).map { it.dayOfMonth })
    }

    @Test
    fun expansionStopsAtTwelveMonthsOrAtTheInstanceCap() {
        val daily = series("FREQ=DAILY", LocalDateTime.of(2026, 12, 1, 8, 0))
        val year = RecurrenceExpander.expand(daily, LocalDateTime.of(2026, 12, 1, 0, 0))
        assertEquals(365, year.occurrencesLocal.size)
        assertEquals(TruncatedBy.MONTHS, year.truncatedBy)
        assertEquals(LocalDateTime.of(2027, 11, 30, 8, 0), year.occurrencesLocal.last())

        val capped = RecurrenceExpander.expand(daily, LocalDateTime.of(2026, 12, 1, 0, 0), maxInstances = 10)
        assertEquals(10, capped.occurrencesLocal.size)
        assertEquals(TruncatedBy.INSTANCES, capped.truncatedBy)

        val finite = RecurrenceExpander.expand(series("FREQ=DAILY;COUNT=3", LocalDateTime.of(2026, 12, 1, 8, 0)), LocalDateTime.of(2026, 12, 1, 0, 0))
        assertEquals(3, finite.occurrencesLocal.size)
        assertEquals(TruncatedBy.NONE, finite.truncatedBy)
    }

    @Test
    fun expansionWindowCanStartMidSeries() {
        val e = RecurrenceExpander.expand(series("FREQ=DAILY", LocalDateTime.of(2026, 12, 1, 8, 0)), LocalDateTime.of(2027, 6, 15, 0, 0), maxInstances = 2)
        assertEquals(listOf(LocalDateTime.of(2027, 6, 15, 8, 0), LocalDateTime.of(2027, 6, 16, 8, 0)), e.occurrencesLocal)
    }

    @Test
    fun impossibleRuleTerminatesWithNothing() {
        val e = RecurrenceExpander.expand(series("FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=30", LocalDateTime.of(2027, 1, 1, 8, 0)), LocalDateTime.of(2027, 1, 1, 0, 0))
        assertTrue(e.occurrencesLocal.isEmpty())
    }

    @Test
    fun dstGapMovesForwardAndIsReported() {
        val r = TimeResolution.resolve(LocalDateTime.of(2027, 3, 14, 2, 30), newYork)
        assertTrue(r.gapShifted)
        assertEquals(Instant.parse("2027-03-14T07:30:00Z"), r.instant) // 03:30 EDT
        assertFalse(TimeResolution.resolve(LocalDateTime.of(2027, 3, 14, 4, 0), newYork).gapShifted)
    }

    @Test
    fun dstOverlapTakesFirstOccurrence() {
        val r = TimeResolution.resolve(LocalDateTime.of(2027, 11, 7, 1, 30), newYork)
        assertFalse(r.gapShifted)
        assertEquals(Instant.parse("2027-11-07T05:30:00Z"), r.instant) // 01:30 EDT, the first of the two
    }

    @Test
    fun endBeforeStartCrossesMidnight() {
        val start = LocalDateTime.of(2027, 3, 1, 23, 0)
        assertEquals(LocalDateTime.of(2027, 3, 2, 1, 0), TimeResolution.endFor(start, LocalTime.of(1, 0)))
        assertEquals(LocalDateTime.of(2027, 3, 1, 23, 30), TimeResolution.endFor(start, LocalTime.of(23, 30)))
    }

    @Test
    fun zoneChangeFollowsWallClockMode() {
        val t = Instant.parse("2026-11-30T00:00:00Z")
        val base = Event("e", "guest", "吃药", startLocal = LocalDateTime.of(2027, 3, 1, 8, 0), listId = "inbox", createdAt = t, updatedAt = t)
        val floating = base.copy(wallClockMode = WallClockMode.FLOATING)
        val fixed = base.copy(wallClockMode = WallClockMode.FIXED_ZONE, tzId = "Asia/Shanghai")
        val absolute = base.copy(wallClockMode = WallClockMode.ABSOLUTE, startAt = Instant.parse("2027-03-01T00:00:00Z"))
        val tokyo = ZoneId.of("Asia/Tokyo")

        assertEquals(Instant.parse("2027-03-01T00:00:00Z"), TimeResolution.startInstant(floating, shanghai))
        assertEquals(Instant.parse("2027-02-28T23:00:00Z"), TimeResolution.startInstant(floating, tokyo)) // 08:00 Tokyo
        assertEquals(Instant.parse("2027-03-01T00:00:00Z"), TimeResolution.startInstant(fixed, tokyo)) // still 08:00 Shanghai
        assertEquals(Instant.parse("2027-03-01T00:00:00Z"), TimeResolution.startInstant(absolute, tokyo))
    }
}
