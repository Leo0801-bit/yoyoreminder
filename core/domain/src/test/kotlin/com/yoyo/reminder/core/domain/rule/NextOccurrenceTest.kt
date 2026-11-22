package com.yoyo.reminder.core.domain.rule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** nextOccurrence must agree with a brute-force expansion from DTSTART (PRD 3.3). */
class NextOccurrenceTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val start = LocalDateTime.of(2026, 12, 1, 8, 30)

    private val rules = listOf(
        "FREQ=DAILY;INTERVAL=3",
        "FREQ=WEEKLY;BYDAY=MO,TH",
        "FREQ=WEEKLY;INTERVAL=2;BYDAY=SA",
        "FREQ=MONTHLY;BYMONTHDAY=-1",
        "FREQ=MONTHLY;BYMONTHDAY=31",
        "FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1",
        "FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=29",
        "FREQ=DAILY;COUNT=40",
        "FREQ=WEEKLY;UNTIL=20270601T000000",
    )

    @Test
    fun agreesWithBruteForceForManyProbes() {
        for ((i, text) in rules.withIndex()) {
            val series = RecurrenceSeries(RRuleParser.parse(text), start, zone)
            // The reference list must reach well past the last probe (a leap day can be 4 years away).
            val brute = series.sequenceFrom().takeWhile { it.year <= 2040 }.map { TimeResolution.resolve(it, zone).instant }.toList()
            val finder = NextOccurrenceFinder()
            var probe = Instant.parse("2026-11-20T00:00:00Z")
            val end = Instant.parse("2030-12-31T00:00:00Z")
            while (probe.isBefore(end)) {
                val expected = brute.firstOrNull { it.isAfter(probe) }
                assertEquals("rule $text after $probe", expected, finder.next("r$i", series, probe))
                probe = probe.plusSeconds(37L * 3600 + 11)
            }
        }
    }

    @Test
    fun exactOccurrenceInstantReturnsTheFollowingOne() {
        val series = RecurrenceSeries(RRuleParser.parse("FREQ=DAILY"), start, zone)
        val at = TimeResolution.resolve(start, zone).instant
        assertEquals(at.plusSeconds(86_400), NextOccurrenceFinder().next("r", series, at))
    }

    @Test
    fun cacheIsHitAndInvalidated() {
        val series = RecurrenceSeries(RRuleParser.parse("FREQ=DAILY"), start, zone)
        val finder = NextOccurrenceFinder()
        val probe = Instant.parse("2027-01-10T01:00:00Z")
        finder.next("r", series, probe)
        finder.next("r", series, probe.plusSeconds(60))
        assertEquals(1, finder.cacheHits)
        finder.invalidate("r")
        finder.next("r", series, probe)
        assertEquals(1, finder.cacheHits)
        finder.next("r", series, probe)
        assertEquals(2, finder.cacheHits)
        finder.invalidateAll()
        finder.next("r", series, probe)
        assertEquals(2, finder.cacheHits)
    }

    @Test
    fun finishedSeriesReturnsNull() {
        val series = RecurrenceSeries(RRuleParser.parse("FREQ=DAILY;COUNT=2"), start, zone)
        assertNull(NextOccurrenceFinder().next("r", series, Instant.parse("2026-12-05T00:00:00Z")))
    }

    @Test
    fun farFutureProbeDoesNotExpandFromStart() {
        val series = RecurrenceSeries(RRuleParser.parse("FREQ=DAILY"), start, zone)
        val t0 = System.nanoTime()
        val next = NextOccurrenceFinder().next("r", series, Instant.parse("2150-01-01T00:00:00Z"))
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(Instant.parse("2150-01-01T00:30:00Z"), next)
        assertTrue("took $ms ms", ms < 500)
    }
}
