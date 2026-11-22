package com.yoyo.reminder.core.domain.holiday

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class SolarTermsTest {
    /**
     * Hong Kong Observatory, Gregorian–lunar calendar conversion tables (www.hko.gov.hk/tc/gts/time/calendar/text/files/
     * T2025c.txt … T2035c.txt), solar-term column, Hong Kong time = UTC+8 like Beijing time. Copied, not computed.
     */
    private val hko = mapOf(
        2025 to "01-05 01-20 02-03 02-18 03-05 03-20 04-04 04-20 05-05 05-21 06-05 06-21 07-07 07-22 08-07 08-23 09-07 09-23 10-08 10-23 11-07 11-22 12-07 12-21",
        2026 to "01-05 01-20 02-04 02-18 03-05 03-20 04-05 04-20 05-05 05-21 06-05 06-21 07-07 07-23 08-07 08-23 09-07 09-23 10-08 10-23 11-07 11-22 12-07 12-22",
        2027 to "01-05 01-20 02-04 02-19 03-06 03-21 04-05 04-20 05-06 05-21 06-06 06-21 07-07 07-23 08-08 08-23 09-08 09-23 10-08 10-23 11-07 11-22 12-07 12-22",
        2028 to "01-06 01-20 02-04 02-19 03-05 03-20 04-04 04-19 05-05 05-20 06-05 06-21 07-06 07-22 08-07 08-22 09-07 09-22 10-08 10-23 11-07 11-22 12-06 12-21",
        2029 to "01-05 01-20 02-03 02-18 03-05 03-20 04-04 04-20 05-05 05-21 06-05 06-21 07-07 07-22 08-07 08-23 09-07 09-23 10-08 10-23 11-07 11-22 12-07 12-21",
        2030 to "01-05 01-20 02-04 02-18 03-05 03-20 04-05 04-20 05-05 05-21 06-05 06-21 07-07 07-23 08-07 08-23 09-07 09-23 10-08 10-23 11-07 11-22 12-07 12-22",
        2031 to "01-05 01-20 02-04 02-19 03-06 03-21 04-05 04-20 05-06 05-21 06-06 06-21 07-07 07-23 08-08 08-23 09-08 09-23 10-08 10-23 11-07 11-22 12-07 12-22",
        2032 to "01-06 01-20 02-04 02-19 03-05 03-20 04-04 04-19 05-05 05-20 06-05 06-21 07-06 07-22 08-07 08-22 09-07 09-22 10-08 10-23 11-07 11-22 12-06 12-21",
        2033 to "01-05 01-20 02-03 02-18 03-05 03-20 04-04 04-20 05-05 05-21 06-05 06-21 07-07 07-22 08-07 08-23 09-07 09-23 10-08 10-23 11-07 11-22 12-07 12-21",
        2034 to "01-05 01-20 02-04 02-18 03-05 03-20 04-05 04-20 05-05 05-21 06-05 06-21 07-07 07-23 08-07 08-23 09-07 09-23 10-08 10-23 11-07 11-22 12-07 12-22",
        2035 to "01-05 01-20 02-04 02-19 03-06 03-21 04-05 04-20 05-05 05-21 06-06 06-21 07-07 07-23 08-07 08-23 09-08 09-23 10-08 10-23 11-07 11-22 12-07 12-22",
    )

    @Test
    fun everyTermOf2025To2035MatchesTheHongKongObservatoryTables() {
        val mismatches = ArrayList<String>()
        for ((year, line) in hko) {
            val expected = line.split(" ").map { LocalDate.parse("$year-$it") }
            val actual = SolarTerms.of(year)!!
            assertEquals(24, actual.size)
            actual.forEachIndexed { i, t -> if (t.dateBeijing != expected[i]) mismatches += "$year ${t.name}: ${t.dateBeijing} (HKO ${expected[i]}, ${t.instant})" }
        }
        assertTrue(mismatches.joinToString("\n"), mismatches.isEmpty())
    }

    @Test
    fun equinoxesAndSolsticesLandWithinAMinuteOrTwoOfThePublishedInstants() {
        // USNO "Earth's Seasons" 2025 (UTC, rounded to the minute).
        val published = mapOf("春分" to "2025-03-20T09:01:00Z", "夏至" to "2025-06-21T02:42:00Z", "秋分" to "2025-09-22T18:19:00Z", "冬至" to "2025-12-21T15:03:00Z")
        val terms = SolarTerms.of(2025)!!.associateBy { it.name }
        for ((name, at) in published) {
            val off = Duration.between(Instant.parse(at), terms.getValue(name).instant).abs()
            assertTrue("$name off by $off", off <= Duration.ofMinutes(2))
        }
    }

    @Test
    fun termsAreInOrderFifteenDegreesApartAndStartTheYearWithXiaohan() {
        val terms = SolarTerms.of(2026)!!
        assertEquals(SolarTerms.NAMES, terms.map { it.name })
        assertEquals(285, terms.first().longitudeDeg)
        assertEquals(270, terms.last().longitudeDeg)
        terms.zipWithNext().forEach { (a, b) -> assertTrue(b.instant.isAfter(a.instant)) }
        terms.forEach { assertTrue(it.dateBeijing.year == 2026) }
    }

    @Test
    fun yearsOutsideTheSupportedRangeAreNotExtrapolated() {
        assertNull(SolarTerms.of(SolarTerms.MIN_YEAR - 1))
        assertNull(SolarTerms.of(SolarTerms.MAX_YEAR + 1))
        assertEquals(24, SolarTerms.datesOf(SolarTerms.MAX_YEAR)!!.size)
    }

    @Test
    fun aHolidaySourceWithTermsReportsThemAsAvailable() {
        val pkg = HolidayPackage("test", emptyMap())
        val items = HolidayCalendarSource(pkg, null, SolarTerms::datesOf).itemsOf(2026)
        assertTrue(items.solarTermsAvailable)
        val terms = items.occurrences.filter { it.category == com.yoyo.reminder.core.model.HolidayCategory.SOLAR_TERM }
        assertEquals(24, terms.size)
        assertEquals(LocalDate.of(2026, 12, 22), terms.single { it.name == "冬至" }.dateLocal)
        assertTrue(!HolidayCalendarSource(pkg, null, SolarTerms::datesOf).itemsOf(1899).solarTermsAvailable)
    }
}
