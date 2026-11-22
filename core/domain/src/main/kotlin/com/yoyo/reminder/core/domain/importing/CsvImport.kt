package com.yoyo.reminder.core.domain.importing

import com.yoyo.reminder.core.domain.timetable.WeekPatternParser
import com.yoyo.reminder.core.domain.validation.FieldLimits
import com.yoyo.reminder.core.domain.validation.LimitedField
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.time.DayOfWeek

data class DecodedText(val text: String, val charset: String)

/**
 * CSV files come as UTF-8, UTF-8 with BOM or, from Chinese Excel, GBK (T18). A BOM wins; otherwise the
 * bytes are tried as strict UTF-8 and fall back to GBK.
 */
object TextDecoder {
    fun decode(bytes: ByteArray): DecodedText {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return DecodedText(String(bytes, 3, bytes.size - 3, Charsets.UTF_8), "UTF-8-BOM")
        }
        val strict = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            DecodedText(strict.decode(ByteBuffer.wrap(bytes)).toString(), "UTF-8")
        } catch (_: CharacterCodingException) {
            DecodedText(String(bytes, Charset.forName("GBK")), "GBK")
        }
    }
}

/** RFC 4180 reader: quoted fields, doubled quotes, embedded commas and line breaks, CRLF or LF. */
object CsvReader {
    fun read(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { field.append('"'); i++ }
                quoted && c == '"' -> quoted = false
                quoted -> field.append(c)
                c == '"' && field.isEmpty() -> quoted = true
                c == ',' -> { row += field.toString(); field.setLength(0) }
                c == '\r' -> Unit
                c == '\n' -> { row += field.toString(); field.setLength(0); rows += row; row = ArrayList() }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row += field.toString(); rows += row }
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }
}

enum class CourseColumn { NAME, TEACHER, LOCATION, WEEKDAY, START_SECTION, END_SECTION, WEEKS }

data class ImportedCourseRow(
    val line: Int,
    val name: String,
    val teacher: String,
    val location: String,
    val weekday: DayOfWeek,
    val startSection: Int,
    val endSection: Int,
    val weekPattern: String,
    /** The week pattern could not be parsed and falls back to every week; shown in red (PRD 3.4). */
    val weeksNeedConfirmation: Boolean,
    val sourceId: String,
    val ruleHash: String,
)

data class RowError(val line: Int, val reason: String)

data class CsvImportResult(val rows: List<ImportedCourseRow>, val errors: List<RowError>, val charset: String, val mapping: Map<CourseColumn, Int>)

/** Course CSV import (PRD 8.1, R28.2): template, column mapping, preview, per-row errors; bad rows are skipped. */
object CourseCsvImporter {
    val TEMPLATE_HEADER = listOf("课程名", "教师", "教室", "星期", "开始节次", "结束节次", "周次")

    private val aliases: Map<CourseColumn, Set<String>> = mapOf(
        CourseColumn.NAME to setOf("课程名", "课程", "课程名称", "name", "course"),
        CourseColumn.TEACHER to setOf("教师", "老师", "任课教师", "teacher"),
        CourseColumn.LOCATION to setOf("教室", "地点", "上课地点", "location", "room"),
        CourseColumn.WEEKDAY to setOf("星期", "周几", "weekday", "day"),
        CourseColumn.START_SECTION to setOf("开始节次", "起始节次", "开始节", "start"),
        CourseColumn.END_SECTION to setOf("结束节次", "结束节", "end"),
        CourseColumn.WEEKS to setOf("周次", "上课周次", "weeks"),
    )

    private val weekdayWords = mapOf(
        "一" to 1, "二" to 2, "三" to 3, "四" to 4, "五" to 5, "六" to 6, "日" to 7, "天" to 7, "七" to 7,
        "mon" to 1, "tue" to 2, "wed" to 3, "thu" to 4, "fri" to 5, "sat" to 6, "sun" to 7,
    )

    fun autoMapping(header: List<String>): Map<CourseColumn, Int> {
        val normalized = header.map { it.trim().lowercase() }
        return aliases.mapNotNull { (col, names) -> normalized.indexOfFirst { it in names }.takeIf { it >= 0 }?.let { col to it } }.toMap()
    }

