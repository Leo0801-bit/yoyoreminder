package com.yoyo.reminder.core.domain.reminder

import com.yoyo.reminder.core.domain.rule.RRuleParser
import com.yoyo.reminder.core.domain.rule.RecurrenceSeries
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.ScheduleTier
import com.yoyo.reminder.core.model.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class SnoozeAndSeriesTest {
    private val now = Instant.parse("2027-03-01T00:00:00Z")
    private val fired = ReminderInstance(
        "k", "guest", "s", SourceType.EVENT, "e1", "k", LocalDateTime.of(2027, 3, 1, 8, 0), now, AlertMode.RING, ScheduleTier.EXACT,
    )

    @Test
    fun snoozeCreatesANewInstance() {
        val s = SnoozePolicy.snooze(fired, 5, now)
        assertEquals(1, s.snoozeCount)
        assertEquals(now.plusSeconds(300), s.scheduledAt)
        assertNotEquals(fired.dedupeKey, s.dedupeKey)
        assertEquals(fired.sourceId, s.sourceId)
        try {
            SnoozePolicy.snooze(fired, 7, now)
            fail("only 5/10/15 minutes are allowed")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    /** A10 as unified by C22. */
    @Test
    fun thirdSnoozeEscalatesWithFiveSecondLock() {
        var i = fired
        repeat(2) { i = SnoozePolicy.snooze(i, 5, now) }
        assertFalse(SnoozePolicy.uiFor(i, fullScreenAvailable = true, secondsShown = 0, alarmMode = false).escalated)
        i = SnoozePolicy.snooze(i, 5, now)
        val locked = SnoozePolicy.uiFor(i, fullScreenAvailable = true, secondsShown = 2, alarmMode = false)
        assertTrue(locked.escalated && locked.fullScreen && !locked.snoozeEnabled && locked.snoozeOffered)
        assertTrue(SnoozePolicy.uiFor(i, fullScreenAvailable = true, secondsShown = 5, alarmMode = false).snoozeEnabled)
        val noFullScreen = SnoozePolicy.uiFor(i, fullScreenAvailable = false, secondsShown = 0, alarmMode = false)
        assertTrue(!noFullScreen.fullScreen && noFullScreen.highPriorityContinuousRing)
    }

    @Test
    fun tenSnoozesRemoveTheSnoozeButton() {
        var i = fired
        repeat(10) { i = SnoozePolicy.snooze(i, 10, now) }
        val ui = SnoozePolicy.uiFor(i, fullScreenAvailable = true, secondsShown = 60, alarmMode = true)
        assertFalse(ui.snoozeOffered || ui.snoozeEnabled)
        try {
            SnoozePolicy.snooze(i, 5, now)
            fail("eleventh snooze must be refused")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    private val event = Event(
        "e1", "guest", "晨跑", startLocal = LocalDateTime.of(2027, 3, 1, 6, 30), ruleKind = RuleKind.RRULE, rrule = "FREQ=DAILY",
        listId = "inbox", createdAt = now, updatedAt = now,
    )

    private fun days(e: Event, n: Int) =
        RecurrenceSeries(RRuleParser.parse(e.rrule!!), e.startLocal!!, ZoneId.of("Asia/Shanghai"), e.exDatesLocal).sequenceFrom().take(n).map { it.dayOfMonth }.toList()

    @Test
    fun endSeriesIsExplicitAndStopsBeforeTheChosenOccurrence() {
        val ended = SeriesEditor.endSeriesBefore(event, LocalDateTime.of(2027, 3, 5, 6, 30), now)
        assertEquals(listOf(1, 2, 3, 4), days(ended, 10))
        assertEquals(2L, ended.version)
    }

    @Test
    fun changeThisAndFollowingSplitsTheSeries() {
        val (old, new) = SeriesEditor.splitFrom(event, LocalDateTime.of(2027, 3, 5, 6, 30), "e2", { it.copy(title = "晨跑 5km") }, now)
        assertEquals(listOf(1, 2, 3, 4), days(old, 10))
        assertEquals(listOf(5, 6, 7), days(new, 3))
        assertEquals("晨跑 5km", new.title)
        assertEquals("晨跑", old.title)
    }
}
