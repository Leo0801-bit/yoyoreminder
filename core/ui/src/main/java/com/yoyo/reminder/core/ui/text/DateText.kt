package com.yoyo.reminder.core.ui.text

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.yoyo.reminder.core.ui.R
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Whether China-Mainland specific UI (lunar calendar, 24 solar terms, shifted workdays, 教务导课, ICP number) is shown. */
val LocalChinaFeatures = compositionLocalOf { true }

/** Effective first day of week in calendar views (SUNDAY in US/Americas, MONDAY in China/Europe by default). */
val LocalWeekStart = compositionLocalOf { DayOfWeek.MONDAY }

@Composable
@ReadOnlyComposable
fun isSystem24Hour(): Boolean = DateFormat.is24HourFormat(LocalContext.current)

/** Date and time wording from string resources (PRD 1.6: no hard-coded strings). Usable outside Compose. */
class DateText(
    private val res: Resources,
    val is24Hour: Boolean = true,
) {
    private val locale: Locale
        get() = res.configuration.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()

    fun time(t: LocalTime): String =
        if (is24Hour) {
            res.getString(R.string.fmt_time, t.hour, t.minute)
        } else {
            DateTimeFormatter.ofPattern("h:mm a", locale).format(t)
        }

    fun time(t: LocalDateTime): String = time(t.toLocalTime())
    fun md(d: LocalDate): String = res.getString(R.string.fmt_month_day, d.monthValue, d.dayOfMonth)
    fun ymd(d: LocalDate): String = res.getString(R.string.fmt_year_month_day, d.year, d.monthValue, d.dayOfMonth)
    fun weekday(d: DayOfWeek): String = res.getStringArray(R.array.weekday_names)[d.value - 1]
    fun weekdayShort(d: DayOfWeek): String = res.getStringArray(R.array.weekday_short)[d.value - 1]
    fun mdw(d: LocalDate): String = res.getString(R.string.fmt_month_day_weekday, d.monthValue, d.dayOfMonth, weekday(d.dayOfWeek))

    fun relativeDay(d: LocalDate, today: LocalDate): String = when (ChronoUnit.DAYS.between(today, d)) {
        0L -> res.getString(R.string.day_today)
        1L -> res.getString(R.string.day_tomorrow)
        2L -> res.getString(R.string.day_after_tomorrow)
        -1L -> res.getString(R.string.day_yesterday)
        else -> if (d.year == today.year) mdw(d) else ymd(d)
    }

    fun offset(minutes: Long): String = when {
        minutes == 0L -> res.getString(R.string.offset_on_time)
        minutes % MINUTES_PER_DAY == 0L -> res.getString(R.string.offset_days, minutes / MINUTES_PER_DAY)
        minutes % MINUTES_PER_HOUR == 0L -> res.getString(R.string.offset_hours, minutes / MINUTES_PER_HOUR)
        else -> res.getString(R.string.offset_minutes, minutes)
    }

    companion object {
        private const val MINUTES_PER_HOUR = 60L
        private const val MINUTES_PER_DAY = 60L * 24
    }
}

@Composable
@ReadOnlyComposable
fun dateText(): DateText {
    val ctx = LocalContext.current
    return DateText(ctx.resources, DateFormat.is24HourFormat(ctx))
}
