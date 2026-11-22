package com.yoyo.reminder.core.domain.workday

import com.yoyo.reminder.core.domain.holiday.BuiltInHolidays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** PRD 3.5 priority order, checked against the official 2027 schedule. */
class WorkdayEngineTest {
    private val engine = WorkdayEngine(BuiltInHolidays.load())

    @Test
    fun shiftedWorkdayBeatsWeekend() {
        assertEquals(DayKind.SHIFTED_WORKDAY, engine.kindOf(LocalDate.of(2027, 1, 31)))
        assertTrue(engine.isWorkday(LocalDate.of(2027, 2, 14)))
    }

    @Test
    fun legalHolidayBeatsWeekday() {
        assertEquals(DayKind.LEGAL_HOLIDAY, engine.kindOf(LocalDate.of(2027, 2, 8))) // a Monday in Spring Festival
        assertEquals("春节", engine.holidayOn(LocalDate.of(2027, 2, 8))?.name)
        assertFalse(engine.isWorkday(LocalDate.of(2027, 1, 1)))
    }

    @Test
    fun plainWeekendAndWeekday() {
        assertEquals(DayKind.WEEKEND, engine.kindOf(LocalDate.of(2027, 3, 6)))
        assertEquals(DayKind.WORKDAY, engine.kindOf(LocalDate.of(2027, 3, 8)))
    }

    @Test
    fun userExceptionBeatsEverything() {
        val withUser = WorkdayEngine(
            BuiltInHolidays.load(),
            mapOf(LocalDate.of(2027, 1, 31) to false, LocalDate.of(2027, 2, 8) to true, LocalDate.of(2027, 3, 8) to false),
        )
        assertEquals(DayKind.USER_DAY_OFF, withUser.kindOf(LocalDate.of(2027, 1, 31)))
        assertEquals(DayKind.USER_WORKDAY, withUser.kindOf(LocalDate.of(2027, 2, 8)))
        assertFalse(withUser.isWorkday(LocalDate.of(2027, 3, 8)))
    }

    @Test
    fun missingYearDegradesToWeekendsOnlyAndIsReported() {
        assertFalse(engine.hasDataFor(2029))
        assertEquals(listOf(2028, 2029), engine.missingYears(2026..2029))
        assertTrue(engine.isWorkday(LocalDate.of(2029, 10, 1))) // a Monday; National Day unknown without data
        assertFalse(engine.isWorkday(LocalDate.of(2029, 10, 6)))
    }

    @Test
    fun lastWorkdayOfMonthHonoursShiftedWorkdays() {
        assertEquals(LocalDate.of(2027, 1, 31), engine.lastWorkdayOfMonth(YearMonth.of(2027, 1))) // Sunday, shifted workday
        assertEquals(LocalDate.of(2027, 2, 26), engine.lastWorkdayOfMonth(YearMonth.of(2027, 2)))
        assertEquals(LocalDate.of(2026, 10, 30), engine.lastWorkdayOfMonth(YearMonth.of(2026, 10)))
        assertEquals(LocalDate.of(2027, 9, 30), engine.lastWorkdayOfMonth(YearMonth.of(2027, 9)))
    }

    @Test
    fun workdayRuleKinds() {
        val rules = WorkdayRules(engine)
        val workdays = rules.workdaysOnly(LocalDateTime.of(2027, 1, 28, 7, 30))
            .takeWhile { it.toLocalDate() <= LocalDate.of(2027, 2, 16) }.map { it.toLocalDate() }.toList()
        assertEquals(
            listOf(
                LocalDate.of(2027, 1, 28), LocalDate.of(2027, 1, 29), LocalDate.of(2027, 1, 31),
                LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 2), LocalDate.of(2027, 2, 3), LocalDate.of(2027, 2, 4),
                LocalDate.of(2027, 2, 14), LocalDate.of(2027, 2, 15), LocalDate.of(2027, 2, 16),
            ),
            workdays,
        )
        val lastWorkdays = rules.lastWorkdayOfEachMonth(LocalDateTime.of(2027, 1, 1, 18, 0)).take(3).toList()
        assertEquals(listOf(LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 26), LocalDate.of(2027, 3, 31)), lastWorkdays.map { it.toLocalDate() })
        assertEquals(18, lastWorkdays.first().hour)
    }
}
