package com.yoyo.reminder.core.domain.importing.edu

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EduParsersTest {
    @Test
    fun `weeks in the spellings 教务 systems use`() {
        assertEquals((1..16).toList(), EduWeeks.parse("1-16周"))
        assertEquals(listOf(1, 3, 5, 7), EduWeeks.parse("1-7周(单)"))
        assertEquals(listOf(2, 4, 6, 18), EduWeeks.parse("2-6周(双),18周"))
        assertEquals(listOf(2, 4, 6), EduWeeks.parse("2，4、6(周)"))
        assertEquals(listOf(4, 5), EduWeeks.parse("3-5双周,5"))
        assertEquals(emptyList<Int>(), EduWeeks.parse("周次待定"))
        assertEquals(listOf(1, 2, 5), EduWeeks.fromBits("01100100", 0))
        assertEquals(listOf(1, 2, 5), EduWeeks.fromBits("11001", 1))
    }

    @Test
    fun `正方 kbList JSON`() {
        val json =
            """
            {"xsxx":{"XM":"某同学"},"kbList":[
              {"kcmc":"高等数学（上）","xm":"张三","cdmc":"教1-101","xqj":"1","jcs":"1-2","zcd":"1-16周"},
              {"kcmc":"大学英语","xm":"李四","cdmc":"外语楼203","xqj":3,"jcs":"5-6","zcd":"1-15周(单),16周"},
              {"kcmc":"","xqj":"2","jcs":"1-2","zcd":"1-16周"}
            ]}
            """.trimIndent()
        val r = EduParsers.parse(EduSystem.ZF, json)
        assertEquals(2, r.courses.size)
        assertEquals(EduCourse("高等数学（上）", "张三", "教1-101", 1, 1, 2, (1..16).toList()), r.courses[0])
        assertEquals(listOf(1, 3, 5, 7, 9, 11, 13, 15, 16), r.courses[1].weeks)
        assertEquals(1, r.errors.size)
        assertEquals(EduSystem.ZF, EduParsers.detect(json))
        assertFalse(EduParsers.parse(EduSystem.ZF, "<html>登录</html>").errors.isEmpty())
    }

    @Test
    fun `强智 kbtable HTML`() {
        val cell1 = """高等数学<br/><font title='老师'>张三</font><br/><font title='周次(节次)'>1-16(周)[01-02节]</font>
            <br/><font title='教室'>A101</font><br/>
            ---------------------<br/>线性代数<br/><font title='老师'>王五</font>
            <br/><font title='周次(节次)'>2-16(双周)[01-02节]</font><br/><font title='教室'>A102</font>"""
        val html =
            """
            <table id="kbtable" class="Nsb_r_list">
            <tr><th>&nbsp;</th><th>星期一</th><th>星期二</th></tr>
            <tr><th>第一大节</th>
              <td><div class="kbcontent1">x</div><div id="a-1-2" class="kbcontent">$cell1</div></td>
              <td><div class="kbcontent">&nbsp;</div></td></tr>
            <tr><th>第二大节</th>
              <td><div class="kbcontent">&nbsp;</div></td>
              <td><div class="kbcontent">体育<br/><font title='老师'>赵六</font><br/><font title='周次(节次)'>1-8(周)</font><br/><font title='教室'>操场</font></div></td></tr>
            </table>
            """.trimIndent()
        val r = EduParsers.parse(EduSystem.QZ, html)
        assertEquals(3, r.courses.size)
        assertEquals(EduCourse("高等数学", "张三", "A101", 1, 1, 2, (1..16).toList()), r.courses[0])
        assertEquals(EduCourse("线性代数", "王五", "A102", 1, 1, 2, (2..16 step 2).toList()), r.courses[1])
        // No [节] tag: the row of the cell decides (second 大节 = sections 3-4).
        assertEquals(EduCourse("体育", "赵六", "操场", 2, 3, 4, (1..8).toList()), r.courses[2])
        assertEquals(EduSystem.QZ, EduParsers.detect(html))
    }

    @Test
    fun `URP JSON`() {
        val json =
            """
            {"xkxx":[{"123_01":{"courseName":"数据结构","attendClassTeacher":"孙七* ",
              "timeAndPlaceList":[
                {"classDay":2,"classSessions":3,"continuingSession":2,"classWeek":"111100000000000000000000","teachingBuildingName":"一教","classroomName":"305"},
                {"classDay":4,"classSessions":"7","continuingSession":"3","classWeek":"000011110000","teachingBuildingName":"","classroomName":"机房"}
              ]}}]}
            """.trimIndent()
        val r = EduParsers.parse(EduSystem.URP, json)
        val expected =
            listOf(
                EduCourse("数据结构", "孙七", "一教 305", 2, 3, 4, listOf(1, 2, 3, 4)),
                EduCourse("数据结构", "孙七", "机房", 4, 7, 9, listOf(5, 6, 7, 8)),
            )
        assertEquals(expected, r.courses)
        assertEquals(EduSystem.URP, EduParsers.detect(json))
        assertFalse(EduParsers.parse(EduSystem.URP, "{}").errors.isEmpty())
    }

    @Test
    fun `EAMS TaskActivity script with literal and expression teachers`() {
        val js =
            """
            var table0 = new CourseTable(2025, 84);
            var unitCount = 12;
            activity = new TaskActivity("1","钱八","c1","操作系统(CS301.01)","r1","三教201","0111111111111111100000",null,null,"","","");
            index =0*unitCount+2;
            table0.activities[index][table0.activities[index].length]=activity;
            index =0*unitCount+3;
            table0.activities[index][table0.activities[index].length]=activity;
            var actTeachers = [{id:2,name:"周九",lab:false},{id:3,name:"吴十",lab:false}];
            activity = new TaskActivity(actTeacherId.join(','),actTeacherName.join(','),"c2","计算机网络","r2","实验楼",'00101',null,null,assistantName,"","");
            index =4*unitCount+0;
            table0.activities[index][table0.activities[index].length]=activity;
            """.trimIndent()
        val r = EduParsers.parse(EduSystem.EAMS, js)
        assertEquals(EduCourse("操作系统", "钱八", "三教201", 1, 3, 4, (1..16).toList()), r.courses[0])
        assertEquals(EduCourse("计算机网络", "周九,吴十", "实验楼", 5, 1, 1, listOf(2, 4)), r.courses[1])
        assertEquals(EduSystem.EAMS, EduParsers.detect(js))
    }

    @Test
    fun `auto detection falls back to a hint when nothing is recognised`() {
        val r = EduParsers.parse(EduSystem.AUTO, "<html><body>欢迎登录</body></html>")
        assertTrue(r.courses.isEmpty())
        assertEquals(listOf(EduParsers.NO_DATA), r.errors)
        assertNull(EduParsers.detect("plain"))
        assertEquals(1, EduParsers.parse(EduSystem.AUTO, """{"kbList":[{"kcmc":"A","xqj":1,"jcs":"1","zcd":"1周"}]}""").courses.size)
        assertEquals(listOf(EduParsers.NO_DATA), EduParsers.parse(EduSystem.EAMS, "nothing").errors)
        assertEquals(EduSystem.ZF, EduSystem.of("zf"))
        assertNull(EduSystem.of("x"))
    }

    @Test
    fun `capture script carries the chosen system`() {
        assertTrue(EduCaptureScript.build(EduSystem.ZF).contains("var sys = 'zf';"))
        assertFalse(EduCaptureScript.build(EduSystem.AUTO).contains("__SYSTEM__"))
        assertTrue(EduCaptureScript.PAGE_HTML.contains("outerHTML"))
    }
}
