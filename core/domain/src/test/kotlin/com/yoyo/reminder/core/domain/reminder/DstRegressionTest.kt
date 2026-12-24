package com.yoyo.reminder.core.domain.reminder

import com.yoyo.reminder.core.domain.holiday.BuiltInHolidays
import com.yoyo.reminder.core.domain.lunar.TableLunarCalendar
import com.yoyo.reminder.core.domain.timetable.CourseScheduler
import com.yoyo.reminder.core.domain.workday.WorkdayEngine
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.Section
import com.yoyo.reminder.core.model.Semester
import com.yoyo.reminder.core.model.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Daylight Saving Time (DST) regression suite for North American student schedules
 * (`America/New_York` and `America/Los_Angeles`). Verifies that recurring alarms and
 * college timetable reminders stay pinned to wall-clock time without a 1-hour drift
 * across Spring-Forward (2026-03-08) and Fall-Back (2026-11-01).
 */
class DstRegressionTest {
    private val t0 = Instant.parse("2026-01-01T00:00:00Z")
    private val ny = ZoneId.of("America/New_York")
    private val la = ZoneId.of("America/Los_Angeles")
    private val workdays = WorkdayEngine(BuiltInHolidays.load())
    private val planner = ReminderPlanner(workdays, TableLunarCalendar())

    private fun spec(offset: Long = 0L, mode: AlertMode = AlertMode.ALARM) =
        ReminderSpec("s1", "guest", SourceType.EVENT, "e1", offsetMinutes = offset, alertMode = mode, createdAt = t0, updatedAt = t0)

    @Test
    fun newYorkSpringForwardKeepsWallClockWithoutOneHourDrift() {
        val daily = Event(
            id = "e1",
            namespace = "guest",
            title = "Morning Study",
            startLocal = LocalDateTime.of(2026, 3, 7, 8, 0),
            ruleKind = RuleKind.RRULE,
            rrule = "FREQ=DAILY;COUNT=3",
            listId = "inbox",
            createdAt = t0,
            updatedAt = t0,
        )
        val plan = planner.plan(daily, listOf(spec(0L)), emptyList(), PlanContext(Instant.parse("2026-03-07T05:00:00Z"), ny, true, 35, 5))
        assertEquals(
            listOf(
                // 2026-03-07 08:00 EST (UTC-5) -> 13:00Z
                Instant.parse("2026-03-07T13:00:00Z"),
                // 2026-03-08 08:00 EDT (UTC-4, DST begins at 02:00) -> 12:00Z
                Instant.parse("2026-03-08T12:00:00Z"),
                // 2026-03-09 08:00 EDT (UTC-4) -> 12:00Z
                Instant.parse("2026-03-09T12:00:00Z"),
            ),
            plan.instances.map { it.scheduledAt },
        )
        plan.instances.forEach { inst ->
            assertEquals(LocalTime.of(8, 0), inst.scheduledAt.atZone(ny).toLocalTime())
        }
    }

    @Test
    fun losAngelesFallBackKeepsWallClockWithoutOneHourDrift() {
        val daily = Event(
            id = "e1",
            namespace = "guest",
            title = "CS 101 Quiz Prep",
            startLocal = LocalDateTime.of(2026, 10, 31, 9, 0),
            ruleKind = RuleKind.RRULE,
            rrule = "FREQ=DAILY;COUNT=3",
            listId = "inbox",
            createdAt = t0,
            updatedAt = t0,
        )
        val plan = planner.plan(daily, listOf(spec(0L)), emptyList(), PlanContext(Instant.parse("2026-10-31T08:00:00Z"), la, true, 35, 5))
        assertEquals(
            listOf(
                // 2026-10-31 09:00 PDT (UTC-7) -> 16:00Z
                Instant.parse("2026-10-31T16:00:00Z"),
                // 2026-11-01 09:00 PST (UTC-8, DST ends at 02:00) -> 17:00Z
                Instant.parse("2026-11-01T17:00:00Z"),
                // 2026-11-02 09:00 PST (UTC-8) -> 17:00Z
                Instant.parse("2026-11-02T17:00:00Z"),
            ),
            plan.instances.map { it.scheduledAt },
        )
        plan.instances.forEach { inst ->
            assertEquals(LocalTime.of(9, 0), inst.scheduledAt.atZone(la).toLocalTime())
        }
    }

    @Test
    fun springForwardNonExistentTwoThirtyGapDoesNotCrashOrDrop() {
        // 02:30 on 2026-03-08 does not exist in America/New_York (clocks jump 01:59 -> 03:00 EDT).
        val gapEvent = Event(
            id = "e1",
            namespace = "guest",
            title = "DST Gap Check",
            startLocal = LocalDateTime.of(2026, 3, 8, 2, 30),
            ruleKind = RuleKind.NONE,
            listId = "inbox",
            createdAt = t0,
            updatedAt = t0,
        )
        val plan = planner.plan(gapEvent, listOf(spec(0L)), emptyList(), PlanContext(Instant.parse("2026-03-08T00:00:00Z"), ny, true, 35, 2))
        assertEquals(1, plan.instances.size)
        assertTrue(plan.instances.single().scheduledAt >= Instant.parse("2026-03-08T07:00:00Z"))
    }

    @Test
    fun mwfTimetableRemindersStayAccurateAcrossFallBackWeek() {
        // Fall 2026 semester starting Monday 2026-10-26: Week 1 Friday is PDT (UTC-7), Week 2 Monday is PST (UTC-8).
        val sem = Semester("sem1", "guest", "Fall 2026", LocalDate.of(2026, 10, 26), 16, true, t0, t0)
        val sec = listOf(Section("sec1", "sem1", 1, LocalTime.of(10, 0), LocalTime.of(10, 50)))
        val cs101 = Course("c1", "guest", "sem1", "CS 101", "Prof. Knuth", "Gates 104", 0, listOf(15L), AlertMode.RING, t0, t0)
        val slots = listOf(
            CourseSlot("sl-fri", "c1", DayOfWeek.FRIDAY, 1, 1, "1-16"),
            CourseSlot("sl-mon", "c1", DayOfWeek.MONDAY, 1, 1, "1-16"),
        )
        // Disable China shifted-workday adjustments for US timetable testing
        val scheduler = CourseScheduler(sem, sec, workdays, followOnShiftedWorkdays = false)
        val from = LocalDate.of(2026, 10, 30) // Friday before Nov 1 DST fall-back
        val schedule = scheduler.schedule(listOf(cs101), slots, emptyList(), from, 5)
        val reminders = scheduler.reminders(schedule, listOf(cs101), "guest", Instant.parse("2026-10-30T08:00:00Z"), la, true, 35)
        assertEquals(
            listOf(
                // Fri Oct 30 09:45 PDT (15m before 10:00) -> 16:45Z
                Instant.parse("2026-10-30T16:45:00Z"),
                // Mon Nov 2 09:45 PST (15m before 10:00) -> 17:45Z
                Instant.parse("2026-11-02T17:45:00Z"),
            ),
            reminders.map { it.scheduledAt },
        )
    }
}
