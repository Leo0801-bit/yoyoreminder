package com.yoyo.reminder.core.domain.importing.edu

import com.yoyo.reminder.core.domain.importing.CourseCsvImporter
import com.yoyo.reminder.core.domain.importing.edu.EduParsers.int
import com.yoyo.reminder.core.domain.importing.edu.EduParsers.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalTime

/** Prompts for AI timetable recognition (web page text, pasted text or a screenshot — Chinese periods or US/EU clock times). */
object AiPrompts {
    /** Upper bound of page text sent to the model; a semester timetable page is far below it once compacted. */
    const val MAX_PAGE_CHARS = 60_000

    val COURSE_SYSTEM =
        """
        你是多语言课程表数据抽取器（支持中国高校「第几节」课表及欧美高校「MWF / TuTh + 具体起止时间 AM/PM」课表）。请从用户提供的内容（网页文字、纯文本或课表截图）中提取课程，严格只输出一个 JSON 对象，第一个字符必须是 {，不要代码块围栏，不要任何说明。

        输出结构（两种时间表示二选一）：
        A. 原文有节次编号（第1-2节）：
        {"courses":[{"name":"课程名","teacher":"教师","location":"上课地点","weekday":1,"startSection":1,"endSection":2,"weeks":[1,2,3]}]}
        B. 原文无节次、只有具体起止时间（如 MWF 10:00 AM - 10:50 AM 或 TuTh 2:30 PM - 3:45 PM）：
        {"courses":[{"name":"CS 101","teacher":"Prof. Smith","location":"Hall 201","weekdays":[1,3,5],"startTime":"10:00","endTime":"10:50","weeks":[]}]}

        规则：
        1) weekday 是 1-7 的数字（1=周一/Mon，2=周二/Tue，3=周三/Wed，4=周四/Thu，5=周五/Fri，6=周六/Sat，7=周日/Sun）。若同一时段在每周多天上课（如 MWF=1,3,5；TuTh/TR=2,4），可用 weekdays 数组表示，或拆成多条记录。
        2) 若课表标注了「第几节」，填 startSection / endSection（从 1 开始连续编号）；若课表只写了具体时间（如 10:00 AM - 10:50 AM、14:30-15:45），统一换算为 24 小时制 HH:mm 填入 startTime 和 endTime（如 2:30 PM → "14:30"），不要臆造节次。
        3) weeks 是上课周次的数字数组，如「1-16周」→ [1..16]，「1-15周(单)」→ [1,3,5,...,15]。欧美课表或原文没写周次时输出 []，不要臆造。
        4) 同一课程的不同上课时间拆成多条记录。
        5) teacher 只放教师名，location 只放教室/地点；没有则为空字符串。
        6) 忽略学分、课程号、考试日期、选课状态等无关信息。
        7) 找不到任何课程时输出 {"courses":[]}。
        8) 必须完整：逐列、逐行检查所有课程格子，不要遗漏、不要只输出示例。
        9) 课程名照抄原文，同一门课每条记录的名称必须完全一致。
        10) 输出紧凑 JSON（不要缩进和换行），以免超长被截断。
        """.trimIndent()

    fun courseUser(
        source: String,
        content: String,
    ): String = "来源：$source\n\n以下是需要识别的内容：\n\n$content"
}

/** Reads the model's answer. Tolerates code fences, prose around the JSON, string numbers, "MWF"/"TuTh" and AM/PM clock times. */
object AiCourseJson {
    private val TIME_REGEX = Regex("^(\\d{1,2}):(\\d{2})\\s*(am|pm|a\\.m\\.|p\\.m\\.)?$", RegexOption.IGNORE_CASE)

    fun parse(answer: String): EduParseResult {
        val list =
            when (val root = extract(answer)) {
                is JsonArray -> root
                is JsonObject -> (root["courses"] ?: root["data"]) as? JsonArray ?: JsonArray(emptyList())
                else -> return EduParseResult(emptyList(), listOf(NOT_JSON))
            }
        val errors = ArrayList<String>()
        val courses = ArrayList<EduCourse>()
        for (o in list.filterIsInstance<JsonObject>()) {
            val parsed = courseEntries(o)
            if (parsed.isEmpty()) {
                errors += "跳过一条信息不完整的课程：${(o["name"] ?: o["courseName"]).str()}"
            } else {
                courses += parsed
            }
        }
        return EduParseResult(courses, errors)
    }

    private fun courseEntries(o: JsonObject): List<EduCourse> {
        val name = (o["name"] ?: o["courseName"]).str().trim()
        if (name.isEmpty()) return emptyList()
        val days = extractWeekdays(o)
        if (days.isEmpty()) return emptyList()

        val startSec = o["startSection"].int()
        val endSec = o["endSection"].int() ?: startSec
        val startTime = parseClockTime((o["startTime"] ?: o["start_time"]).str())
        val endTime = parseClockTime((o["endTime"] ?: o["end_time"]).str())

        val hasSections = startSec != null && startSec > 0
        val hasTimes = startTime != null && endTime != null && endTime.isAfter(startTime)
        if (!hasSections && !hasTimes) return emptyList()

        val teacher = o["teacher"].str()
        val location = (o["location"] ?: o["room"]).str()
        val weekList = weeks(o["weeks"])
        return days.map { day ->
            EduCourse(
                name = name,
                teacher = teacher,
                location = location,
                weekday = day,
                startSection = if (hasSections) startSec!! else 0,
                endSection = if (hasSections) (endSec ?: startSec!!) else 0,
                weeks = weekList,
                startTime = startTime,
                endTime = endTime,
            )
        }
    }

