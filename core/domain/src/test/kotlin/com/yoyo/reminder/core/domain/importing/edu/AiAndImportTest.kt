package com.yoyo.reminder.core.domain.importing.edu

import com.yoyo.reminder.core.domain.importing.CourseCsvImporter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.DayOfWeek

class AiAndImportTest {
    @Test
    fun `AI answer with fences, prose and loose types`() {
        val answer =
            """
            好的，以下是结果：
            ```json
            {"courses":[
              {"name":"思想道德与法治","teacher":"张三","location":"广学楼510","weekday":"周四","startSection":"3","endSection":4,"weeks":[1,2,3]},
              {"courseName":"体育","room":"操场","weekday":5,"startSection":7,"weeks":"1-15周(单)"},
              {"name":"缺星期","startSection":1,"endSection":2}
            ]}
            ```
            """.trimIndent()
        val r = AiCourseJson.parse(answer)
        assertEquals(EduCourse("思想道德与法治", "张三", "广学楼510", 4, 3, 4, listOf(1, 2, 3)), r.courses[0])
        assertEquals(EduCourse("体育", "", "操场", 5, 7, 7, (1..15 step 2).toList()), r.courses[1])
        assertEquals(1, r.errors.size)
    }

    @Test
    fun `AI answer as a bare array or garbage`() {
        assertEquals(1, AiCourseJson.parse("""[{"name":"A","weekday":1,"startSection":1,"endSection":2,"weeks":[]}]""").courses.size)
        assertTrue(AiCourseJson.parse("""{"courses":[]}""").courses.isEmpty())
        val bad = AiCourseJson.parse("抱歉，我无法识别")
        assertTrue(bad.courses.isEmpty())
        assertFalse(bad.errors.isEmpty())
        assertTrue(AiCourseJson.parse("\"text\"").courses.isEmpty())
        assertTrue(AiPrompts.courseUser("网页", "abc").endsWith("abc"))
        assertTrue(AiPrompts.COURSE_SYSTEM.contains("weekday"))
    }

    @Test
    fun `conversion shares CSV validation and hashes`() {
        val parsed =
            EduParseResult(
                listOf(
                    EduCourse("高等数学", "张三", "A101", 1, 1, 2, (1..16).toList()),
                    EduCourse("周视图课", "", "", 2, 3, 4, emptyList()),
                    EduCourse("超周课", "", "", 3, 1, 2, listOf(1, 19, 25)),
                    EduCourse("坏节次", "", "", 3, 13, 14, listOf(1)),
                    EduCourse("坏星期", "", "", 9, 1, 2, listOf(1)),
                ),
                listOf("提示"),
            )
        val r = EduImport.toResult(parsed, 18, "正方教务")
        assertEquals("正方教务", r.charset)
        assertEquals(3, r.rows.size)
        val first = r.rows[0]
        assertEquals(DayOfWeek.MONDAY, first.weekday)
        assertEquals("1-16", first.weekPattern)
        assertFalse(first.weeksNeedConfirmation)
        assertTrue(r.rows[1].weeksNeedConfirmation)
        assertEquals("1-18", r.rows[1].weekPattern)
        assertEquals("1", r.rows[2].weekPattern)
        // 提示 + 超周 + 坏节次 + 坏星期
        assertEquals(4, r.errors.size)

        // Same course through CSV gives the same idempotency keys, so the ledger skips re-imports across sources.
        val csv = CourseCsvImporter.import("课程名,教师,教室,星期,开始节次,结束节次,周次\n高等数学,张三,A101,1,1,2,1-16".toByteArray(), 18)
        assertEquals(csv.rows[0].sourceId, first.sourceId)
        assertEquals(csv.rows[0].ruleHash, first.ruleHash)
    }

    @Test
    fun `html text helpers`() {
        val html =
            """
            <html><head><title>t</title><style>.a{}</style></head><body>
            <script>var x = "<td>";</script><!-- c -->
            <table><tr><td>星期一</td><td>星期二</td></tr><tr><td>高数&nbsp;A101</td><td>&#x82f1;&#35821;</td></tr></table>
            </body></html>
            """.trimIndent()
        val c = HtmlText.compact(html, 1000)
        assertEquals("星期一 | 星期二\n高数 A101 | 英语", c)
        assertEquals("星期", HtmlText.compact(html, 2))
        assertEquals("a\nb & c", HtmlText.text("a<br>b &amp; c"))
        assertEquals("&#xZZ;", HtmlText.decodeEntities("&#xZZ;"))
    }
}
