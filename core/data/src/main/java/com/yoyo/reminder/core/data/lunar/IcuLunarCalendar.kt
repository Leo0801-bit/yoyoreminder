package com.yoyo.reminder.core.data.lunar

import android.icu.util.ChineseCalendar
import android.icu.util.TimeZone
import com.yoyo.reminder.core.domain.lunar.LunarCalendarPort
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * ICU adapter of [LunarCalendarPort] (PRD 1.3, R28.6). The domain's "lunar year" is the Gregorian year in
 * which that lunar year starts.
 *
 * The lunar year is addressed by its sexagenary cycle (ERA) and year in the cycle (YEAR), read from a Gregorian date
 * that always lies inside it (1 June: every lunar new year falls between 21 January and 20 February). ICU's
 * EXTENDED_YEAR is not used: its meaning for the Chinese calendar differs between ICU versions (count from 2637 BC on
 * older ones), and a fixed offset put every lunar festival outside its year on newer Android releases.
 */
object IcuLunarCalendar : LunarCalendarPort {
    private const val PROBE_MONTH = 6
    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    private fun calendarAt(lunarYear: Int, month: Int, day: Int, isLeapMonth: Boolean): ChineseCalendar {
        val probe = ChineseCalendar(utc).apply { timeInMillis = millisOf(LocalDate.of(lunarYear, PROBE_MONTH, 1)) }
        val era = probe.get(ChineseCalendar.ERA)
        val year = probe.get(ChineseCalendar.YEAR)
        return ChineseCalendar(utc).apply {
            clear()
            set(ChineseCalendar.ERA, era)
            set(ChineseCalendar.YEAR, year)
            set(ChineseCalendar.MONTH, month - 1)
            set(ChineseCalendar.IS_LEAP_MONTH, if (isLeapMonth) 1 else 0)
            set(ChineseCalendar.DAY_OF_MONTH, day)
        }
    }

    private fun millisOf(date: LocalDate): Long = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    override fun daysInMonth(lunarYear: Int, month: Int, isLeapMonth: Boolean): Int? {
        val cal = calendarAt(lunarYear, month, 1, isLeapMonth)
        // ICU silently normalises a non-existent leap month to the following month; detect that.
        val exists = cal.get(ChineseCalendar.MONTH) == month - 1 && (cal.get(ChineseCalendar.IS_LEAP_MONTH) == 1) == isLeapMonth
        return if (exists) cal.getActualMaximum(ChineseCalendar.DAY_OF_MONTH) else null
    }

    override fun toSolar(lunarYear: Int, month: Int, day: Int, isLeapMonth: Boolean): LocalDate =
        Instant.ofEpochMilli(calendarAt(lunarYear, month, day, isLeapMonth).timeInMillis).atZone(ZoneOffset.UTC).toLocalDate()

    data class Lunar(val month: Int, val day: Int, val leap: Boolean)

    fun fromSolar(date: LocalDate): Lunar {
        val cal = ChineseCalendar(utc)
        cal.timeInMillis = millisOf(date)
        return Lunar(cal.get(ChineseCalendar.MONTH) + 1, cal.get(ChineseCalendar.DAY_OF_MONTH), cal.get(ChineseCalendar.IS_LEAP_MONTH) == 1)
    }
}

/** Chinese names of lunar months and days, e.g. "腊月" / "初八". */
object LunarText {
    private val months = listOf("正", "二", "三", "四", "五", "六", "七", "八", "九", "十", "冬", "腊")
    private val digits = listOf("一", "二", "三", "四", "五", "六", "七", "八", "九", "十")

    fun month(month: Int, leap: Boolean = false): String = (if (leap) "闰" else "") + months[month - 1] + "月"

    fun day(day: Int): String = when {
        day == 10 -> "初十"
        day == 20 -> "二十"
        day == 30 -> "三十"
        day < 10 -> "初" + digits[day - 1]
        day < 20 -> "十" + digits[day - 11]
        else -> "廿" + digits[day - 21]
    }

    fun full(month: Int, day: Int, leap: Boolean = false) = month(month, leap) + day(day)
}
