package com.yoyo.reminder.core.domain.holiday

import com.yoyo.reminder.core.domain.delivery.RebuildDiff
import com.yoyo.reminder.core.domain.lunar.TableLunarCalendar
import com.yoyo.reminder.core.model.HolidayCategory
import com.yoyo.reminder.core.model.HolidayRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class HolidayRemindersTest {
    private val pkg = BuiltInHolidays.load()
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun defaultsAreOffUntilOneClickEnableWhichLeavesSolarTermsOff() {
        val initial = HolidayDefaults.initial()
        assertTrue(initial.values.none { it.enabled })
        assertEquals(LocalTime.of(7, 0), initial.getValue(HolidayCategory.LEGAL).fireTimeLocal)
        assertEquals(listOf(1, 0), initial.getValue(HolidayCategory.LEGAL).leadDays)
        assertEquals(LocalTime.of(7, 0), initial.getValue(HolidayCategory.WORKDAY_SHIFT).fireTimeLocal)
        assertEquals(LocalTime.of(9, 0), initial.getValue(HolidayCategory.TRADITIONAL).fireTimeLocal)
        val on = HolidayDefaults.oneClickEnable(initial)
        assertEquals(setOf(HolidayCategory.LEGAL, HolidayCategory.WORKDAY_SHIFT, HolidayCategory.TRADITIONAL, HolidayCategory.SOLAR), on.filterValues { it.enabled }.keys)
    }

    @Test
    fun leadDaysAreLimitedToThirty() {
        CategorySetting(HolidayCategory.LEGAL, true, listOf(30, 3, 0), LocalTime.of(7, 0))
        try {
            CategorySetting(HolidayCategory.LEGAL, true, listOf(31), LocalTime.of(7, 0))
            fail("31 days must be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun yearItemsUseFirstDayOfEachHolidayAndDeduplicateSolarFestivals() {
        val items = HolidayCalendarSource(pkg, lunar = null).itemsOf(2027)
        val legal = items.occurrences.filter { it.category == HolidayCategory.LEGAL }
        assertEquals(7, legal.size)
        assertEquals(LocalDate.of(2027, 2, 5), legal.single { it.name == "春节" }.dateLocal)
        assertEquals(
            listOf(LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 14), LocalDate.of(2027, 5, 8), LocalDate.of(2027, 9, 26), LocalDate.of(2027, 10, 9)),
            items.occurrences.filter { it.category == HolidayCategory.WORKDAY_SHIFT }.map { it.dateLocal },
        )
        val solarNames = items.occurrences.filter { it.category == HolidayCategory.SOLAR }.map { it.name }
        assertTrue("妇女节" in solarNames && "教师节" in solarNames)
        assertFalse("元旦" in solarNames || "劳动节" in solarNames || "国庆节" in solarNames)
        assertFalse(items.solarTermsAvailable)
        assertFalse(items.traditionalAvailable)
    }

    /** A5 for festivals: in a year with a leap month every traditional festival appears exactly once. */
    @Test
    fun traditionalFestivalsComeOnceEvenInALeapYear() {
        val cal = TableLunarCalendar()
        val items = HolidayCalendarSource(pkg, cal).itemsOf(2025).occurrences.filter { it.category == HolidayCategory.TRADITIONAL }
        assertEquals(items.map { it.name }.toSet().size, items.size)
        assertEquals(LocalDate.of(2025, 1, 29), items.single { it.name == "春节" }.dateLocal)
        assertEquals(LocalDate.of(2025, 1, 28), items.single { it.name == "除夕" }.dateLocal)
        assertEquals(cal.toSolar(2025, 7, 7, false), items.single { it.name == "七夕" }.dateLocal)
    }

    /** A4: Spring Festival reminded three days ahead across the year boundary. */
    @Test
    fun springFestivalThreeDaysAheadAcrossTheYear() {
        val settings = HolidayDefaults.oneClickEnable(HolidayDefaults.initial()).toMutableMap()
        settings[HolidayCategory.LEGAL] = settings.getValue(HolidayCategory.LEGAL).copy(leadDays = listOf(3, 0))
        val items = HolidayCalendarSource(pkg, null).itemsOf(2027).occurrences
        val plan = HolidayReminderPlanner.plan(items, "guest", settings, emptySet(), Instant.parse("2026-12-20T00:00:00Z"), zone, true, 35)
        val spring = plan.filter { it.sourceId.startsWith("LEGAL:春节") }.map { it.scheduledAt }
        assertEquals(listOf(Instant.parse("2027-02-01T23:00:00Z"), Instant.parse("2027-02-04T23:00:00Z")), spring)
        val shifted = plan.first { it.sourceId.startsWith("WORKDAY_SHIFT") }
        assertEquals(Instant.parse("2027-01-30T23:00:00Z"), shifted.scheduledAt) // 07:00 on Sunday 31 January
    }

    @Test
    fun userDisabledItemsAndDisabledCategoriesProduceNothing() {
        val settings = HolidayDefaults.oneClickEnable(HolidayDefaults.initial())
        val items = HolidayCalendarSource(pkg, null).itemsOf(2027).occurrences
        val now = Instant.parse("2026-12-20T00:00:00Z")
        val all = HolidayReminderPlanner.plan(items, "guest", settings, emptySet(), now, zone, true, 35)
        val withoutSpring = HolidayReminderPlanner.plan(items, "guest", settings, setOf("LEGAL:春节"), now, zone, true, 35)
        assertEquals(all.size - 2, withoutSpring.size)
        assertTrue(HolidayReminderPlanner.plan(items, "guest", HolidayDefaults.initial(), emptySet(), now, zone, true, 35).isEmpty())
    }

    @Test
    fun reimportKeepsUserChoices() {
        val t = Instant.parse("2026-06-01T00:00:00Z")
        fun rule(id: String, name: String, enabled: Boolean, userDisabled: Boolean, lead: List<Int>) =
            HolidayRule(id, "guest", name, HolidayCategory.TRADITIONAL, true, 7, 7, leadDays = lead, fireTimeLocal = LocalTime.of(9, 0), enabled = enabled, userDisabled = userDisabled, createdAt = t, updatedAt = t)
        val existing = listOf(rule("r1", "七夕", false, true, listOf(0)), rule("r2", "中秋节", true, false, listOf(2, 0)))
        val imported = listOf(rule("n1", "七夕", true, false, listOf(0)), rule("n2", "中秋节", true, false, listOf(0)), rule("n3", "重阳节", true, false, listOf(0)))
        val merged = HolidayRuleMerger.merge(existing, imported, t.plusSeconds(86_400)).associateBy { it.name }
        assertTrue(merged.getValue("七夕").userDisabled)
        assertFalse(merged.getValue("七夕").enabled)
        assertEquals("r1", merged.getValue("七夕").id)
        assertEquals(listOf(2, 0), merged.getValue("中秋节").leadDays)
        assertTrue(merged.getValue("重阳节").enabled)
    }

    /** Only the years whose data changed are rebuilt (W4-01). */
    @Test
    fun packageUpdateRebuildsOnlyChangedYears() {
        val remote = """{"version":"2028.1","years":[{"year":2028,"holidays":[{"name":"元旦","start":"2028-01-01","end":"2028-01-03"}],"workdays":[]}]}""".toByteArray()
        val updated = (HolidayPackageSelector.select(remote, HolidayPackageCodec.sha256Hex(remote)) as PackageLoadResult.Loaded).pkg
        val settings = HolidayDefaults.oneClickEnable(HolidayDefaults.initial())
        val now = Instant.parse("2027-06-01T00:00:00Z")
        fun planFor(p: HolidayPackage) = (2027..2028).flatMap { HolidayCalendarSource(p, null).itemsOf(it).occurrences }
            .let { HolidayReminderPlanner.plan(it, "guest", settings, emptySet(), now, zone, true, 35, horizonDays = 400) }
        val before = planFor(pkg)
        val after = planFor(updated)
        val diff = RebuildDiff.compute(before, after)
        val beforeByKey = before.associateBy { it.dedupeKey }
        fun is2028(sourceId: String) = sourceId.substringAfterLast(':').startsWith("2028-")
        // Every 2027 item is kept untouched ...
        assertEquals(before.filterNot { is2028(it.sourceId) }.map { it.dedupeKey }.toSet(), diff.keep.filter { !is2028(beforeByKey.getValue(it).sourceId) }.toSet())
        // ... and everything cancelled or newly registered belongs to the changed year 2028.
        assertTrue(diff.cancel.all { is2028(beforeByKey.getValue(it).sourceId) })
        assertTrue(diff.register.isNotEmpty() && diff.register.all { is2028(it.sourceId) })
        // 元旦 2028 is now announced as the legal holiday instead of the plain solar festival.
        assertTrue(after.any { it.sourceId == "LEGAL:元旦:2028-01-01" })
        assertTrue(after.none { it.sourceId == "SOLAR:元旦:2028-01-01" })
        assertEquals(setOf(2028), HolidayPackageSelector.changedYears(pkg, updated))
    }
}
