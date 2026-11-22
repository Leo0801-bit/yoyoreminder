package com.yoyo.reminder.core.domain.reminder

import com.yoyo.reminder.core.domain.holiday.BuiltInHolidays
import com.yoyo.reminder.core.domain.lunar.TableLunarCalendar
import com.yoyo.reminder.core.domain.workday.WorkdayEngine
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.EventStatus
import com.yoyo.reminder.core.model.LeapPolicy
import com.yoyo.reminder.core.model.LunarAnchor
import com.yoyo.reminder.core.model.OccurrenceOverride
import com.yoyo.reminder.core.model.OverrideAction
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.ScheduleTier
import com.yoyo.reminder.core.model.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class ReminderPlannerTest {
    private val t0 = Instant.parse("2026-12-01T00:00:00Z")
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val planner = ReminderPlanner(WorkdayEngine(BuiltInHolidays.load()), TableLunarCalendar())

    private fun event(id: String = "e1", start: LocalDateTime? = null, allDay: Boolean = false, rrule: String? = null, kind: RuleKind = if (rrule != null) RuleKind.RRULE else RuleKind.NONE) =
        Event(id, "guest", "事件 $id", startLocal = start, allDay = allDay, rrule = rrule, ruleKind = kind, listId = "inbox", createdAt = t0, updatedAt = t0)

    private fun spec(id: String, offset: Long, mode: AlertMode = AlertMode.RING, source: String = "e1") =
        ReminderSpec(id, "guest", SourceType.EVENT, source, offsetMinutes = offset, alertMode = mode, createdAt = t0, updatedAt = t0)

    private fun ctx(now: String, exact: Boolean = true, zone: ZoneId = shanghai, horizon: Long = 30) =
        PlanContext(Instant.parse(now), zone, exact, 35, horizon)

    /** A11: all-day reminders use local 09:00, one day earlier for "提前 1 天", never UTC midnight. */
    @Test
    fun allDayRemindersAnchorAtLocalNine() {
        val plan = planner.plan(event(start = LocalDateTime.of(2027, 3, 10, 0, 0), allDay = true), listOf(spec("same", 0), spec("dayBefore", 1440)), emptyList(), ctx("2027-03-01T00:00:00Z"))
        assertEquals(
            listOf(Instant.parse("2027-03-09T01:00:00Z"), Instant.parse("2027-03-10T01:00:00Z")),
            plan.instances.map { it.scheduledAt },
        )
    }

    @Test
    fun allDayReminderAlreadyPastIsNotRungButReported() {
        val plan = planner.plan(event(start = LocalDateTime.of(2027, 3, 10, 0, 0), allDay = true), listOf(spec("same", 0)), emptyList(), ctx("2027-03-10T03:00:00Z"))
        assertTrue(plan.instances.isEmpty())
        assertEquals(listOf(LocalDateTime.of(2027, 3, 10, 9, 0)), plan.passedWithoutRing)
    }

    /** A12: completing today's occurrence early leaves the next one untouched. */
    @Test
    fun completingOneOccurrenceDoesNotMoveTheSeries() {
        val daily = event(start = LocalDateTime.of(2027, 3, 1, 8, 0), rrule = "FREQ=DAILY")
        val done = OccurrenceOverride("o1", "guest", "e1", LocalDateTime.of(2027, 3, 5, 8, 0), OverrideAction.COMPLETE, createdAt = t0, updatedAt = t0)
        val plan = planner.plan(daily, listOf(spec("s", 0)), listOf(done), ctx("2027-03-04T23:00:00Z", horizon = 2)) // 07:00 local on 5 March
        assertEquals(listOf(LocalDateTime.of(2027, 3, 6, 8, 0)), plan.instances.map { it.occurrenceLocal })
        assertEquals(Instant.parse("2027-03-06T00:00:00Z"), plan.instances.single().scheduledAt)
        assertEquals("FREQ=DAILY", daily.rrule)
    }

    @Test
    fun postponeMovesOnlyThatOccurrenceAndKeepsItsKey() {
        val daily = event(start = LocalDateTime.of(2027, 3, 1, 8, 0), rrule = "FREQ=DAILY")
        val moved = OccurrenceOverride("o1", "guest", "e1", LocalDateTime.of(2027, 3, 5, 8, 0), OverrideAction.POSTPONE, LocalDateTime.of(2027, 3, 5, 20, 0), t0, t0)
        val plan = planner.plan(daily, listOf(spec("s", 0)), listOf(moved), ctx("2027-03-04T23:00:00Z", horizon = 2))
        val fifth = plan.instances.single { it.occurrenceLocal == LocalDateTime.of(2027, 3, 5, 8, 0) }
        assertEquals(Instant.parse("2027-03-05T12:00:00Z"), fifth.scheduledAt)
        assertTrue(plan.instances.any { it.occurrenceLocal == LocalDateTime.of(2027, 3, 6, 8, 0) })
    }

    @Test
    fun severalRemindersPerEventGetDistinctKeysAndTiers() {
        val e = event(start = LocalDateTime.of(2027, 3, 10, 15, 0))
        val plan = planner.plan(e, listOf(spec("d", 1440), spec("h", 60, AlertMode.ALARM), spec("now", 0, AlertMode.SILENT)), emptyList(), ctx("2027-03-01T00:00:00Z"))
        assertEquals(3, plan.instances.map { it.dedupeKey }.toSet().size)
        assertEquals(ScheduleTier.ALARM_CLOCK, plan.instances.single { it.specId == "h" }.scheduleTier)
        val noPermission = planner.plan(e, listOf(spec("h", 60, AlertMode.ALARM)), emptyList(), ctx("2027-03-01T00:00:00Z", exact = false))
        assertEquals(ScheduleTier.INEXACT, noPermission.instances.single().scheduleTier)
    }

    @Test
    fun atMostFiveRemindersPerEvent() {
        try {
            planner.plan(event(start = LocalDateTime.of(2027, 3, 10, 15, 0)), (1..6).map { spec("s$it", it.toLong()) }, emptyList(), ctx("2027-03-01T00:00:00Z"))
            fail("six reminders must be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun lastWorkdayOfMonthRuleKind() {
        val e = event(start = LocalDateTime.of(2027, 1, 1, 18, 0), kind = RuleKind.LAST_WORKDAY_OF_MONTH)
        val plan = planner.plan(e, listOf(spec("s", 0)), emptyList(), ctx("2027-01-20T00:00:00Z", horizon = 40))
        assertEquals(listOf(LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 26)), plan.instances.map { it.occurrenceLocal.toLocalDate() })
    }

    @Test
    fun lunarBirthdayInLeapMonthIsSkippedInOtherYears() {
        val cal = TableLunarCalendar()
        val start = cal.toSolar(2024, 6, 15, false).atTime(9, 0)
        val e = event(start = start, kind = RuleKind.LUNAR_YEARLY).copy(lunarAnchor = LunarAnchor(6, 15, isLeapMonth = true, leapPolicy = LeapPolicy.SKIP))
        val plan = planner.plan(e, listOf(spec("s", 0)), emptyList(), PlanContext(Instant.parse("2024-01-01T00:00:00Z"), shanghai, true, 35, horizonDays = 1000))
        assertEquals(listOf(cal.toSolar(2025, 6, 15, true)), plan.instances.map { it.occurrenceLocal.toLocalDate() })
    }

    @Test
    fun inactiveOrUndatedEventsHaveNoReminders() {
        val start = LocalDateTime.of(2027, 3, 10, 15, 0)
        val c = ctx("2027-03-01T00:00:00Z")
        assertTrue(planner.plan(event(start = start).copy(deleted = true), listOf(spec("s", 0)), emptyList(), c).instances.isEmpty())
        assertTrue(planner.plan(event(start = start).copy(status = EventStatus.COMPLETED), listOf(spec("s", 0)), emptyList(), c).instances.isEmpty())
        assertTrue(planner.plan(event(start = null), listOf(spec("s", 0)), emptyList(), c).instances.isEmpty())
    }

    @Test
    fun dstGapIsReportedForDiagnostics() {
        val ny = ZoneId.of("America/New_York")
        val e = event(start = LocalDateTime.of(2027, 3, 12, 2, 30), rrule = "FREQ=DAILY;COUNT=4")
        val plan = planner.plan(e, listOf(spec("s", 0)), emptyList(), ctx("2027-03-11T00:00:00Z", zone = ny, horizon = 10))
        assertEquals(listOf(LocalDateTime.of(2027, 3, 14, 2, 30)), plan.gapShifted)
        assertEquals(4, plan.instances.size)
    }

    @Test
    fun horizonLimitsTheExpansion() {
        val plan = planner.plan(event(start = LocalDateTime.of(2027, 3, 1, 8, 0), rrule = "FREQ=DAILY"), listOf(spec("s", 0)), emptyList(), ctx("2027-03-01T01:00:00Z", horizon = 30))
        assertEquals(30, plan.instances.size)
        assertEquals(LocalDateTime.of(2027, 3, 2, 8, 0), plan.instances.first().occurrenceLocal)
    }
}
