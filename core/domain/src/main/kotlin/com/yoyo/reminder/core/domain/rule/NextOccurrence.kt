package com.yoyo.reminder.core.domain.rule

import java.time.Instant
import java.time.LocalDate

/**
 * nextOccurrence(rule, after) of PRD 3.3: jump straight to the period that contains [after]
 * instead of expanding from DTSTART, binary-search inside the period, and memoise the answer in
 * an LRU cache keyed by ruleId + the local date of [after]. COUNT rules must be counted from
 * DTSTART, so they are scanned linearly (COUNT bounds the work).
 */
class NextOccurrenceFinder(private val cacheSize: Int = 256) {
    private data class Key(val ruleId: String, val date: LocalDate)

    /** Occurrence instants from the start of a day up to and including the first one after that day. */
    private class DayWindow(val instants: List<Instant>, val endsAfterDay: Boolean)

    private val cache = object : LinkedHashMap<Key, DayWindow>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, DayWindow>?): Boolean = size > cacheSize
    }

    var cacheHits: Int = 0
        private set

    fun next(ruleId: String, series: RecurrenceSeries, after: Instant): Instant? {
        val day = after.atZone(series.zone).toLocalDate()
        val key = Key(ruleId, day)
        val window = cache[key]?.also { cacheHits++ } ?: computeWindow(series, day).also { cache[key] = it }
        val found = window.instants.binarySearch(after)
        val idx = if (found >= 0) found + 1 else -(found + 1)
        window.instants.getOrNull(idx)?.let { return it }
        // Nothing left in the cached window: either the series ended or [after] is past the window.
        return if (window.endsAfterDay) computeAfter(series, after) else null
    }

    /** Edit of a rule (PRD 3.3). */
    fun invalidate(ruleId: String) {
        cache.keys.removeAll { it.ruleId == ruleId }
    }

    /** Time-zone change or system time change (PRD 3.3). */
    fun invalidateAll() = cache.clear()

    private fun computeWindow(series: RecurrenceSeries, day: LocalDate): DayWindow {
        val startOfDay = day.atStartOfDay()
        val endOfDay = day.plusDays(1).atStartOfDay()
        val out = ArrayList<Instant>()
        for (o in occurrencesFrom(series, day)) {
            if (o.isBefore(startOfDay)) continue
            out += TimeResolution.resolve(o, series.zone).instant
            if (!o.isBefore(endOfDay)) return DayWindow(out, true)
        }
        return DayWindow(out, false)
    }

    private fun computeAfter(series: RecurrenceSeries, after: Instant): Instant? {
        val day = after.atZone(series.zone).toLocalDate()
        for (o in occurrencesFrom(series, day)) {
            val instant = TimeResolution.resolve(o, series.zone).instant
            if (instant.isAfter(after)) return instant
        }
        return null
    }

    private fun occurrencesFrom(series: RecurrenceSeries, day: LocalDate): Sequence<java.time.LocalDateTime> {
        if (series.rule.count != null) return series.sequenceFrom(0)
        // Start one period early so a period that began on the previous day is not missed.
        val p = maxOf(0L, series.periodIndexFor(day) - 1)
        return series.sequenceFrom(p)
    }
}
