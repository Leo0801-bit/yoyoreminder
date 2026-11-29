package com.yoyo.reminder.core.domain.importing.edu

import com.yoyo.reminder.core.domain.importing.CourseCsvImporter
import com.yoyo.reminder.core.domain.importing.edu.EduParsers.int
import com.yoyo.reminder.core.domain.importing.edu.EduParsers.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Prompts for AI timetable recognition (web page text, pasted text or a screenshot). */
object AiPrompts {
    /** Upper bound of page text sent to the model; a semester timetable page is far below it once compacted. */
    const val MAX_PAGE_CHARS = 60_000

    val COURSE_SYSTEM =
        """
        你是课程表数据抽取器。请从用户提供的内容（教务系统网页文字、纯文本或课表截图）中提取课程，严格只输出一个 JSON 对象，第一个字符必须是 {，不要代码块围栏，不要任何说明。

        输出结构：
        {"courses":[{"name":"课程名","teacher":"教师","location":"上课地点","weekday":1,"startSection":1,"endSection":2,"weeks":[1,2,3]}]}

        规则：
        1) weekday 是 1-7 的数字，1=周一，7=周日。表格最左的星期列是周一，向右依次递增。
        2) startSection / endSection 是课表上标注的「第几节」，从 1 开始全天连续编号，直接使用原文的节次编号，不要按上午/下午自己推算。一个格子跨第 5、6 两行就是 5 到 6。
        3) weeks 是上课周次的数字数组，如「1-16周」→ [1..16]，「1-15周(单)」→ [1,3,5,...,15]，「2,4,6周」→ [2,4,6]。原文没写周次时输出 []，不要臆造整学期。
        4) 同一课程的不同时间段拆成多条记录。
        5) teacher 只放教师名，location 只放地点：「张三[广学楼510]」「张三(广学楼510)」都拆成 teacher=张三、location=广学楼510。没有则为空字符串。
        6) 忽略学分、课程号、班级、考试、选课状态等与上课时间无关的内容。
        7) 找不到任何课程时输出 {"courses":[]}。
        8) 必须完整：逐页、逐列（周一到周日）、逐行（每一节）检查，表格里每个有课的格子都要输出，一个格子里写了几门课（或同一门课的几段周次）就输出几条，不要遗漏、不要合并、不要只输出示例。表格下方「其他课程 / 实践课程 / 未安排时间」等列表中有星期和节次的也要输出。
        9) 课程名照抄原文，不要改写或简化（如「线性代数A」不要写成「线性代数」），同一门课每条记录的名称必须完全一致。
        10) 输出紧凑 JSON（不要缩进和换行），以免超长被截断。
        """.trimIndent()

    fun courseUser(
        source: String,
        content: String,
    ): String = "来源：$source\n\n以下是需要识别的内容：\n\n$content"
}

/** Reads the model's answer. Tolerates code fences, prose around the JSON, string numbers and "周一" weekdays. */
object AiCourseJson {
    fun parse(answer: String): EduParseResult {
        val list =
            when (val root = extract(answer)) {
                is JsonArray -> root
                is JsonObject -> (root["courses"] ?: root["data"]) as? JsonArray ?: JsonArray(emptyList())
                else -> return EduParseResult(emptyList(), listOf(NOT_JSON))
            }
        val errors = ArrayList<String>()
        val courses =
            list.filterIsInstance<JsonObject>().mapNotNull { o ->
                course(o).also { if (it == null) errors += "跳过一条信息不完整的课程：${o["name"].str()}" }
            }
        return EduParseResult(courses, errors)
    }

    private fun course(o: JsonObject): EduCourse? {
        val name = (o["name"] ?: o["courseName"]).str()
        val weekday = o["weekday"].int() ?: CourseCsvImporter.parseWeekday(o["weekday"].str())?.value
        val start = o["startSection"].int()
        if (name.isEmpty() || weekday == null || start == null) return null
        val end = o["endSection"].int() ?: start
        return EduCourse(name, o["teacher"].str(), (o["location"] ?: o["room"]).str(), weekday, start, end, weeks(o["weeks"]))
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
