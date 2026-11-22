package com.yoyo.reminder.core.domain.lunar

import com.yoyo.reminder.core.model.LeapPolicy
import java.time.LocalDate

/**
 * Lunar calendar conversion port. On Android it is backed by android.icu.util.ChineseCalendar
 * (PRD 1.3, R28.6); that adapter lives in an Android module. The domain only depends on this port.
 */
interface LunarCalendarPort {
    /** Number of days of lunar [month] in [lunarYear], or null when that (leap) month does not exist. */
    fun daysInMonth(lunarYear: Int, month: Int, isLeapMonth: Boolean): Int?

    /** Gregorian date of a valid lunar date. */
    fun toSolar(lunarYear: Int, month: Int, day: Int, isLeapMonth: Boolean): LocalDate
}

data class LunarDate(val month: Int, val day: Int, val isLeapMonth: Boolean = false) {
    init {
        require(month in 1..12) { "lunar month must be 1..12" }
        require(day in 1..30) { "lunar day must be 1..30" }
    }
}

sealed interface LunarResolution {
    data class Date(val date: LocalDate, val usedFallback: Boolean, val clampedDay: Boolean) : LunarResolution

    /** The year has no such leap month and the policy is SKIP; the preview lists these years (PRD 29.2). */
    data object Skipped : LunarResolution
}

/**
 * RuleKind.LUNAR_YEARLY with the frozen leap-month semantics of PRD 29.2:
 * an ordinary month never fires in that year's leap month; a leap-month date fires only in years
 * that have that leap month, otherwise it is skipped or falls back to the ordinary month.
 * Day 30 in a 29-day month is clamped to day 29 (this keeps 除夕 on the last day of the 12th month);
 * this "illegal date protection" choice is recorded in the v2.4 implementation notes.
 */
class LunarYearlyRule(private val port: LunarCalendarPort) {
    fun resolve(lunarYear: Int, target: LunarDate, policy: LeapPolicy): LunarResolution {
        if (target.isLeapMonth) {
            val leapDays = port.daysInMonth(lunarYear, target.month, true)
            if (leapDays != null) return dateOf(lunarYear, target, leapDays, true, fallback = false)
            if (policy == LeapPolicy.SKIP) return LunarResolution.Skipped
        }
        val days = requireNotNull(port.daysInMonth(lunarYear, target.month, false)) {
            "ordinary month ${target.month} missing in $lunarYear"
        }
        return dateOf(lunarYear, target, days, false, fallback = target.isLeapMonth)
    }

    /** Occurrences for [years] lunar years starting at [firstLunarYear], plus the skipped years. */
    fun occurrences(firstLunarYear: Int, years: Int, target: LunarDate, policy: LeapPolicy): Pair<List<LocalDate>, List<Int>> {
        val dates = ArrayList<LocalDate>()
        val skipped = ArrayList<Int>()
        for (y in firstLunarYear until firstLunarYear + years) {
            when (val r = resolve(y, target, policy)) {
                is LunarResolution.Date -> dates += r.date
                LunarResolution.Skipped -> skipped += y
            }
        }
        return dates to skipped
    }

    private fun dateOf(year: Int, target: LunarDate, daysInMonth: Int, leap: Boolean, fallback: Boolean): LunarResolution.Date {
        val day = minOf(target.day, daysInMonth)
        return LunarResolution.Date(port.toSolar(year, target.month, day, leap), fallback, day != target.day)
    }
}
