package com.yoyo.reminder.core.domain.lunar

import com.yoyo.reminder.core.model.LeapPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Test double for the ICU adapter: Lunar New Year dates are real (2024-02-10, 2025-01-29,
 * 2026-02-17, 2027-02-06) and 2025 has a leap 6th month, but month lengths are a simplified
 * alternation that sums to the real year lengths. The tests check the leap-month policy of
 * PRD 29.2, not ICU's month lengths, which only the Android adapter test can cover.
 */
class TableLunarCalendar : LunarCalendarPort {
    private data class Month(val number: Int, val leap: Boolean, val days: Int)

    private val newYear = mapOf(
        2023 to LocalDate.of(2023, 1, 22), 2024 to LocalDate.of(2024, 2, 10), 2025 to LocalDate.of(2025, 1, 29), 2026 to LocalDate.of(2026, 2, 17),
    )
    private val alternating = (1..12).map { Month(it, false, if (it % 2 == 1) 30 else 29) }
    private val months = mapOf(
        // 2023 has a leap 2nd month (13 months, 384 days).
        2023 to (1..2).map { Month(it, false, if (it % 2 == 1) 30 else 29) } + Month(2, true, 30) +
            (3..12).map { Month(it, false, if (it % 2 == 1) 29 else 30) },
        2024 to alternating,
        2025 to (1..6).map { Month(it, false, if (it % 2 == 1) 30 else 29) } + Month(6, true, 30) +
            (7..12).map { Month(it, false, if (it % 2 == 1) 29 else 30) },
        2026 to alternating,
    )

    override fun daysInMonth(lunarYear: Int, month: Int, isLeapMonth: Boolean): Int? =
        months.getValue(lunarYear).firstOrNull { it.number == month && it.leap == isLeapMonth }?.days

    override fun toSolar(lunarYear: Int, month: Int, day: Int, isLeapMonth: Boolean): LocalDate {
        val list = months.getValue(lunarYear)
        val idx = list.indexOfFirst { it.number == month && it.leap == isLeapMonth }
        require(idx >= 0 && day <= list[idx].days)
        return newYear.getValue(lunarYear).plusDays((list.take(idx).sumOf { it.days } + day - 1).toLong())
    }

    fun yearLength(lunarYear: Int): Int = months.getValue(lunarYear).sumOf { it.days }
}

class LunarYearlyRuleTest {
    private val cal = TableLunarCalendar()
    private val rule = LunarYearlyRule(cal)

    @Test
    fun testDoubleIsConsistentWithRealNewYearDates() {
        assertEquals(LocalDate.of(2024, 2, 10), LocalDate.of(2023, 1, 22).plusDays(cal.yearLength(2023).toLong()))
        assertEquals(LocalDate.of(2025, 1, 29), LocalDate.of(2024, 2, 10).plusDays(cal.yearLength(2024).toLong()))
        assertEquals(LocalDate.of(2026, 2, 17), LocalDate.of(2025, 1, 29).plusDays(cal.yearLength(2025).toLong()))
        assertEquals(LocalDate.of(2027, 2, 6), LocalDate.of(2026, 2, 17).plusDays(cal.yearLength(2026).toLong()))
    }

    @Test
    fun ordinaryMonthNeverFiresInTheLeapMonth() {
        val r = rule.resolve(2025, LunarDate(6, 15), LeapPolicy.SKIP) as LunarResolution.Date
        assertEquals(cal.toSolar(2025, 6, 15, false), r.date)
        assertFalse(r.usedFallback)
        val (dates, skipped) = rule.occurrences(2024, 3, LunarDate(6, 15), LeapPolicy.SKIP)
        assertEquals(3, dates.size)
        assertTrue(skipped.isEmpty())
    }

    @Test
    fun leapMonthDateIsSkippedInYearsWithoutThatLeapMonth() {
        val (dates, skipped) = rule.occurrences(2024, 3, LunarDate(6, 15, isLeapMonth = true), LeapPolicy.SKIP)
        assertEquals(listOf(cal.toSolar(2025, 6, 15, true)), dates)
        assertEquals(listOf(2024, 2026), skipped)
    }

    @Test
    fun leapMonthDateCanFallBackToTheOrdinaryMonth() {
        val r = rule.resolve(2024, LunarDate(6, 15, isLeapMonth = true), LeapPolicy.FALLBACK_TO_NORMAL) as LunarResolution.Date
        assertEquals(cal.toSolar(2024, 6, 15, false), r.date)
        assertTrue(r.usedFallback)
        val inLeapYear = rule.resolve(2025, LunarDate(6, 15, isLeapMonth = true), LeapPolicy.FALLBACK_TO_NORMAL) as LunarResolution.Date
        assertFalse(inLeapYear.usedFallback)
    }

    @Test
    fun day30InA29DayMonthIsClampedToTheLastDay() {
        val eve = rule.resolve(2024, LunarDate(12, 30), LeapPolicy.SKIP) as LunarResolution.Date
        assertTrue(eve.clampedDay)
        assertEquals(LocalDate.of(2025, 1, 28), eve.date) // the day before Lunar New Year 2025
    }
}
