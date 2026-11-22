package com.yoyo.reminder.core.domain.holiday

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class HolidayPackageTest {
    private val pkg = BuiltInHolidays.load()

    @Test
    fun builtInPackageVerifiesAndCovers2026And2027() {
        assertTrue(HolidayPackageCodec.verify(BuiltInHolidays.bytes(), BuiltInHolidays.SHA256))
        assertEquals(setOf(2026, 2027), pkg.years.keys)
    }

    /** Values from the State Council notice of 2026-11-05 (plan W1-07, W2-02 exit). */
    @Test
    fun matchesOfficial2027Schedule() {
        val y = pkg.year(2027)!!
        val spring = y.periods.single { it.name == "春节" }
        assertEquals(LocalDate.of(2027, 2, 5), spring.startLocal)
        assertEquals(LocalDate.of(2027, 2, 13), spring.endLocal)
        assertTrue(LocalDate.of(2027, 1, 31) in y.shiftedWorkdaysLocal)
        assertTrue(LocalDate.of(2027, 2, 14) in y.shiftedWorkdaysLocal)
        val newYear = y.periods.single { it.name == "元旦" }
        assertEquals(LocalDate.of(2027, 1, 1), newYear.startLocal)
        assertEquals(LocalDate.of(2027, 1, 3), newYear.endLocal)
        assertEquals(7, y.periods.size)
    }

    /** Data integrity: every shifted workday is a weekend day and outside every holiday. */
    @Test
    fun shiftedWorkdaysAreWeekendDaysOutsideHolidays() {
        for (y in pkg.years.values) {
            assertFalse(y.shiftedWorkdaysLocal.isEmpty())
            for (w in y.shiftedWorkdaysLocal) {
                assertTrue("$w should be a weekend day", w.dayOfWeek == DayOfWeek.SATURDAY || w.dayOfWeek == DayOfWeek.SUNDAY)
                assertTrue(y.periods.none { w in it })
            }
        }
    }

    @Test
    fun tamperedRemotePackageFallsBackToBuiltIn() {
        val remote = BuiltInHolidays.bytes().toString(Charsets.UTF_8).replace("2027-02-13", "2027-02-12").toByteArray()
        val result = HolidayPackageSelector.select(remote, BuiltInHolidays.SHA256)
        assertTrue(result is PackageLoadResult.FellBackToBuiltIn)
        assertEquals(LocalDate.of(2027, 2, 13), result.pkg.year(2027)!!.periods.single { it.name == "春节" }.endLocal)
    }

    @Test
    fun malformedRemotePackageWithValidChecksumFallsBack() {
        val remote = """{"version":"x","years":[{"year":2028,"holidays":[],"workdays":["2027-01-01"]}]}""".toByteArray()
        val result = HolidayPackageSelector.select(remote, HolidayPackageCodec.sha256Hex(remote))
        assertTrue(result is PackageLoadResult.FellBackToBuiltIn)
    }

    @Test
    fun validRemotePackageAddsYearAndOnlyThatYearChanges() {
        val remote = """{"version":"2028.1","years":[{"year":2028,"holidays":[{"name":"元旦","start":"2028-01-01","end":"2028-01-03"}],"workdays":[]}]}""".toByteArray()
        val result = HolidayPackageSelector.select(remote, HolidayPackageCodec.sha256Hex(remote))
        assertTrue(result is PackageLoadResult.Loaded)
        assertEquals(setOf(2026, 2027, 2028), result.pkg.years.keys)
        assertEquals(setOf(2028), HolidayPackageSelector.changedYears(pkg, result.pkg))
    }
}
