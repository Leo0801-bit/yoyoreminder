package com.yoyo.reminder.core.domain.timetable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every input form of PRD 3.4. */
class WeekPatternParserTest {
    private fun ok(raw: String, total: Int = 18): WeekSet {
        val r = WeekPatternParser.parse(raw, total)
        assertFalse("$raw should parse: ${r.error}", r.needsConfirmation)
        return r.weeks
    }

    @Test
    fun plainRange() {
        val w = ok("1-16")
        assertEquals(listOf(1..16), w.ranges)
        assertEquals((1..16).toList(), w.weeks())
    }

    @Test
    fun oddWeeks() {
        assertEquals((1..16 step 2).toList(), ok("1-16周(单)").weeks())
    }

    @Test
    fun unionOfRanges() {
        assertEquals(listOf(1..8, 10..16), ok("1-8,10-16").ranges)
    }

    @Test
    fun parityAppliesToItsOwnSegment() {
        assertEquals((1..8).toList() + listOf(10, 12, 14, 16), ok("1-8周,10-16周（双）").weeks())
    }

    @Test
    fun fullWidthAndSpacesAreNormalised() {
        assertEquals((1..16 step 2).toList(), ok(" １－１６周 （单） ").weeks())
        assertEquals(listOf(1..8, 10..12), ok("第1-8周 ， 第10-12周").ranges)
        assertEquals(listOf(3..3, 5..5, 7..7), ok("3、5、7周").ranges)
    }

    @Test
    fun bareParityMeansWholeSemester() {
        assertEquals((2..18 step 2).toList(), ok("双周").weeks())
    }

    @Test
    fun storedAsMergedRanges() {
        assertEquals(listOf(1..3, 5..5), ok("1,2,3,5").ranges)
        assertEquals(listOf(1..10), ok("1-5,6-10").ranges)
    }

    @Test
    fun unparseableFallsBackToEveryWeekAndAsksForConfirmation() {
        for (bad in listOf("abc", "1-30", "8-1", "0-3", "", "1-8周(三)")) {
            val r = WeekPatternParser.parse(bad, 18)
            assertTrue("$bad must need confirmation", r.needsConfirmation)
            assertEquals(WeekSet.all(18), r.weeks)
        }
    }
}
