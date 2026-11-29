package com.yoyo.reminder.core.domain.importing.edu

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Reads what the import WebView captured from a 教务 system (JSON from its timetable endpoint, or page HTML). */
object EduParsers {
    const val NO_DATA = "没有在页面里找到课表数据，请先在教务系统里打开「我的课表」页面，或改用 AI 识别"

    fun parse(
        system: EduSystem,
        payload: String,
    ): EduParseResult {
        val result =
            when (system) {
                EduSystem.ZF -> ZfParser.parse(payload)
                EduSystem.QZ -> QzParser.parse(payload)
                EduSystem.URP -> UrpParser.parse(payload)
                EduSystem.EAMS -> EamsParser.parse(payload)
                EduSystem.AUTO -> detect(payload)?.let { parse(it, payload) } ?: EduParseResult(emptyList(), listOf(NO_DATA))
            }
        return if (result.courses.isEmpty() && result.errors.isEmpty()) EduParseResult(emptyList(), listOf(NO_DATA)) else result
    }

    /** Recognises the system from the captured content itself, for pages opened without choosing a system. */
    fun detect(payload: String): EduSystem? =
        when {
            payload.contains("\"kbList\"") -> EduSystem.ZF
            payload.contains("\"xkxx\"") -> EduSystem.URP
            payload.contains("TaskActivity") -> EduSystem.EAMS
            payload.contains("kbtable") || payload.contains("class=\"kbcontent\"") -> EduSystem.QZ
            else -> null
        }

    internal fun json(text: String): JsonElement? = runCatching { Json.parseToJsonElement(text.trim()) }.getOrNull()

    internal fun JsonElement?.str(): String = (this as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    internal fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.trim()?.toIntOrNull() }

    /** "1-2" / "3" / "1-2节" → 1..2. */
    internal fun sections(raw: String): IntRange? {
        val nums = Regex("\\d+").findAll(raw).map { it.value.toInt() }.toList()
        return if (nums.isEmpty()) null else nums.min()..nums.max()
    }
}

/**
 * 正方教务 (ZFsoft, jwglxt): `kbcx/xskbcx_cxXsgrkb.html` returns `{"kbList":[{kcmc, xm, cdmc, xqj, jcs, zcd}]}`.
 * xqj is the weekday (1 = Monday), jcs the sections ("1-2"), zcd the weeks ("1-16周,18周(双)").
 */
object ZfParser {
    fun parse(payload: String): EduParseResult {
        val list =
            (EduParsers.json(payload) as? JsonObject)?.get("kbList") as? JsonArray
                ?: return EduParseResult(emptyList(), listOf("正方教务没有返回课表数据（可能登录已过期，或本学期还没有排课）"))
        val errors = ArrayList<String>()
        val courses =
            list.mapNotNull { item ->
                val o = item as? JsonObject ?: return@mapNotNull null
                with(EduParsers) {
                    val name = o["kcmc"].str()
                    val range = sections(o["jcs"].str())
                    val day = o["xqj"].int()
                    if (name.isEmpty() || range == null || day == null) {
                        errors += "跳过一条无法识别的课程：$name"
                        null
                    } else {
                        EduCourse(name, o["xm"].str(), o["cdmc"].str(), day, range.first, range.last, EduWeeks.parse(o["zcd"].str()))
                    }
                }
            }
        return EduParseResult(courses, errors)
    }
}

/**
 * 强智教务 (jsxsd): `xskb/xskb_list.do` renders `table#kbtable`; each row is one 大节, each `div.kbcontent` one day.
 * A cell lists courses separated by dashes; each course is its name followed by
 * `<font title="老师">`, `<font title="周次(节次)">1-16(周)[01-02节]` and `<font title="教室">`.
 */
object QzParser {
    private val ml = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private val table = Regex("<table[^>]*id=[\"']kbtable[\"'][^>]*>(.*?)</table>", ml)
    private val row = Regex("<tr[^>]*>(.*?)</tr>", ml)
    private val cell = Regex("<div[^>]*class=[\"']kbcontent[\"'][^>]*>(.*?)</div>", ml)
    private val font = Regex("<font[^>]*title=[\"']([^\"']*)[\"'][^>]*>(.*?)</font>", ml)
    private val separator = Regex("-{5,}")
    private val sectionTag = Regex("\\[([0-9\\-]+)节]")
    private const val SECTIONS_PER_ROW = 2

    fun parse(payload: String): EduParseResult {
        val body = table.find(payload)?.groupValues?.get(1) ?: payload
        val courses = ArrayList<EduCourse>()
        var rowIndex = 0
        for (r in row.findAll(body)) {
            val days = cell.findAll(r.groupValues[1]).toList()
            if (days.isEmpty()) continue
            days.forEachIndexed { d, m ->
                for (entry in m.groupValues[1].split(separator)) {
                    entry(entry, d + 1, rowIndex)?.let { courses += it }
                }
            }
            rowIndex++
        }
        return EduParseResult(courses, emptyList())
    }

    private fun entry(
        html: String,
        weekday: Int,
        rowIndex: Int,
    ): EduCourse? {
        val fields = font.findAll(html).associate { it.groupValues[1].trim() to HtmlText.text(it.groupValues[2]) }
        val name = HtmlText.text(font.replace(html, "")).lines().firstOrNull()?.trim().orEmpty()
        if (name.isEmpty()) return null
        val timing = fields.entries.firstOrNull { it.key.startsWith("周次") }?.value.orEmpty()
        val range =
            sectionTag.find(timing)?.let { EduParsers.sections(it.groupValues[1]) }
                ?: (rowIndex * SECTIONS_PER_ROW + 1)..(rowIndex * SECTIONS_PER_ROW + SECTIONS_PER_ROW)
        val weeks = EduWeeks.parse(sectionTag.replace(timing, "").replace("(周)", "").replace("(单周)", "单").replace("(双周)", "双"))
        return EduCourse(name, fields["老师"].orEmpty(), fields["教室"].orEmpty(), weekday, range.first, range.last, weeks)
    }
}