    private fun extractWeekdays(o: JsonObject): List<Int> {
        val multi = o["weekdays"] ?: o["days"]
        if (multi is JsonArray) {
            val out = multi.flatMap { el -> el.int()?.takeIf { it in 1..7 }?.let(::listOf) ?: parseWeekdays(el.str()) }.distinct()
            if (out.isNotEmpty()) return out
        } else if (multi is JsonPrimitive) {
            val out = parseWeekdays(multi.str())
            if (out.isNotEmpty()) return out
        }
        val single = o["weekday"]
        single.int()?.takeIf { it in 1..7 }?.let { return listOf(it) }
        return parseWeekdays(single.str())
    }

    /** Parses "MWF" -> [1,3,5], "TuTh" / "TR" -> [2,4], "Mon/Wed/Fri", "周四", "Monday", or "1". */
    fun parseWeekdays(raw: String): List<Int> {
        val s = raw.trim()
        if (s.isEmpty()) return emptyList()
        s.toIntOrNull()?.takeIf { it in 1..7 }?.let { return listOf(it) }
        CourseCsvImporter.parseWeekday(s)?.let { return listOf(it.value) }

        val parts = s.split(Regex("[,/;&\\s]+")).filter { it.isNotBlank() }
        if (parts.size > 1) {
            val mapped = parts.flatMap(::parseWeekdays).distinct()
            if (mapped.isNotEmpty()) return mapped
        }

        val compact = s.replace(".", "").replace("-", "")
        if (compact.all { it.isLetter() }) {
            val tokens = ArrayList<Int>()
            var i = 0
            while (i < compact.length) {
                val rem = compact.substring(i)
                when {
                    rem.startsWith("Mon", true) -> { tokens += 1; i += 3 }
                    rem.startsWith("Tue", true) -> { tokens += 2; i += if (rem.startsWith("Tues", true)) 4 else 3 }
                    rem.startsWith("Wed", true) -> { tokens += 3; i += 3 }
                    rem.startsWith("Thu", true) -> { tokens += 4; i += if (rem.startsWith("Thur", true)) { if (rem.startsWith("Thurs", true)) 5 else 4 } else 3 }
                    rem.startsWith("Fri", true) -> { tokens += 5; i += 3 }
                    rem.startsWith("Sat", true) -> { tokens += 6; i += 3 }
                    rem.startsWith("Sun", true) -> { tokens += 7; i += 3 }
                    rem.startsWith("Tu", true) -> { tokens += 2; i += 2 }
                    rem.startsWith("Th", true) -> { tokens += 4; i += 2 }
                    rem.startsWith("Sa", true) -> { tokens += 6; i += 2 }
                    rem.startsWith("Su", true) -> { tokens += 7; i += 2 }
                    rem[0].equals('M', true) -> { tokens += 1; i += 1 }
                    rem[0].equals('T', true) -> { tokens += 2; i += 1 }
                    rem[0].equals('W', true) -> { tokens += 3; i += 1 }
                    rem[0].equals('R', true) -> { tokens += 4; i += 1 }
                    rem[0].equals('F', true) -> { tokens += 5; i += 1 }
                    else -> return emptyList()
                }
            }
            return tokens.distinct()
        }
        return emptyList()
    }

    /** Parses "10:00", "14:30", "10:00 AM", "2:30 PM", "12:15 pm". */
    fun parseClockTime(raw: String): LocalTime? {
        val m = TIME_REGEX.matchEntire(raw.trim()) ?: return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: return null
        if (minute !in 0..59) return null
        val ampm = m.groupValues[3].lowercase().replace(".", "")
        if (ampm == "pm") {
            if (hour !in 1..12) return null
            if (hour < 12) hour += 12
        } else if (ampm == "am") {
            if (hour !in 1..12) return null
            if (hour == 12) hour = 0
        }
        if (hour !in 0..23) return null
        return LocalTime.of(hour, minute)
    }

    private fun weeks(e: JsonElement?): List<Int> =
        when (e) {
            is JsonArray -> e.mapNotNull { it.int() }.distinct().sorted()
            is JsonPrimitive -> EduWeeks.parse(e.str())
            else -> emptyList()
        }

    const val NOT_JSON = "AI 返回的内容不是课表 JSON，请重试或换一种方式导入"

    private fun extract(answer: String): JsonElement? {
        val text = answer.replace("```json", "").replace("```", "")
        EduParsers.json(text)?.takeIf { it is JsonObject || it is JsonArray }?.let { return it }
        val start = text.indexOfFirst { it == '{' || it == '[' }
        val end = text.indexOfLast { it == '}' || it == ']' }
        return if (start in 0 until end) EduParsers.json(text.substring(start, end + 1)) else null
    }
}