    fun import(bytes: ByteArray, totalWeeks: Int, mapping: Map<CourseColumn, Int>? = null): CsvImportResult {
        val decoded = TextDecoder.decode(bytes)
        val table = CsvReader.read(decoded.text)
        if (table.isEmpty()) return CsvImportResult(emptyList(), listOf(RowError(0, "文件没有内容")), decoded.charset, emptyMap())
        val map = mapping ?: autoMapping(table.first())
        val required = listOf(CourseColumn.NAME, CourseColumn.WEEKDAY, CourseColumn.START_SECTION, CourseColumn.END_SECTION)
        val missing = required.filter { it !in map }
        if (missing.isNotEmpty()) {
            return CsvImportResult(emptyList(), listOf(RowError(1, "缺少列：${missing.joinToString()}，请按模板 ${TEMPLATE_HEADER.joinToString(",")}")), decoded.charset, map)
        }
        val rows = ArrayList<ImportedCourseRow>()
        val errors = ArrayList<RowError>()
        for ((idx, cells) in table.drop(1).withIndex()) {
            val line = idx + 2
            fun cell(c: CourseColumn) = map[c]?.let { cells.getOrNull(it)?.trim() } ?: ""
            val name = cell(CourseColumn.NAME)
            val teacher = cell(CourseColumn.TEACHER)
            val location = cell(CourseColumn.LOCATION)
            val problems = buildList {
                if (!FieldLimits.check(LimitedField.COURSE_NAME, name).ok) add("课程名需为 1–100 个字符")
                if (!FieldLimits.check(LimitedField.TEACHER, teacher).ok) add("教师最多 100 个字符")
                if (!FieldLimits.check(LimitedField.LOCATION, location).ok) add("教室最多 100 个字符")
            }.toMutableList()
            val weekday = parseWeekday(cell(CourseColumn.WEEKDAY)).also { if (it == null) problems += "星期无法识别：${cell(CourseColumn.WEEKDAY)}" }
            val start = cell(CourseColumn.START_SECTION).toIntOrNull()
            val end = cell(CourseColumn.END_SECTION).toIntOrNull()
            if (start == null || end == null || start !in 1..12 || end !in 1..12 || start > end) {
                problems += "节次需为 1–12 且开始不晚于结束"
            }
            if (problems.isNotEmpty()) {
                errors += RowError(line, problems.joinToString("；"))
                continue
            }
            val weeksRaw = cell(CourseColumn.WEEKS).ifEmpty { "1-$totalWeeks" }
            val parsed = WeekPatternParser.parse(weeksRaw, totalWeeks)
            val ruleHash = sha("${weekday!!}|$start|$end|${parsed.weeks}")
            val sourceId = sha("${name.lowercase()}|$teacher|$location|$ruleHash")
            rows += ImportedCourseRow(line, name, teacher, location, weekday, start!!, end!!, weeksRaw, parsed.needsConfirmation, sourceId, ruleHash)
        }
        return CsvImportResult(rows, errors, decoded.charset, map)
    }

    fun parseWeekday(raw: String): DayOfWeek? {
        val s = raw.trim().lowercase().removePrefix("星期").removePrefix("周").removePrefix("礼拜")
        s.toIntOrNull()?.let { return if (it in 1..7) DayOfWeek.of(it) else null }
        return weekdayWords[s.take(3)]?.let { DayOfWeek.of(it) } ?: weekdayWords[s]?.let { DayOfWeek.of(it) }
    }

    private fun sha(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
}

/** Import idempotency (PRD R27.3, R28.3): one record per sourceType + sourceId + ruleHash. */
class ImportLedger(existing: Collection<String> = emptyList()) {
    private val keys = existing.toMutableSet()

    fun key(sourceType: String, sourceId: String, ruleHash: String) = "$sourceType|$sourceId|$ruleHash"

    /** Returns the items that are new; repeated imports of the same file add nothing. */
    fun <T> admit(items: List<T>, keyOf: (T) -> String): List<T> = items.filter { keys.add(keyOf(it)) }
}
