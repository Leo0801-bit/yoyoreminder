package com.yoyo.reminder.core.domain.importing.edu

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SchoolCatalogTest {
    private val json =
        """
        [
          {"name":"华东理工大学","url":"https://inquiry.ecust.edu.cn/jsxsd/","system":"qz","province":"上海","aliases":["华理"],"source":"s1"},
          {"name":"华东师范大学","url":"https://applicationnewjw.ecnu.edu.cn/eams/login.action","system":"eams","province":"上海"},
          {"name":"西北大学","url":"https://jwgl.nwu.edu.cn/jwglxt/xtgl/login_slogin.html","system":"zf","province":"陕西"},
          {"name":"无地址"},
          {"name":"未知系统","url":"http://a.edu.cn","system":"xx"},
          "garbage"
        ]
        """.trimIndent()

    @Test
    fun `parse skips incomplete entries and keeps fields`() {
        val list = SchoolCatalog.parse(json)
        assertEquals(4, list.size)
        assertEquals(School("华东理工大学", "https://inquiry.ecust.edu.cn/jsxsd/", EduSystem.QZ, "上海", listOf("华理"), "s1"), list[0])
        assertEquals(EduSystem.AUTO, list[3].system)
        assertTrue(SchoolCatalog.parse("not json").isEmpty())
        assertTrue(SchoolCatalog.parse(json, custom = true).all { it.custom })
    }

    @Test
    fun `json round trip`() {
        val list = SchoolCatalog.parse(json)
        assertEquals(list, SchoolCatalog.parse(SchoolCatalog.toJson(list)))
    }

    @Test
    fun `search ranks exact, alias, prefix, contains, province and address`() {
        val list = SchoolCatalog.parse(json)
        assertEquals(list, SchoolCatalog.search(list, " "))
        assertEquals("华东理工大学", SchoolCatalog.search(list, "华理").single().name)
        assertEquals(listOf("华东理工大学", "华东师范大学"), SchoolCatalog.search(list, "华东").map { it.name })
        assertEquals("西北大学", SchoolCatalog.search(list, "西北大学").first().name)
        assertEquals("西北大学", SchoolCatalog.search(list, "北大").single().name)
        assertEquals(2, SchoolCatalog.search(list, "上海").size)
        assertEquals("华东师范大学", SchoolCatalog.search(list, "ECNU").single().name)
        assertTrue(SchoolCatalog.search(list, "清华").isEmpty())
    }

    @Test
    fun `custom schools come first and replace bundled ones of the same name`() {
        val bundled = SchoolCatalog.parse(json)
        val mine = SchoolCatalog.upsert(emptyList(), School("西北大学", "https://vpn.nwu.edu.cn/", EduSystem.ZF))
        val updated = SchoolCatalog.upsert(mine, School("我的学院", "http://jw.my.edu.cn"))
        assertEquals(listOf("我的学院", "西北大学"), updated.map { it.name })
        assertTrue(updated.all { it.custom })
        val merged = SchoolCatalog.merge(bundled, updated)
        assertEquals(5, merged.size)
        assertEquals("https://vpn.nwu.edu.cn/", merged.first { it.name == "西北大学" }.url)
        assertEquals(1, SchoolCatalog.upsert(updated, School("我的学院", "http://new")).count { it.name == "我的学院" })
    }
}
