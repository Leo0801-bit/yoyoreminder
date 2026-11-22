package com.yoyo.reminder.core.domain.importing

import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.LunarAnchor
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

class IcsExportTest {
    private val now = Instant.parse("2026-11-21T08:00:00Z")
    private fun ev(id: String, title: String) = Event(id, "ns", title, listId = "inbox", createdAt = now, updatedAt = now)

    @Test
    fun exportsTimedAllDayAndRecurringEventsAndRoundTripsThroughTheImporter() {
        val timed = ev("a", "取快递, 记得带卡").copy(startLocal = LocalDateTime.of(2026, 11, 21, 18, 0), note = "3号柜;\n门口")
        val allDay = ev("b", "妈妈生日").copy(startLocal = LocalDate.of(2026, 12, 1).atStartOfDay(), allDay = true)
        val weekly = ev("c", "周报").copy(
            startLocal = LocalDateTime.of(2026, 11, 6, 17, 0), ruleKind = RuleKind.RRULE, rrule = "FREQ=WEEKLY;BYDAY=FR",
            exDatesLocal = setOf(LocalDateTime.of(2026, 11, 13, 17, 0)),
        )
        val spec = ReminderSpec("s1", "ns", SourceType.EVENT, "a", offsetMinutes = 10, createdAt = now, updatedAt = now)
        val r = IcsExporter.export(listOf(timed, allDay, weekly), listOf(spec), now)
        assertEquals(3, r.exported)
        assertTrue(r.text.contains("SUMMARY:取快递\\, 记得带卡"))
        assertTrue(r.text.contains("DESCRIPTION:3号柜\\;\\n门口"))
        assertTrue(r.text.contains("DTSTART;VALUE=DATE:20261201"))
        assertTrue(r.text.contains("RRULE:FREQ=WEEKLY;BYDAY=FR"))
        assertTrue(r.text.contains("TRIGGER:-PT10M"))

        val back = IcsImporter.import(r.text)
        assertEquals(3, back.events.size)
        val weeklyBack = back.events.first { it.uid == "c@yoyo" }
        assertEquals("FREQ=WEEKLY;BYDAY=FR", weeklyBack.rrule)
        assertEquals(setOf(LocalDateTime.of(2026, 11, 13, 17, 0)), weeklyBack.exDatesLocal)
        assertTrue(back.events.first { it.uid == "b@yoyo" }.allDay)
    }

    @Test
    fun rulesRruleCannotExpressAreReportedNotApproximated() {
        val lunar = ev("l", "农历生日").copy(startLocal = LocalDate.of(2026, 1, 1).atStartOfDay(), allDay = true, ruleKind = RuleKind.LUNAR_YEARLY, lunarAnchor = LunarAnchor(8, 15))
        val workdays = ev("w", "晨会").copy(startLocal = LocalDateTime.of(2026, 11, 2, 9, 30), ruleKind = RuleKind.WORKDAYS_ONLY)
        val undated = ev("u", "买猫粮")
        val r = IcsExporter.export(listOf(lunar, workdays, undated), emptyList(), now)
        assertEquals(0, r.exported)
        assertEquals(listOf("农历生日", "晨会"), r.skippedUnsupportedRule)
        assertEquals(1, r.skippedUndated)
    }

    @Test
    fun longLinesFoldAt75OctetsWithoutSplittingCharacters() {
        val folded = IcsExporter.fold("SUMMARY:" + "课".repeat(60))
        folded.split("\r\n").forEach { assertTrue("line too long: $it", it.toByteArray(Charsets.UTF_8).size <= 75) }
        assertEquals("SUMMARY:" + "课".repeat(60), folded.replace("\r\n ", ""))
    }
}
