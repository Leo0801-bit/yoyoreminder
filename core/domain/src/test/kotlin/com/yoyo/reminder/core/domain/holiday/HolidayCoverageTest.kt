package com.yoyo.reminder.core.domain.holiday

import com.yoyo.reminder.core.domain.lunar.TableLunarCalendar
import com.yoyo.reminder.core.model.HolidayCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** The festival set is built into the domain (no OEM calendar provider), so every Android phone gets the same items. */
class HolidayCoverageTest {
    private val empty = HolidayPackage("test", emptyMap())

    private fun on(year: Int, name: String, source: HolidayCalendarSource = HolidayCalendarSource(empty, null, SolarTerms::datesOf)) =
        source.itemsOf(year).occurrences.single { it.name == name }

    @Test
    fun weekdayFestivalsFallOnTheRightSunday() {
        assertEquals(LocalDate.of(2026, 5, 10), on(2026, "母亲节").dateLocal) // 2nd Sunday of May
        assertEquals(LocalDate.of(2026, 6, 21), on(2026, "父亲节").dateLocal) // 3rd Sunday of June
        assertEquals(LocalDate.of(2026, 11, 26), on(2026, "感恩节").dateLocal) // 4th Thursday of November
        assertEquals(LocalDate.of(2027, 5, 9), on(2027, "母亲节").dateLocal)
        assertEquals(LocalDate.of(2027, 6, 20), on(2027, "父亲节").dateLocal)
        assertEquals(LocalDate.of(2027, 11, 25), on(2027, "感恩节").dateLocal)
    }

    @Test
    fun commonFixedDateFestivalsArePresent() {
        val names = HolidayCalendarSource(empty, null).itemsOf(2026).occurrences.filter { it.category == HolidayCategory.SOLAR }.map { it.name }.toSet()
        for (n in listOf("情人节", "妇女节", "植树节", "愚人节", "护士节", "儿童节", "建党节", "建军节", "教师节", "万圣节", "平安夜", "圣诞节")) {
            assertTrue("$n missing", n in names)
        }
        assertEquals(LocalDate.of(2026, 8, 1), on(2026, "建军节").dateLocal)
        assertEquals(LocalDate.of(2026, 12, 25), on(2026, "圣诞节").dateLocal)
    }

    @Test
    fun coldFoodFestivalIsTheDayBeforeQingmingAndNeedsTermDates() {
        assertEquals(LocalDate.of(2026, 4, 4), on(2026, "寒食节").dateLocal) // 清明 2026-04-05 (HKO)
        assertEquals(LocalDate.of(2027, 4, 4), on(2027, "寒食节").dateLocal) // 清明 2027-04-05 (HKO)
        assertTrue(HolidayCalendarSource(empty, null).itemsOf(2026).occurrences.none { it.name == "寒食节" })
    }

    @Test
    fun addedTraditionalFestivalsComeFromTheLunarCalendarOncePerYear() {
        val cal = TableLunarCalendar()
        val source = HolidayCalendarSource(empty, cal)
        val items = source.itemsOf(2025).occurrences.filter { it.category == HolidayCategory.TRADITIONAL }
        assertEquals(items.map { it.name }.toSet().size, items.size)
        assertEquals(cal.toSolar(2025, 2, 2, false), items.single { it.name == "龙抬头" }.dateLocal)
        assertEquals(cal.toSolar(2025, 7, 15, false), items.single { it.name == "中元节" }.dateLocal)
        assertEquals(cal.toSolar(2025, 10, 1, false), items.single { it.name == "寒衣节" }.dateLocal)
    }
}
