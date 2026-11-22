package com.yoyo.reminder.core.data

import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.domain.timetable.CourseStatus
import com.yoyo.reminder.core.model.OccurrenceOverride
import com.yoyo.reminder.core.model.OverrideAction
import com.yoyo.reminder.core.model.SourceType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** The read facade must surface what the domain computes; no lunar port on the JVM, so lunar items are absent. */
class AgendaTest {
    private val zone = Fixtures.zone
    private val today = Fixtures.today
    private val data = Fixtures.data()
    private val agenda = Agenda(lunar = null)

    @Test
    fun todayPlanGroupsItemsBySourceAndTime() {
        val (plan, byPlan) = agenda.todayPlan(data, today, zone)
        val titles = plan.all.map { it.title }
        assertTrue("取快递" in titles)
        assertTrue(plan.untimed.any { it.title == "整理读书笔记" })
        assertTrue("健身" in titles, "weekly Saturday rule")
        assertTrue("晨会" !in titles, "no workday-only event on a weekend")
        assertEquals(plan.all.size, plan.all.count { byPlan.containsKey(it) })
    }

    @Test
    fun weekdayHasCoursesAndWorkdayEvents() {
        val entries = agenda.dayEntries(data, LocalDate.of(2026, 11, 23), zone)
        assertTrue(entries.any { it.plan.sourceType == SourceType.COURSE && it.plan.title == "高等数学" })
        assertTrue(entries.any { it.plan.title == "晨会" })
    }

    @Test
    fun legalHolidayCancelsClasses() {
        val schedule = agenda.courseSchedule(data, LocalDate.of(2027, 1, 1), 1)
        assertTrue(schedule.occurrences.isNotEmpty())
        assertTrue(schedule.occurrences.all { it.status == CourseStatus.CANCELLED_HOLIDAY })
    }

    @Test
    fun remindersArePlannedAcrossSourcesInOrder() {
        val planned = agenda.planReminders(data, Fixtures.now, zone, canExact = true, sdkInt = 35)
        assertTrue(planned.any { it.sourceType == SourceType.EVENT })
        assertTrue(planned.any { it.sourceType == SourceType.COURSE })
        assertTrue(planned.zipWithNext().all { (a, b) -> !a.scheduledAt.isAfter(b.scheduledAt) })
    }

    @Test
    fun postponedOccurrenceMovesToTheNextDay() {
        val moved = data.copy(overrides = listOf(OccurrenceOverride("o1", "local", "e1", today.atTime(18, 0), OverrideAction.POSTPONE, today.plusDays(1).atTime(18, 0), Fixtures.now, Fixtures.now)))
        assertTrue(agenda.dayEntries(moved, today, zone).none { it.plan.title == "取快递" })
        assertTrue(agenda.dayEntries(moved, today.plusDays(1), zone).any { it.plan.title == "取快递" })
    }

    @Test
    fun noSemesterMeansNoCoursesInsteadOfAnError() {
        val none = data.copy(semesters = emptyList())
        assertTrue(agenda.courseSchedule(none, today, 7).occurrences.isEmpty())
        assertTrue(agenda.planReminders(none, Fixtures.now, zone, true, 35).none { it.sourceType == SourceType.COURSE })
    }
}
