package com.yoyo.reminder.core.domain.workday

import com.yoyo.reminder.core.domain.holiday.HolidayPackage
import com.yoyo.reminder.core.domain.holiday.HolidayPeriod
import com.yoyo.reminder.core.domain.rule.WEEKEND
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

enum class DayKind { USER_WORKDAY, USER_DAY_OFF, SHIFTED_WORKDAY, LEGAL_HOLIDAY, WEEKEND, WORKDAY }

/**
 * Workday engine of PRD 3.5. Decision order, first match wins:
 * user exception > shifted workday > legal holiday > Saturday/Sunday > workday.
 * Without data for a year it degrades to "weekends only" and reports the gap.
 */
class WorkdayEngine(
    private val pkg: HolidayPackage,
    private val userOverrides: Map<LocalDate, Boolean> = emptyMap(),
) {
    fun kindOf(date: LocalDate): DayKind {
        userOverrides[date]?.let { return if (it) DayKind.USER_WORKDAY else DayKind.USER_DAY_OFF }
        if (pkg.year(date.year)?.shiftedWorkdaysLocal?.contains(date) == true) return DayKind.SHIFTED_WORKDAY
        if (holidayOn(date) != null) return DayKind.LEGAL_HOLIDAY
        if (date.dayOfWeek in WEEKEND) return DayKind.WEEKEND
        return DayKind.WORKDAY
    }

    fun isWorkday(date: LocalDate): Boolean = when (kindOf(date)) {
        DayKind.USER_WORKDAY, DayKind.SHIFTED_WORKDAY, DayKind.WORKDAY -> true
        DayKind.USER_DAY_OFF, DayKind.LEGAL_HOLIDAY, DayKind.WEEKEND -> false
    }

    /** Periods may start in the previous calendar year (e.g. a New Year holiday from 31 December). */
    fun holidayOn(date: LocalDate): HolidayPeriod? =
        (date.year - 1..date.year + 1).asSequence()
            .mapNotNull { pkg.year(it) }
            .flatMap { it.periods }
            .firstOrNull { date in it }

    fun isShiftedWorkday(date: LocalDate): Boolean = pkg.year(date.year)?.shiftedWorkdaysLocal?.contains(date) == true

    fun hasDataFor(year: Int): Boolean = pkg.year(year) != null

    /** Years in a range without data; the settings page shows "节假日数据未更新" (PRD 3.5). */
    fun missingYears(years: IntRange): List<Int> = years.filterNot { hasDataFor(it) }

    fun lastWorkdayOfMonth(month: YearMonth): LocalDate? {
        var d = month.atEndOfMonth()
        while (d.month == month.month) {
            if (isWorkday(d)) return d
            d = d.minusDays(1)
        }
        return null
    }
}

/** RuleKind.LAST_WORKDAY_OF_MONTH and RuleKind.WORKDAYS_ONLY (PRD R2.4, R2.6, T20). */
class WorkdayRules(private val engine: WorkdayEngine) {
    fun lastWorkdayOfEachMonth(dtStartLocal: LocalDateTime): Sequence<LocalDateTime> =
        generateSequence(YearMonth.from(dtStartLocal)) { it.plusMonths(1) }
            .mapNotNull { engine.lastWorkdayOfMonth(it)?.atTime(dtStartLocal.toLocalTime()) }
            .filter { !it.isBefore(dtStartLocal) }

    fun workdaysOnly(dtStartLocal: LocalDateTime): Sequence<LocalDateTime> =
        generateSequence(dtStartLocal.toLocalDate()) { it.plusDays(1) }
            .filter { engine.isWorkday(it) }
            .map { it.atTime(dtStartLocal.toLocalTime()) }
}
