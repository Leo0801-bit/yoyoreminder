package com.yoyo.reminder.core.domain.rule

import com.yoyo.reminder.core.model.time.TimeConstants
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * A recurring series expanded in wall-clock time, following the six steps of PRD 3.1:
 * parse, generate per period, filter BYMONTH -> BYMONTHDAY -> BYDAY, order and apply BYSETPOS,
 * truncate by COUNT / UNTIL, and cap the expansion. Boundary rules of PRD 3.2 fall out of the
 * filters: a 31st or a 29 February that does not exist in a period simply yields nothing.
 */
class RecurrenceSeries(
    val rule: RRule,
    val dtStartLocal: LocalDateTime,
    val zone: ZoneId,
    val exDatesLocal: Set<LocalDateTime> = emptySet(),
) {
    private val byMonth: List<Int>
    private val byMonthDay: List<Int>
    private val byDay: List<WeekdayNum>

    init {
        val start = dtStartLocal.toLocalDate()
        var months = rule.byMonth
        var monthDays = rule.byMonthDay
        var days = rule.byDay
        when (rule.freq) {
            Freq.DAILY -> Unit
            Freq.WEEKLY -> if (days.isEmpty()) days = listOf(WeekdayNum(0, start.dayOfWeek))
            Freq.MONTHLY -> if (days.isEmpty() && monthDays.isEmpty()) monthDays = listOf(start.dayOfMonth)
            Freq.YEARLY -> if (days.isEmpty() && monthDays.isEmpty()) {
                if (months.isEmpty()) months = listOf(start.monthValue)
                monthDays = listOf(start.dayOfMonth)
            }
        }
        byMonth = months
        byMonthDay = monthDays
        byDay = days
    }

    private val untilLocal: LocalDateTime? = rule.untilIn(zone)
    private val weekStart0: LocalDate = dtStartLocal.toLocalDate().with(TemporalAdjusters.previousOrSame(rule.wkst))
    private val month0: YearMonth = YearMonth.from(dtStartLocal)

    /** Index of the period that contains [date]; never negative. */
    fun periodIndexFor(date: LocalDate): Long {
        val raw = when (rule.freq) {
            Freq.DAILY -> ChronoUnit.DAYS.between(dtStartLocal.toLocalDate(), date)
            Freq.WEEKLY -> ChronoUnit.WEEKS.between(weekStart0, date.with(TemporalAdjusters.previousOrSame(rule.wkst)))
            Freq.MONTHLY -> ChronoUnit.MONTHS.between(month0, YearMonth.from(date))
            Freq.YEARLY -> (date.year - dtStartLocal.year).toLong()
        }
        return maxOf(0L, Math.floorDiv(raw, rule.interval.toLong()))
    }

    /** First day of period [p]; used to stop scanning past a bound. */
    fun periodStart(p: Long): LocalDate {
        val step = p * rule.interval
        return when (rule.freq) {
            Freq.DAILY -> dtStartLocal.toLocalDate().plusDays(step)
            Freq.WEEKLY -> weekStart0.plusWeeks(step)
            Freq.MONTHLY -> month0.plusMonths(step).atDay(1)
            Freq.YEARLY -> LocalDate.of(dtStartLocal.year, 1, 1).plusYears(step)
        }
    }

    /** Steps 2–4 for one period: candidates, filters, ordering, BYSETPOS; only values at or after DTSTART. */
    fun periodOccurrences(p: Long): List<LocalDateTime> {
        val start = periodStart(p)
        val candidates: List<LocalDate> = when (rule.freq) {
            Freq.DAILY -> listOf(start)
            Freq.WEEKLY -> (0L until TimeConstants.DAYS_PER_WEEK).map { start.plusDays(it) }
            Freq.MONTHLY -> (0 until start.lengthOfMonth()).map { start.plusDays(it.toLong()) }
            Freq.YEARLY -> (0 until Year.of(start.year).length()).map { start.plusDays(it.toLong()) }
        }
        val filtered = candidates
            .filter { byMonth.isEmpty() || it.monthValue in byMonth }
            .filter { d -> byMonthDay.isEmpty() || byMonthDay.any { matchesMonthDay(d, it) } }
            .filter { d -> byDay.isEmpty() || byDay.any { matchesDay(d, it) } }
            .sorted()
        val positioned = if (rule.bySetPos.isEmpty()) filtered else {
            rule.bySetPos.mapNotNull { pos ->
                val idx = if (pos > 0) pos - 1 else filtered.size + pos
                filtered.getOrNull(idx)
            }.distinct().sorted()
        }
        val time = dtStartLocal.toLocalTime()
        return positioned.map { it.atTime(time) }.filter { !it.isBefore(dtStartLocal) }
    }

    /**
     * All occurrences from DTSTART on, with COUNT, UNTIL and EXDATE applied (step 5). COUNT counts
     * occurrences before EXDATE removes them (RFC 5545). Stops after [MAX_EMPTY_PERIODS] periods in a
     * row produce nothing, so impossible rules (e.g. 30 February) terminate.
     */
    fun sequenceFrom(firstPeriod: Long = 0): Sequence<LocalDateTime> = sequence {
        require(rule.count == null || firstPeriod == 0L) { "COUNT rules must be scanned from the first period" }
        var emitted = 0
        var empty = 0
        var p = firstPeriod
        while (true) {
            if (periodStart(p).year > MAX_YEAR) return@sequence
            val occ = periodOccurrences(p)
            if (occ.isEmpty()) {
                empty++
                if (empty > MAX_EMPTY_PERIODS) return@sequence
            } else {
                empty = 0
                for (o in occ) {
                    if (untilLocal != null && o.isAfter(untilLocal)) return@sequence
                    if (rule.count != null && emitted >= rule.count) return@sequence
                    emitted++
                    if (o !in exDatesLocal) yield(o)
                }
            }
            p++
        }
    }

    private fun matchesMonthDay(d: LocalDate, n: Int): Boolean =
        if (n > 0) d.dayOfMonth == n else d.dayOfMonth == d.lengthOfMonth() + n + 1

    private fun matchesDay(d: LocalDate, w: WeekdayNum): Boolean {
        if (d.dayOfWeek != w.day) return false
        if (w.ordinal == 0) return true
        val monthScope = rule.freq == Freq.MONTHLY || byMonth.isNotEmpty()
        return d == if (monthScope) nthInMonth(d, w) else nthInYear(d.year, w)
    }

    private fun nthInMonth(d: LocalDate, w: WeekdayNum): LocalDate? {
        val candidate = d.with(TemporalAdjusters.dayOfWeekInMonth(w.ordinal, w.day))
        return candidate.takeIf { it.month == d.month }
    }

    private fun nthInYear(year: Int, w: WeekdayNum): LocalDate? {
        val candidate = if (w.ordinal > 0) {
            LocalDate.of(year, 1, 1).with(TemporalAdjusters.nextOrSame(w.day)).plusWeeks((w.ordinal - 1).toLong())
        } else {
            LocalDate.of(year, 12, 31).with(TemporalAdjusters.previousOrSame(w.day)).minusWeeks((-w.ordinal - 1).toLong())
        }
        return candidate.takeIf { it.year == year }
    }

    companion object {
        const val MAX_EMPTY_PERIODS = 400
        const val MAX_YEAR = 2200
    }
}

