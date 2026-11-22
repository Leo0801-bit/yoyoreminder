package com.yoyo.reminder.feature.event

import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.LunarAnchor
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.SourceType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** The editor's form <-> Event mapping (R2.4 repeat choices, end conditions, R2.2 reminders). */
class EventFormTest {
    private val now = Instant.parse("2026-11-21T00:00:00Z")
    private val zone = ZoneId.of("Asia/Shanghai")
    private val date = LocalDate.of(2026, 11, 23) // Monday
    private val base = Event("e", "ns", "", listId = "inbox", createdAt = now, updatedAt = now)
    private val noLunar = LunarOf { null }
    private fun form() = EventForm(id = "e", title = "周报", listId = "inbox", date = date, time = LocalTime.of(17, 0))

    @Test
    fun presetsBuildTheExpectedRules() {
        assertEquals("FREQ=DAILY", form().copy(repeat = RepeatKind.DAILY).rrule())
        assertEquals("FREQ=DAILY;INTERVAL=3", form().copy(repeat = RepeatKind.EVERY_N_DAYS, interval = 3).rrule())
        assertEquals("FREQ=WEEKLY;BYDAY=MO", form().copy(repeat = RepeatKind.WEEKLY).rrule())
        assertEquals("FREQ=WEEKLY;BYDAY=TU,TH", form().copy(repeat = RepeatKind.WEEKLY, weekdays = setOf(DayOfWeek.THURSDAY, DayOfWeek.TUESDAY)).rrule())
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=23", form().copy(repeat = RepeatKind.MONTHLY_DAY).rrule())
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=-1", form().copy(repeat = RepeatKind.MONTHLY_LAST).rrule())
        assertEquals("FREQ=YEARLY;COUNT=5", form().copy(repeat = RepeatKind.YEARLY, end = EndKind.COUNT, count = 5).rrule())
        assertEquals("FREQ=DAILY;UNTIL=20261231", form().copy(repeat = RepeatKind.DAILY, end = EndKind.UNTIL, until = LocalDate.of(2026, 12, 31)).rrule())
        assertNull(form().copy(repeat = RepeatKind.WORKDAYS).rrule())
    }

    @Test
    fun nonRruleKindsMapToTheirRuleKinds() {
        assertEquals(RuleKind.WORKDAYS_ONLY, form().copy(repeat = RepeatKind.WORKDAYS).toEvent(base, noLunar).ruleKind)
        assertEquals(RuleKind.LAST_WORKDAY_OF_MONTH, form().copy(repeat = RepeatKind.LAST_WORKDAY).toEvent(base, noLunar).ruleKind)
        val lunar = form().copy(repeat = RepeatKind.LUNAR, mode = DateMode.ALL_DAY).toEvent(base) { LunarAnchor(10, 3) }
        assertEquals(RuleKind.LUNAR_YEARLY, lunar.ruleKind)
        assertEquals(LunarAnchor(10, 3), lunar.lunarAnchor)
        assertTrue(lunar.allDay)
    }

    @Test
    fun dateModesProduceStartDueAndAllDayFields() {
        val timed = form().toEvent(base, noLunar)
        assertEquals(date.atTime(17, 0), timed.startLocal)
        val dateOnly = form().copy(mode = DateMode.DATE_ONLY).toEvent(base, noLunar)
        assertNull(dateOnly.startLocal)
        assertEquals(date, dateOnly.dueDateLocal)
        val undated = form().copy(mode = DateMode.NONE, repeat = RepeatKind.DAILY).toEvent(base, noLunar)
        assertNull(undated.startLocal)
        assertEquals(RuleKind.NONE, undated.ruleKind)
        assertTrue(form().copy(mode = DateMode.NONE).reminders(zone).isEmpty())
    }

    @Test
    fun endTimeBeforeStartCrossesMidnight() {
        val e = form().copy(time = LocalTime.of(23, 0), endTime = LocalTime.of(1, 0)).toEvent(base, noLunar)
        assertEquals(date.plusDays(1).atTime(1, 0), e.endLocal)
    }

    @Test
    fun relativeAndAbsoluteRemindersCoexist() {
        val at = LocalDateTime.of(2026, 11, 22, 20, 0)
        val r = form().copy(offsets = listOf(0, 60), absolutes = listOf(at), alertMode = AlertMode.ALARM).reminders(zone)
        assertEquals(3, r.size)
        assertEquals(listOf(0L, 60L), r.mapNotNull { it.offsetMinutes })
        assertEquals(at.atZone(zone).toInstant(), r.single { it.absoluteAt != null }.absoluteAt)
        assertTrue(r.all { it.mode == AlertMode.ALARM })
    }

    @ParameterizedTest
    @ValueSource(strings = ["FREQ=DAILY", "FREQ=DAILY;INTERVAL=4", "FREQ=WEEKLY;BYDAY=TU,TH", "FREQ=MONTHLY;BYMONTHDAY=-1", "FREQ=YEARLY;COUNT=3", "FREQ=WEEKLY;BYDAY=FR;UNTIL=20270101"])
    fun existingRulesRoundTripThroughTheForm(rule: String) {
        val e = base.copy(title = "x", startLocal = date.atTime(9, 0), ruleKind = RuleKind.RRULE, rrule = rule)
        val f = EventForm.from(e, emptyList(), emptySet(), zone, date)
        val back = f.toEvent(e, noLunar)
        assertEquals(rule, back.rrule)
    }

    @Test
    fun rulesThePresetsCannotShowAreKeptVerbatim() {
        val rule = "FREQ=MONTHLY;BYDAY=2MO"
        val e = base.copy(title = "x", startLocal = date.atTime(9, 0), ruleKind = RuleKind.RRULE, rrule = rule)
        val f = EventForm.from(e, emptyList(), emptySet(), zone, date)
        assertEquals(RepeatKind.CUSTOM, f.repeat)
        assertEquals(rule, f.toEvent(e, noLunar).rrule)
    }

    @Test
    fun specsAreReadBackIntoTheForm() {
        val e = base.copy(title = "x", startLocal = date.atTime(9, 0))
        val specs = listOf(
            ReminderSpec("s1", "ns", SourceType.EVENT, "e", offsetMinutes = 15, alertMode = AlertMode.SILENT, createdAt = now, updatedAt = now),
            ReminderSpec("s2", "ns", SourceType.EVENT, "e", absoluteAt = Instant.parse("2026-11-22T12:00:00Z"), alertMode = AlertMode.SILENT, createdAt = now, updatedAt = now),
        )
        val f = EventForm.from(e, specs, setOf("t1"), zone, date)
        assertEquals(listOf(15L), f.offsets)
        assertEquals(listOf(LocalDateTime.of(2026, 11, 22, 20, 0)), f.absolutes)
        assertEquals(AlertMode.SILENT, f.alertMode)
        assertEquals(setOf("t1"), f.tagIds)
    }
}
