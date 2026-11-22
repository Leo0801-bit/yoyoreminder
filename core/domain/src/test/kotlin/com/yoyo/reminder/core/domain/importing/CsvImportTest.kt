package com.yoyo.reminder.core.domain.importing

import com.yoyo.reminder.core.domain.holiday.BuiltInHolidays
import com.yoyo.reminder.core.domain.timetable.CourseScheduler
import com.yoyo.reminder.core.domain.timetable.CourseStatus
import com.yoyo.reminder.core.domain.workday.WorkdayEngine
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.model.Section
import com.yoyo.reminder.core.model.Semester
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class CsvImportTest {
    private val header = CourseCsvImporter.TEMPLATE_HEADER.joinToString(",")

    private fun twentyCourses(): String = buildString {
        appendLine(header)
        for (i in 0 until 20) {
            appendLine("课程$i,老师$i,教${i % 4}-${100 + i},${i % 5 + 1},${(i % 6) * 2 + 1},${(i % 6) * 2 + 2},1-16周")
        }
    }

    /** A1 (computational part): 20 courses × 16 weeks imported, scheduled and reminded exactly, within 2 s. */
    @Test
    fun twentyCoursesImportScheduleAndRemindWithinTwoSeconds() {
        val t = Instant.parse("2026-08-01T00:00:00Z")
        val semester = Semester("sem", "guest", "2026 秋", LocalDate.of(2026, 9, 7), 18, true, t, t)
        val sections = (1..12).map { Section("s$it", "sem", it, LocalTime.of(7 + it, 0), LocalTime.of(7 + it, 45)) }
        val zone = ZoneId.of("Asia/Shanghai")

        val t0 = System.nanoTime()
        val result = CourseCsvImporter.import(twentyCourses().toByteArray(), 18)
        val courses = result.rows.map { Course("c${it.line}", "guest", "sem", it.name, it.teacher, it.location, leadMinutes = listOf(15), createdAt = t, updatedAt = t) }
        val slots = result.rows.map { CourseSlot("slot${it.line}", "c${it.line}", it.weekday, it.startSection, it.endSection, it.weekPattern) }
        val scheduler = CourseScheduler(semester, sections, WorkdayEngine(BuiltInHolidays.load()))
        val schedule = scheduler.schedule(courses, slots, emptyList(), semester.firstMondayLocal, 16 * 7)
        val reminders = scheduler.reminders(schedule, courses, "guest", t, zone, true, 35)
        val ms = (System.nanoTime() - t0) / 1_000_000

        assertTrue(result.errors.isEmpty())
        assertEquals(20, result.rows.size)
        assertEquals(320, schedule.occurrences.size)
        val scheduled = schedule.occurrences.filter { it.status == CourseStatus.SCHEDULED }
        assertEquals(scheduled.size, reminders.size)
        assertTrue(schedule.occurrences.any { it.status == CourseStatus.CANCELLED_HOLIDAY }) // National Day falls in weeks 4–5
        val byStart = scheduled.associateBy { it.courseId to it.startLocal }
        reminders.forEach { assertEquals(byStart.getValue(it.sourceId to it.occurrenceLocal).startLocal.minusMinutes(15).atZone(zone).toInstant(), it.scheduledAt) }
        assertTrue("took $ms ms", ms < 2000)
    }

    @Test
    fun excelGbkAndBomFilesAreDecoded() {
        val text = "$header\n高等数学,张老师,教一-201,周一,1,2,1-16\n"
        val gbk = CourseCsvImporter.import(text.toByteArray(charset("GBK")), 18)
        assertEquals("GBK", gbk.charset)
        assertEquals("高等数学", gbk.rows.single().name)
        val bom = CourseCsvImporter.import(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(), 18)
        assertEquals("UTF-8-BOM", bom.charset)
        assertEquals("张老师", bom.rows.single().teacher)
        assertEquals("UTF-8", CourseCsvImporter.import(text.toByteArray(), 18).charset)
    }

    @Test
    fun quotedFieldsWithCommasAndLineBreaks() {
        val rows = CsvReader.read("a,\"b,c\",\"say \"\"hi\"\"\"\r\n\"line1\nline2\",x,y\r\n")
        assertEquals(listOf(listOf("a", "b,c", "say \"hi\""), listOf("line1\nline2", "x", "y")), rows)
    }

    @Test
    fun badRowsAreSkippedWithReasonsAndGoodRowsKept() {
        val longName = "课".repeat(101)
        val csv = """
            $header
            ,王老师,A101,1,1,2,1-16
            线代,王老师,A101,周八,1,2,1-16
            概率,王老师,A101,3,13,14,1-16
            物理,王老师,A101,4,5,3,1-16
            $longName,王老师,A101,5,1,2,1-16
            化学,王老师,A101,2,3,4,1-16周(单)
            体育,,操场,5,5,6,看教务通知
        """.trimIndent()
        val r = CourseCsvImporter.import(csv.toByteArray(), 18)
        assertEquals(listOf(2, 3, 4, 5, 6), r.errors.map { it.line })
        assertTrue(r.errors.first { it.line == 3 }.reason.contains("星期"))
        assertTrue(r.errors.first { it.line == 6 }.reason.contains("课程名"))
        assertEquals(listOf("化学", "体育"), r.rows.map { it.name })
        assertTrue(r.rows.single { it.name == "体育" }.weeksNeedConfirmation)
    }

    @Test
    fun missingColumnsPointToTheTemplateAndExplicitMappingWorks() {
        val r = CourseCsvImporter.import("名字,时间\n高数,周一\n".toByteArray(), 18)
        assertTrue(r.rows.isEmpty())
        assertTrue(r.errors.single().reason.contains("课程名"))
        val mapped = CourseCsvImporter.import(
            "名字,哪天,第几节起,第几节止\n高数,周二,3,4\n".toByteArray(), 18,
            mapOf(CourseColumn.NAME to 0, CourseColumn.WEEKDAY to 1, CourseColumn.START_SECTION to 2, CourseColumn.END_SECTION to 3),
        )
        assertEquals(DayOfWeek.TUESDAY, mapped.rows.single().weekday)
        assertEquals("1-18", mapped.rows.single().weekPattern)
    }

    @Test
    fun weekdayForms() {
        mapOf("1" to DayOfWeek.MONDAY, "周一" to DayOfWeek.MONDAY, "星期日" to DayOfWeek.SUNDAY, "周天" to DayOfWeek.SUNDAY,
            "Mon" to DayOfWeek.MONDAY, "friday" to DayOfWeek.FRIDAY, "7" to DayOfWeek.SUNDAY)
            .forEach { (raw, day) -> assertEquals(raw, day, CourseCsvImporter.parseWeekday(raw)) }
        assertEquals(null, CourseCsvImporter.parseWeekday("8"))
    }

    /** R28.3: importing the same file twice creates nothing the second time. */
    @Test
    fun importingTheSameFileTwiceAddsNothing() {
        val ledger = ImportLedger()
        val first = CourseCsvImporter.import(twentyCourses().toByteArray(), 18).rows
        val second = CourseCsvImporter.import(twentyCourses().toByteArray(), 18).rows
        assertEquals(20, ledger.admit(first) { ledger.key("CSV", it.sourceId, it.ruleHash) }.size)
        assertEquals(0, ledger.admit(second) { ledger.key("CSV", it.sourceId, it.ruleHash) }.size)
    }

    /** R28.4: clashing rows are detected before anything is written. */
    @Test
    fun clashingRowsAreReported() {
        val csv = "$header\n高数,a,A,1,1,2,1-16\n英语,b,B,1,2,3,1-8\n体育,c,C,1,1,2,17-18\n"
        val rows = CourseCsvImporter.import(csv.toByteArray(), 18).rows
        val slots = rows.map { CourseSlot("l${it.line}", "c${it.line}", it.weekday, it.startSection, it.endSection, it.weekPattern) }
        assertEquals(listOf("l2" to "l3"), CourseScheduler.conflicts(slots, 18).map { it.first.id to it.second.id })
    }
}
