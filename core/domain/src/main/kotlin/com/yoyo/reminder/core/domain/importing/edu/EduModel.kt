package com.yoyo.reminder.core.domain.importing.edu

import com.yoyo.reminder.core.domain.importing.CourseRowInput
import com.yoyo.reminder.core.domain.importing.CourseRowOutcome
import com.yoyo.reminder.core.domain.importing.CourseRows
import com.yoyo.reminder.core.domain.importing.CsvImportResult
import com.yoyo.reminder.core.domain.importing.ImportedCourseRow
import com.yoyo.reminder.core.domain.importing.RowError
import com.yoyo.reminder.core.domain.timetable.WeekSet
import java.time.DayOfWeek
import java.time.LocalTime

/**
 * The academic-affairs (教务) systems whose timetable data can be read without AI. The ids are part of the
 * staged import file name, so they must stay stable.
 */
enum class EduSystem(val id: String, val label: String) {
    AUTO("auto", "自动识别"),
    ZF("zf", "正方教务"),
    QZ("qz", "强智教务"),
    URP("urp", "URP 教务"),
    EAMS("eams", "树维 / 金智 EAMS"),
    ;

    companion object {
        fun of(id: String): EduSystem? = entries.firstOrNull { it.id == id }
    }
}

/**
 * One course meeting read from a 教务 system or from AI output. [weeks] empty means "not stated".
 * For international / time-based schedules (e.g. "MWF 10:00 AM - 10:50 AM") where period numbers do not exist,
 * [startSection] may be 0 and [startTime] / [endTime] carry the exact clock times.
 */
data class EduCourse(
    val name: String,
    val teacher: String,
    val location: String,
    val weekday: Int,
    val startSection: Int,
    val endSection: Int,
    val weeks: List<Int>,
    val startTime: LocalTime? = null,
    val endTime: LocalTime? = null,
)

data class EduParseResult(val courses: List<EduCourse>, val errors: List<String>)

/** Week lists in the spellings 教务 systems use: "1-16周", "1-15周(单)", "2,4,6(周)", "3-17(双周)". */
object EduWeeks {
    private val segment = Regex("^(\\d{1,2})(?:-(\\d{1,2}))?$")

    fun parse(raw: String): List<Int> {
        val text = raw.replace('，', ',').replace('、', ',').replace('－', '-').replace('—', '-').replace('~', '-')
        val out = sortedSetOf<Int>()
        for (part in text.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val odd = part.contains('单') || part.contains("odd", ignoreCase = true)
            val even = part.contains('双') || part.contains("even", ignoreCase = true)
            val digits = part.replace(Regex("[^0-9-]"), "").trim('-')
            val m = segment.matchEntire(digits) ?: continue
            val from = m.groupValues[1].toInt()
            val to = m.groupValues[2].ifEmpty { m.groupValues[1] }.toInt()
            out += (from..to).filter { w -> parity(w, odd, even) }
        }
        return out.toList()
    }

    private fun parity(
        week: Int,
        odd: Boolean,
        even: Boolean,
    ): Boolean =
        when {
            odd -> week % 2 == 1
            even -> week % 2 == 0
            else -> true
        }

    /** "0111100…": character i set means week i ([firstWeek] = the week of character 0). */
    fun fromBits(
        bits: String,
        firstWeek: Int,
    ): List<Int> = bits.mapIndexedNotNull { i, c -> if (c == '1') i + firstWeek else null }
}

/**
 * Converts parsed courses into import rows through the same validation and hashing as CSV ([CourseRows]), so the
 * preview, conflict check and import ledger stay one code path. Weeks outside 1..[totalWeeks] are dropped; a
 * course without weeks gets the whole semester, marked for confirmation.
 */
object EduImport {
    /**
     * Maps time-only courses (startSection <= 0 with startTime/endTime) onto 1..12 section slots.
     * Returns the resolved [EduParseResult] plus an optional custom section time list when time blocks were synthesized.
     */
    fun resolveTimeCourses(
        parsed: EduParseResult,
        existingSections: List<Pair<LocalTime, LocalTime>> = emptyList(),
    ): Pair<EduParseResult, List<Pair<LocalTime, LocalTime>>?> {
        if (parsed.courses.none { it.startSection <= 0 && it.startTime != null && it.endTime != null }) {
            return parsed to null
        }
        val blocks = linkedSetOf<Pair<LocalTime, LocalTime>>()
        existingSections.forEach { (s, e) ->
            if (parsed.courses.any { it.startSection in 1..existingSections.size }) blocks += s to e
        }
        parsed.courses.forEach { c ->
            if (c.startSection <= 0 && c.startTime != null && c.endTime != null && c.endTime.isAfter(c.startTime)) {
                blocks += c.startTime to c.endTime
            }
        }
        val sorted = blocks.sortedWith(compareBy({ it.first }, { it.second })).take(CourseRows.MAX_SECTION)
        if (sorted.isEmpty()) return parsed to null

        val mapped = parsed.courses.map { c ->
            if (c.startSection > 0 || c.startTime == null || c.endTime == null) {
                c
            } else {
                val exact = sorted.indexOfFirst { it.first == c.startTime && it.second == c.endTime }
                val idx = if (exact >= 0) {
                    exact + 1
                } else {
                    sorted.indices.minByOrNull { i ->
                        kotlin.math.abs(sorted[i].first.toSecondOfDay() - c.startTime.toSecondOfDay())
                    }?.plus(1) ?: 1
                }
                c.copy(startSection = idx, endSection = idx)
            }
        }
        return EduParseResult(mapped, parsed.errors) to sorted
    }

    fun toResult(
        parsed: EduParseResult,
        totalWeeks: Int,
        label: String,
    ): CsvImportResult {
        val rows = ArrayList<ImportedCourseRow>()
        val errors = parsed.errors.map { RowError(0, it) }.toMutableList()
        parsed.courses.forEachIndexed { i, c ->
            val line = i + 1
            val weeks = c.weeks.filter { it in 1..totalWeeks }
            val dropped = c.weeks.size - weeks.size
            val pattern = if (weeks.isEmpty()) "1-$totalWeeks" else WeekSet.of(weeks).toString()
            val input =
                CourseRowInput(
                    line, c.name.trim(), c.teacher.trim(), c.location.trim(),
                    c.weekday.takeIf { it in 1..DayOfWeek.entries.size }?.let { DayOfWeek.of(it) }, c.weekday.toString(),
                    c.startSection, c.endSection, pattern,
                )
            when (val r = CourseRows.build(input, totalWeeks)) {
                is CourseRowOutcome.Ok -> rows += r.row.copy(weeksNeedConfirmation = r.row.weeksNeedConfirmation || weeks.isEmpty())
                is CourseRowOutcome.Bad -> errors += r.error.copy(reason = "${c.name}：${r.error.reason}")
            }
            if (dropped > 0) errors += RowError(line, "${c.name}：有 $dropped 个周次超出本学期 $totalWeeks 周，已忽略")
        }
        return CsvImportResult(rows, errors, label, emptyMap())
    }
}
