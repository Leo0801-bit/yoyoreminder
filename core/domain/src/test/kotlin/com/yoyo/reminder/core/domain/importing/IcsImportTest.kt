package com.yoyo.reminder.core.domain.importing

import com.yoyo.reminder.core.domain.rule.RRuleParser
import com.yoyo.reminder.core.domain.rule.RecurrenceSeries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class IcsImportTest {
    private val ics = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//教务系统//CN
        X-WR-CALNAME:2026 秋课表
        BEGIN:VTIMEZONE
        TZID:China Standard Time
        BEGIN:STANDARD
        DTSTART:16010101T000000
        TZOFFSETFROM:+0800
        TZOFFSETTO:+0800
        END:STANDARD
        END:VTIMEZONE
        BEGIN:VEVENT
        UID:math-1
        SUMMARY:高等数学\, 第1-2节
        LOCATION:教一-201
        DTSTART;TZID=Asia/Shanghai:20260910T080000
        DTEND;TZID=Asia/Shanghai:20260910T094000
        RRULE:FREQ=WEEKLY;BYDAY=TH;UNTIL=20261231T000000Z
        EXDATE;TZID=Asia/Shanghai:20261001T080000
        ATTENDEE;CN=张三:mailto:a@example.com
        BEGIN:VALARM
        ACTION:DISPLAY
        TRIGGER:-PT15M
        END:VALARM
        END:VEVENT
        BEGIN:VEVENT
        UID:bad-rule
        SUMMARY:每小时
        DTSTART;TZID=Asia/Shanghai:20260910T080000
        RRULE:FREQ=DAILY;BYHOUR=8,9
        END:VEVENT
        BEGIN:VEVENT
        UID:allday
        SUMMARY:运动会
        DTSTART;VALUE=DATE:20261023
        DTEND;VALUE=DATE:20261024
        END:VEVENT
        BEGIN:VEVENT
        UID:utc
        SUMMARY:线上答辩
        DTSTART:20261105T060000Z
        END:VEVENT
        BEGIN:VEVENT
        UID:custom-tz
        SUMMARY:讲座
        DTSTART;TZID=China Standard Time:20261106T190000
        END:VEVENT
        BEGIN:VEVENT
        UID:unknown-tz
        SUMMARY:未知时区
        DTSTART;TZID=Mars/Olympus:20261106T190000
        END:VEVENT
        BEGIN:VEVENT
        UID:folded
        SUMMARY:这是一段很长的标题，被折
         行了
        DTSTART:20261107T080000
        END:VEVENT
        BEGIN:VTODO
        UID:todo
        SUMMARY:不是事件
        END:VTODO
        END:VCALENDAR
    """.trimIndent().replace("\n", "\r\n")

    private val result = IcsImporter.import(ics)

    @Test
    fun oneBadRuleRejectsOnlyThatEvent() {
        assertEquals(listOf("math-1", "allday", "utc", "custom-tz", "folded"), result.events.map { it.uid })
        val errors = result.errors.associateBy { it.uid }
        assertTrue(errors.getValue("bad-rule").reason.contains("BYHOUR"))
        assertTrue(errors.getValue("unknown-tz").reason.contains("Mars/Olympus"))
        assertEquals(2, result.errors.size)
    }

    @Test
    fun ignoredPartsAreSummarised() {
        assertEquals(1, result.ignored["VALARM"])
        assertEquals(1, result.ignored["ATTENDEE"])
        assertEquals(1, result.ignored["X-WR-CALNAME"])
        assertEquals(1, result.ignored["VTODO"])
    }

    @Test
    fun timesZonesAndTextAreParsed() {
        val math = result.events.first { it.uid == "math-1" }
        assertEquals("高等数学, 第1-2节", math.summary)
        assertEquals(ZoneId.of("Asia/Shanghai"), math.zone)
        assertEquals(LocalDateTime.of(2026, 9, 10, 9, 40), math.endLocal)
        val allDay = result.events.first { it.uid == "allday" }
        assertTrue(allDay.allDay)
        assertNull(allDay.zone)
        assertEquals(Instant.parse("2026-11-05T06:00:00Z"), result.events.first { it.uid == "utc" }.startAt)
        assertEquals(ZoneOffset.ofHours(8), result.events.first { it.uid == "custom-tz" }.zone)
        assertEquals("这是一段很长的标题，被折行了", result.events.first { it.uid == "folded" }.summary)
    }

    @Test
    fun importedRuleExpandsWithItsExdate() {
        val math = result.events.first { it.uid == "math-1" }
        val dates = RecurrenceSeries(RRuleParser.parse(math.rrule!!), math.startLocal, math.zone!!, math.exDatesLocal)
            .sequenceFrom().map { it.toLocalDate().toString() }.toList()
        assertEquals("2026-09-10", dates.first())
        assertTrue("2026-10-01" !in dates)
        assertEquals("2026-12-31", dates.last()) // UNTIL 2026-12-31 00:00 UTC = 08:00 Shanghai, inclusive
        // Thursdays 2026-09-10..2026-12-31: Sep 3 + Oct 5 + Nov 4 + Dec 5 = 17, minus the EXDATE on 10-01.
        assertEquals(17 - 1, dates.size)
    }
}
