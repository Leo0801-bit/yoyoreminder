package com.yoyo.reminder.core.domain.timetable

import com.yoyo.reminder.core.domain.holiday.BuiltInHolidays
import com.yoyo.reminder.core.domain.workday.WorkdayEngine
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.CourseException
import com.yoyo.reminder.core.model.CourseExceptionType
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.model.Section
import com.yoyo.reminder.core.model.Semester
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class CourseSchedulerTest {
    private val t = Instant.parse("2026-08-01T00:00:00Z")
    private val zone = ZoneId.of("Asia/Shanghai")
    private val semester = Semester("sem", "guest", "2026 秋", LocalDate.of(2026, 9, 7), 18, true, t, t)
    private val sections = listOf(
        "08:00" to "08:45", "08:55" to "09:40", "10:00" to "10:45", "10:55" to "11:40", "14:00" to "14:45", "14:55" to "15:40",
        "16:00" to "16:45", "16:55" to "17:40", "19:00" to "19:45", "19:55" to "20:40", "20:50" to "21:35", "21:45" to "22:30",
    ).mapIndexed { i, (s, e) -> Section("s${i + 1}", "sem", i + 1, LocalTime.parse(s), LocalTime.parse(e)) }
    private val engine = WorkdayEngine(BuiltInHolidays.load())

    private fun course(id: String, name: String, location: String = "教一-201", leads: List<Long> = listOf(15)) =
        Course(id, "guest", "sem", name, location = location, leadMinutes = leads, createdAt = t, updatedAt = t)

    private val math = course("math", "高等数学", leads = listOf(15, 5))
    private val english = course("eng", "大学英语")
    private val pe = course("pe", "体育", location = "操场")
    private val courses = listOf(math, english, pe)
    private val slots = listOf(
        CourseSlot("math-thu", "math", DayOfWeek.THURSDAY, 1, 2, "1-16周"),
        CourseSlot("eng-mon", "eng", DayOfWeek.MONDAY, 3, 4, "1-16"),
        CourseSlot("pe-wed", "pe", DayOfWeek.WEDNESDAY, 5, 6, "1-16"),
    )

    private fun scheduler(follow: Boolean = false) = CourseScheduler(semester, sections, engine, follow)

    /** Out-of-range data (written by an older drag-to-move) must not crash: end clamped, unconfigured start skipped. */
    @Test
    fun outOfRangeSectionsAreClampedOrSkippedNotThrown() {
        val bad = listOf(
            CourseSlot("math-late", "math", DayOfWeek.THURSDAY, 12, 13, "1-16"),
            CourseSlot("eng-gone", "eng", DayOfWeek.MONDAY, 14, 15, "1-16"),
        )
        val s = scheduler().schedule(courses, bad, emptyList(), LocalDate.of(2026, 9, 7), 7)
        assertEquals(12..12, s.occurrences.single { it.courseId == "math" }.sections)
        assertTrue(s.occurrences.none { it.courseId == "eng" })
    }

    @Test
    fun fitStartKeepsAClassInsideTheSections() {
        assertEquals(9, CourseScheduler.fitStart(10, 2, 10))
        assertEquals(4, CourseScheduler.fitStart(4, 2, 10))
        assertEquals(1, CourseScheduler.fitStart(-3, 2, 10))
        assertEquals(1, CourseScheduler.fitStart(5, 12, 10))
    }

    @Test
    fun semesterWeeks() {
        assertEquals(1, semester.weekOf(LocalDate.of(2026, 9, 7)))
        assertEquals(1, semester.weekOf(LocalDate.of(2026, 9, 13)))
        assertEquals(2, semester.weekOf(LocalDate.of(2026, 9, 14)))
        assertEquals(18, semester.weekOf(LocalDate.of(2027, 1, 10)))
        assertEquals(null, semester.weekOf(LocalDate.of(2027, 1, 11)))
        assertEquals(null, semester.weekOf(LocalDate.of(2026, 9, 6)))
    }

    /** A2: no course reminder at all during the National Day holiday; the classes show as cancelled. */
    @Test
    fun legalHolidayCancelsClassesWithoutReminders() {
        val s = scheduler().schedule(courses, slots, emptyList(), LocalDate.of(2026, 9, 28), 14)
        val holiday = LocalDate.of(2026, 10, 1)..LocalDate.of(2026, 10, 7)
        val inHoliday = s.occurrences.filter { it.dateLocal in holiday }
        assertEquals(3, inHoliday.size)
        assertTrue(inHoliday.all { it.status == CourseStatus.CANCELLED_HOLIDAY })
        val reminders = scheduler().reminders(s, courses, "guest", Instant.parse("2026-09-27T00:00:00Z"), zone, true, 35)
        assertEquals(0, reminders.count { it.occurrenceLocal.toLocalDate() in holiday })
        assertTrue(reminders.any { it.occurrenceLocal == LocalDateTime.of(2026, 10, 8, 8, 0) })
    }

    /** A3: a shifted workday has no classes by default; opting in needs the weekday it follows. */
    @Test
    fun shiftedWorkdayFollowsThePickedWeekdayOnlyWhenEnabled() {
        val saturday = LocalDate.of(2026, 10, 10)
        val off = scheduler(follow = false).schedule(courses, slots, emptyList(), LocalDate.of(2026, 10, 5), 7)
        assertTrue(off.occurrences.none { it.dateLocal == saturday })
        assertTrue(off.datesNeedingSelection.isEmpty())

        val unpicked = scheduler(follow = true).schedule(courses, slots, emptyList(), LocalDate.of(2026, 10, 5), 7)
        assertTrue(unpicked.occurrences.none { it.dateLocal == saturday })
        assertEquals(listOf(saturday), unpicked.datesNeedingSelection)

        val follow = CourseException("x", null, saturday, CourseExceptionType.WORKDAY_FOLLOW, targetWeekday = DayOfWeek.THURSDAY)
        val picked = scheduler(follow = true).schedule(courses, slots, listOf(follow), LocalDate.of(2026, 10, 5), 7)
        val sat = picked.occurrences.single { it.dateLocal == saturday }
        assertEquals("math", sat.courseId)
        assertEquals(LocalDateTime.of(2026, 10, 10, 8, 0), sat.startLocal)
        assertEquals(CourseStatus.SCHEDULED, sat.status)
    }

    @Test
    fun backToBackBlocksOfTheSameCourseInTheSameRoomRemindOnce() {
        val ds = course("ds", "数据结构")
        val blocks = listOf(
            CourseSlot("a", "ds", DayOfWeek.TUESDAY, 1, 2, "1-16"),
            CourseSlot("b", "ds", DayOfWeek.TUESDAY, 3, 4, "1-16"), // 20-minute break, same room
            CourseSlot("c", "ds", DayOfWeek.TUESDAY, 5, 6, "1-16"), // after lunch: a new reminder
        )
        val s = scheduler().schedule(listOf(ds), blocks, emptyList(), LocalDate.of(2026, 9, 7), 7)
        assertEquals(listOf(true, false, true), s.occurrences.map { it.remind })
        val moved = blocks.toMutableList().also { it[1] = it[1].copy(locationOverride = "实验楼-305") }
        val s2 = scheduler().schedule(listOf(ds), moved, emptyList(), LocalDate.of(2026, 9, 7), 7)
        assertEquals(listOf(true, true, true), s2.occurrences.map { it.remind })
    }

    @Test
    fun weekPatternsSemesterEndAndUnparseablePatterns() {
        val oddOnly = listOf(CourseSlot("f", "pe", DayOfWeek.FRIDAY, 5, 6, "1-16周(单)"))
        val s = scheduler().schedule(listOf(pe), oddOnly, emptyList(), LocalDate.of(2026, 9, 7), 28)
        assertEquals(listOf(1, 3), s.occurrences.map { it.weekNo })

        val tail = scheduler().schedule(courses, slots + CourseSlot("w", "eng", DayOfWeek.SUNDAY, 1, 1, "1-18"), emptyList(), LocalDate.of(2027, 1, 4), 28)
        assertTrue(tail.occurrences.all { !it.dateLocal.isAfter(LocalDate.of(2027, 1, 10)) })
        assertTrue(tail.occurrences.isNotEmpty())

        val bad = scheduler().schedule(listOf(english), listOf(CourseSlot("bad", "eng", DayOfWeek.MONDAY, 1, 2, "看教务通知")), emptyList(), LocalDate.of(2026, 9, 7), 14)
        assertEquals(listOf("bad"), bad.unconfirmedSlots)
        assertEquals(2, bad.occurrences.size)
    }

    @Test
    fun userCancelAndMoveSingleClasses() {
        val move = CourseException("m", "math", LocalDate.of(2026, 10, 15), CourseExceptionType.MOVE, newSlot = CourseSlot("tmp", "math", DayOfWeek.FRIDAY, 5, 6, "1-16"))
        val cancel = CourseException("c", "math", LocalDate.of(2026, 10, 22), CourseExceptionType.CANCEL)
        val s = scheduler().schedule(listOf(math), slots.take(1), listOf(move, cancel), LocalDate.of(2026, 10, 12), 14)
        assertEquals(CourseStatus.MOVED_AWAY, s.occurrences.single { it.dateLocal == LocalDate.of(2026, 10, 15) }.status)
        assertEquals(LocalDateTime.of(2026, 10, 16, 14, 0), s.occurrences.single { it.dateLocal == LocalDate.of(2026, 10, 16) }.startLocal)
        assertEquals(CourseStatus.CANCELLED_BY_USER, s.occurrences.single { it.dateLocal == LocalDate.of(2026, 10, 22) }.status)
        val reminders = scheduler().reminders(s, listOf(math), "guest", Instant.parse("2026-10-11T00:00:00Z"), zone, true, 35)
        assertEquals(setOf(LocalDate.of(2026, 10, 16)), reminders.map { it.occurrenceLocal.toLocalDate() }.toSet())
    }

    @Test
    fun twoLeadTimesGiveTwoReminders() {
        val s = scheduler().schedule(listOf(math), slots.take(1), emptyList(), LocalDate.of(2026, 9, 7), 7)
        val r = scheduler().reminders(s, listOf(math), "guest", Instant.parse("2026-09-01T00:00:00Z"), zone, true, 35)
        assertEquals(listOf(Instant.parse("2026-09-09T23:45:00Z"), Instant.parse("2026-09-09T23:55:00Z")), r.map { it.scheduledAt })
        assertEquals(2, r.map { it.dedupeKey }.toSet().size)
    }

    @Test
    fun reminderTextTemplate() {
        val s = scheduler().schedule(listOf(math), slots.take(1), emptyList(), LocalDate.of(2026, 9, 7), 7)
        assertEquals("高等数学 · 第1-2节 · 教一-201 · 08:00", CourseScheduler.reminderText(math, s.occurrences.single()))
    }

    @Test
    fun conflictsNeedSameWeekdayOverlappingSectionsAndSharedWeeks() {
        val a = CourseSlot("a", "x", DayOfWeek.MONDAY, 1, 2, "1-8")
        val b = CourseSlot("b", "y", DayOfWeek.MONDAY, 2, 3, "8-16")
        val c = CourseSlot("c", "z", DayOfWeek.MONDAY, 1, 2, "9-16(单)")
        val d = CourseSlot("d", "w", DayOfWeek.MONDAY, 1, 2, "2-8(双)")
        val pairs = CourseScheduler.conflicts(listOf(a, b, c, d), 18).map { it.first.id + it.second.id }
        assertEquals(listOf("ab", "ad", "bc", "bd"), pairs)
        assertFalse(pairs.contains("cd"))
    }

    /** Twenty courses entered by hand: every reminder is exactly start minus lead (W5 exit). */
    @Test
    fun twentyManualCoursesAreExactAndFast() {
        val many = (0 until 20).map { course("c$it", "课程$it", leads = listOf(15, 5)) }
        val manySlots = many.mapIndexed { i, c ->
            CourseSlot("slot$i", c.id, DayOfWeek.of(i % 5 + 1), (i % 6) * 2 + 1, (i % 6) * 2 + 2, "1-16")
        }
        val t0 = System.nanoTime()
        val sched = scheduler().schedule(many, manySlots, emptyList(), semester.firstMondayLocal, 18 * 7)
        val reminders = scheduler().reminders(sched, many, "guest", Instant.parse("2026-09-01T00:00:00Z"), zone, true, 35)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("took $ms ms", ms < 2000)
        assertEquals(20 * 16, sched.occurrences.size)
        val scheduled = sched.occurrences.count { it.status == CourseStatus.SCHEDULED }
        assertEquals(scheduled * 2, reminders.size)
        val starts = sched.occurrences.associateBy { it.courseId to it.startLocal }
        for (r in reminders) {
            val occ = starts.getValue(r.sourceId to r.occurrenceLocal)
            val lead = if (r.specId == "lead0") 15L else 5L
            assertEquals(occ.startLocal.minusMinutes(lead).atZone(zone).toInstant(), r.scheduledAt)
        }
    }
}
