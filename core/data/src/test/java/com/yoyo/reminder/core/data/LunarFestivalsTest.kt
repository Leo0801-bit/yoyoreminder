package com.yoyo.reminder.core.data

import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.lunar.IcuLunarCalendar
import com.yoyo.reminder.core.model.HolidayCategory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/** Traditional (lunar) festivals through the real ICU Chinese calendar, as the app wires them. */
@RunWith(RobolectricTestRunner::class)
class LunarFestivalsTest {
    private val agenda = Agenda(IcuLunarCalendar)

    private fun traditional(year: Int) =
        agenda.holidaysOf(year).filter { it.category == HolidayCategory.TRADITIONAL }.associate { it.name to it.dateLocal }

    @Test
    fun lunarFestivalsOf2026() {
        val t = traditional(2026)
        assertEquals(LocalDate.of(2026, 2, 17), t["春节"])
        assertEquals(LocalDate.of(2026, 8, 19), t["七夕"])
        assertEquals(LocalDate.of(2026, 9, 25), t["中秋节"])
    }

    @Test
    fun everyLunarFestivalLandsInItsYear() {
        // 16 festivals a year (寒食节 included); the 腊月 ones of a lunar year fall in January / February of the next.
        for (year in 2024..2030) assertEquals("year $year", 16, traditional(year).size)
        assertEquals(LocalDate.of(2027, 1, 15), traditional(2027)["腊八节"])
    }

    @Test
    fun lunarToSolarRoundTrips() {
        for (y in 2024..2030) {
            val d = IcuLunarCalendar.toSolar(y, 8, 15, false)
            assertEquals(y, d.year)
            val back = IcuLunarCalendar.fromSolar(d)
            assertEquals(8 to 15, back.month to back.day)
        }
    }
}