/**
 * URP 综合教务: `student/courseSelect/thisSemesterCurriculum/ajaxStudentSchedule/.../callback` returns
 * `{"xkxx":[{"<id>":{courseName, attendClassTeacher, timeAndPlaceList:[{classDay, classSessions,
 * continuingSession, classWeek:"1111…0", teachingBuildingName, classroomName}]}}]}`.
 */
object UrpParser {
    fun parse(payload: String): EduParseResult {
        val groups =
            (EduParsers.json(payload) as? JsonObject)?.get("xkxx") as? JsonArray
                ?: return EduParseResult(emptyList(), listOf("URP 教务没有返回课表数据（可能登录已过期）"))
        val courses =
            groups.flatMap { g -> (g as? JsonObject)?.values.orEmpty() }
                .mapNotNull { it as? JsonObject }
                .flatMap { course(it) }
        return EduParseResult(courses, emptyList())
    }

    private fun course(o: JsonObject): List<EduCourse> =
        with(EduParsers) {
            val name = o["courseName"].str()
            val teacher = o["attendClassTeacher"].str().replace("*", "").trim()
            val places = o["timeAndPlaceList"] as? JsonArray ?: return emptyList()
            places.mapNotNull { p ->
                val t = p as? JsonObject ?: return@mapNotNull null
                val day = t["classDay"].int()
                val start = t["classSessions"].int()
                val length = t["continuingSession"].int() ?: 1
                if (name.isEmpty() || day == null || start == null) return@mapNotNull null
                val place =
                    listOf(t["teachingBuildingName"].str(), t["classroomName"].str())
                        .filter { it.isNotEmpty() }.distinct().joinToString(" ")
                EduCourse(name, teacher, place, day, start, start + length - 1, EduWeeks.fromBits(t["classWeek"].str(), 1))
            }
        }
}

/**
 * 树维 / 金智 EAMS (courseTableForStd): the page script builds `new TaskActivity(teacherId, teacherName, courseId,
 * courseName, roomId, roomName, weekState, …)` followed by `index = day*unitCount + unit;` lines (both 0-based).
 * weekState character i is week i.
 */
object EamsParser {
    private val activity = Regex("new\\s+TaskActivity\\((.*?)\\)\\s*;", RegexOption.DOT_MATCHES_ALL)
    private val index = Regex("index\\s*=\\s*(\\d+)\\s*\\*\\s*unitCount\\s*\\+\\s*(\\d+)\\s*;")
    private val teacherNames = Regex("name\\s*:\\s*[\"']([^\"']*)[\"']")
    private val teacherList = Regex("actTeachers\\s*=\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL)
    private val courseCode = Regex("\\s*\\([A-Za-z0-9.\\-_]+\\)\\s*$")
    private const val TEACHER = 1
    private const val NAME = 3
    private const val ROOM = 5
    private const val WEEKS = 6

    fun parse(payload: String): EduParseResult {
        val starts = activity.findAll(payload).toList()
        val courses =
            starts.mapIndexedNotNull { i, m ->
                val args = arguments(m.groupValues[1])
                if (args.size <= WEEKS) return@mapIndexedNotNull null
                val until = starts.getOrNull(i + 1)?.range?.first ?: payload.length
                val slots =
                    index.findAll(payload.substring(m.range.last, until))
                        .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
                if (slots.isEmpty()) return@mapIndexedNotNull null
                EduCourse(
                    courseCode.replace(args[NAME].value, ""),
                    teacher(args[TEACHER], payload.substring(0, m.range.first)),
                    args[ROOM].value,
                    slots.first().first + 1,
                    slots.minOf { it.second } + 1,
                    slots.maxOf { it.second } + 1,
                    EduWeeks.fromBits(args[WEEKS].value, 0),
                )
            }
        return EduParseResult(courses, emptyList())
    }

    private data class Arg(val value: String, val literal: Boolean)

    /** The teacher is either a string literal or `actTeacherName.join(',')` over the `actTeachers` array just before. */
    private fun teacher(
        arg: Arg,
        before: String,
    ): String =
        if (arg.literal) {
            arg.value
        } else {
            teacherList.findAll(before).lastOrNull()
                ?.let { list -> teacherNames.findAll(list.groupValues[1]).map { it.groupValues[1] }.joinToString(",") }
                .orEmpty()
        }

    /** Splits a JavaScript argument list on top-level commas; string literals are unquoted. */
    private fun arguments(src: String): List<Arg> {
        val out = ArrayList<Arg>()
        val cur = StringBuilder()
        var quote: Char? = null
        var escaped = false
        var depth = 0
        for (c in src) {
            if (quote != null) {
                cur.append(c)
                if (!escaped && c == quote) quote = null
                escaped = !escaped && c == '\\'
                continue
            }
            when (c) {
                '"', '\'' -> quote = c
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
            }
            if (c == ',' && depth == 0) {
                out += arg(cur.toString())
                cur.setLength(0)
            } else {
                cur.append(c)
            }
        }
        out += arg(cur.toString())
        return out
    }

    private fun arg(raw: String): Arg {
        val t = raw.trim()
        val literal = t.length >= 2 && (t.first() == '"' || t.first() == '\'') && t.last() == t.first()
        return if (literal) Arg(t.substring(1, t.length - 1).replace("\\\"", "\"").replace("\\'", "'"), true) else Arg(t, false)
    }
}
