package com.yoyo.reminder.core.domain.rule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime

class RRuleParserTest {
    @Test
    fun parsesEverySupportedField() {
        val r = RRuleParser.parse("RRULE:FREQ=MONTHLY;INTERVAL=2;BYDAY=MO,-1FR;BYMONTH=1,6;BYMONTHDAY=-1;BYSETPOS=1;COUNT=10;WKST=SU")
        assertEquals(Freq.MONTHLY, r.freq)
        assertEquals(2, r.interval)
        assertEquals(listOf(WeekdayNum(0, DayOfWeek.MONDAY), WeekdayNum(-1, DayOfWeek.FRIDAY)), r.byDay)
        assertEquals(listOf(1, 6), r.byMonth)
        assertEquals(listOf(-1), r.byMonthDay)
        assertEquals(listOf(1), r.bySetPos)
        assertEquals(10, r.count)
        assertEquals(DayOfWeek.SUNDAY, r.wkst)
    }

    @Test
    fun parsesUntilInAllThreeForms() {
        assertEquals(Instant.parse("2027-01-31T15:59:59Z"), RRuleParser.parse("FREQ=DAILY;UNTIL=20270131T155959Z").untilAt)
        assertEquals(LocalDateTime.of(2027, 1, 31, 8, 0), RRuleParser.parse("FREQ=DAILY;UNTIL=20270131T080000").untilLocal)
        val dateOnly = RRuleParser.parse("FREQ=DAILY;UNTIL=20270131")
        assertEquals(LocalDateTime.of(2027, 1, 31, 23, 59, 59), dateOnly.untilLocal)
        assertNull(dateOnly.untilAt)
    }

    @Test
    fun rejectsUnsupportedPartsByName() {
        assertRejected("FREQ=DAILY;BYHOUR=9", "BYHOUR")
        assertRejected("FREQ=YEARLY;BYWEEKNO=20", "BYWEEKNO")
        assertRejected("FREQ=YEARLY;RSCALE=CHINESE", "RSCALE")
        assertRejected("FREQ=DAILY;X-YOYO=1", "X-YOYO")
        assertRejected("FREQ=HOURLY", "FREQ")
        assertRejected("INTERVAL=2", "FREQ")
    }

    @Test
    fun rejectsInvalidCombinations() {
        assertRejected("FREQ=DAILY;COUNT=3;UNTIL=20270101", "COUNT")
        assertRejected("FREQ=WEEKLY;BYDAY=2MO", "BYDAY")
        assertRejected("FREQ=WEEKLY;BYMONTHDAY=3", "BYMONTHDAY")
        assertRejected("FREQ=MONTHLY;BYMONTHDAY=0", "BYMONTHDAY")
        assertRejected("FREQ=MONTHLY;BYMONTH=13", "BYMONTH")
        assertRejected("FREQ=MONTHLY;BYSETPOS=1", "BYSETPOS")
        assertRejected("FREQ=DAILY;INTERVAL=0", "INTERVAL")
        assertRejected("FREQ=DAILY;UNTIL=2027-01-01", "UNTIL")
    }

    @Test
    fun formatRoundTrips() {
        for (text in listOf(
            "FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1",
            "FREQ=YEARLY;INTERVAL=2;BYMONTH=2;BYMONTHDAY=29",
            "FREQ=WEEKLY;BYDAY=MO,WE;UNTIL=20270315T080000;WKST=SU",
            "FREQ=DAILY;COUNT=5",
            "FREQ=DAILY;UNTIL=20270131T155959Z",
        )) {
            val parsed = RRuleParser.parse(text)
            assertEquals(parsed, RRuleParser.parse(RRuleParser.format(parsed)))
        }
    }

    private fun assertRejected(text: String, field: String) {
        try {
            RRuleParser.parse(text)
            fail("expected rejection of $text")
        } catch (e: RuleRejectedException) {
            assertEquals(field, e.field)
        }
    }
}
