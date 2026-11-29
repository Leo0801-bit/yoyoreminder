package com.yoyo.reminder.core.domain.importing.edu

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalTime

class SchoolTimesTest {
    @Test
    fun parsesAnswerWithFenceAndProse() {
        val answer =
            """
            好的：
            ```json
            {"school":"西北大学","fromWeb":true,"sources":["https://jwc.nwu.edu.cn/zxsj.htm"],"note":"长安校区",
             "sections":[{"index":1,"start":"8:00","end":"08:45"},{"index":2,"start":"08:55","end":"09:40"},{"index":3,"start":"10:10","end":"10:55"}]}
            ```
            """.trimIndent()
        val r = SchoolTimes.parse(answer)!!
        assertEquals("西北大学", r.school)
        assertEquals(3, r.sections.size)
        assertEquals(LocalTime.of(8, 0) to LocalTime.of(8, 45), r.sections[0])
        assertTrue(r.fromWeb)
        assertEquals(listOf("https://jwc.nwu.edu.cn/zxsj.htm"), r.sources)
    }

    @Test
    fun guessWithoutSourcesIsNotFromWeb() {
        val r = SchoolTimes.parse("""{"school":"X","fromWeb":true,"sources":[],"sections":[{"start":"08:00","end":"08:45"}]}""")!!
        assertFalse(r.fromWeb)
    }

    @Test
    fun rejectsOverlapsAndEmpty() {
        assertNull(SchoolTimes.parse("""{"sections":[]}"""))
        assertNull(SchoolTimes.parse("""{"sections":[{"start":"08:00","end":"08:45"},{"start":"08:30","end":"09:15"}]}"""))
        assertNull(SchoolTimes.parse("""{"sections":[{"start":"09:00","end":"08:45"}]}"""))
        assertNull(SchoolTimes.parse("不是 JSON"))
    }

    @Test
    fun parsesBingResultsAndPrefersSchoolSites() {
        val html =
            """
            <ol id="b_results">
            <li class="b_algo"><h2><a href="https://www.example.com/a" h="x">某论坛 &amp; 作息</a></h2><div><p>第一节 8:00-8:45</p></div></li>
            <li class="b_algo"><h2><a href="https://jwc.nwu.edu.cn/info/1.htm">西北大学<strong>作息时间表</strong></a></h2><p>夏季作息</p></li>
            <li class="b_algo"><h2><a href="https://www.bilibili.com/video/1">视频</a></h2></li>
            </ol>
            """.trimIndent()
        val hits = SchoolTimes.parseBing(html)
        assertEquals(3, hits.size)
        assertEquals("某论坛 & 作息", hits[0].title)
        assertEquals("第一节 8:00-8:45", hits[0].snippet)
        val picked = SchoolTimes.pick(hits)
        assertEquals(listOf("https://jwc.nwu.edu.cn/info/1.htm", "https://www.example.com/a"), picked.map { it.url })
    }
}