enum class TruncatedBy { NONE, INSTANCES, MONTHS }

data class Expansion(val occurrencesLocal: List<LocalDateTime>, val truncatedBy: TruncatedBy)

/** Step 6: one expansion yields at most 500 instances or 12 months, whichever comes first. */
object RecurrenceExpander {
    fun expand(
        series: RecurrenceSeries,
        fromLocal: LocalDateTime,
        maxInstances: Int = TimeConstants.EXPANSION_MAX_INSTANCES,
        maxMonths: Long = TimeConstants.EXPANSION_MAX_MONTHS,
    ): Expansion {
        val windowEnd = fromLocal.plusMonths(maxMonths)
        val firstPeriod = if (series.rule.count == null) series.periodIndexFor(fromLocal.toLocalDate()) else 0L
        val out = ArrayList<LocalDateTime>()
        for (o in series.sequenceFrom(firstPeriod)) {
            if (o.isBefore(fromLocal)) continue
            if (!o.isBefore(windowEnd)) return Expansion(out, TruncatedBy.MONTHS)
            if (out.size == maxInstances) return Expansion(out, TruncatedBy.INSTANCES)
            out += o
        }
        return Expansion(out, TruncatedBy.NONE)
    }
}

/** Saturday and Sunday; the fallback weekend when no holiday data exists (PRD 3.5). */
val WEEKEND: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
