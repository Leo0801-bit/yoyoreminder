package com.yoyo.reminder.core.domain.importing

import com.yoyo.reminder.core.domain.timetable.WeekPatternParser
import com.yoyo.reminder.core.domain.validation.FieldLimits
import com.yoyo.reminder.core.domain.validation.LimitedField
import java.security.MessageDigest
import java.time.DayOfWeek

/** One course row before validation; [weekdayRaw] is only used in the error text. */
data class CourseRowInput(
    val line: Int,
    val name: String,
    val teacher: String,
    val location: String,
    val weekday: DayOfWeek?,
    val weekdayRaw: String,
    val start: Int?,
    val end: Int?,
    val weeksRaw: String,
)

sealed interface CourseRowOutcome {
    data class Ok(val row: ImportedCourseRow) : CourseRowOutcome

    data class Bad(val error: RowError) : CourseRowOutcome
}

/**
 * Validation and idempotency hashes shared by every course import source (CSV, 教务系统, AI): the same course
 * imported twice from any source gets the same sourceId / ruleHash, so the import ledger skips it (R27.3).
 */
object CourseRows {
    const val MAX_SECTION = 12
    private const val HASH_CHARS = 24

    fun build(
        input: CourseRowInput,
        totalWeeks: Int,
    ): CourseRowOutcome {
        val problems =
            buildList {
                if (!FieldLimits.check(LimitedField.COURSE_NAME, input.name).ok) add("课程名需为 1–100 个字符")
                if (!FieldLimits.check(LimitedField.TEACHER, input.teacher).ok) add("教师最多 100 个字符")
                if (!FieldLimits.check(LimitedField.LOCATION, input.location).ok) add("教室最多 100 个字符")
                if (input.weekday == null) add("星期无法识别：${input.weekdayRaw}")
                if (!validSections(input.start, input.end)) add("节次需为 1–12 且开始不晚于结束")
            }
        if (problems.isNotEmpty()) return CourseRowOutcome.Bad(RowError(input.line, problems.joinToString("；")))
        val weekday = requireNotNull(input.weekday)
        val start = requireNotNull(input.start)
        val end = requireNotNull(input.end)
        val parsed = WeekPatternParser.parse(input.weeksRaw, totalWeeks)
        val ruleHash = sha("$weekday|$start|$end|${parsed.weeks}")
        val sourceId = sha("${input.name.lowercase()}|${input.teacher}|${input.location}|$ruleHash")
        return CourseRowOutcome.Ok(
            ImportedCourseRow(
                input.line, input.name, input.teacher, input.location, weekday, start, end, input.weeksRaw,
                parsed.needsConfirmation, sourceId, ruleHash,
            ),
        )
    }

    private fun validSections(
        start: Int?,
        end: Int?,
    ): Boolean = if (start == null || end == null) false else start in 1..MAX_SECTION && end in start..MAX_SECTION

    private fun sha(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(HASH_CHARS)
}
