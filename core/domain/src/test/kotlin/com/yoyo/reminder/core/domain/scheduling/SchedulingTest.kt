package com.yoyo.reminder.core.domain.scheduling

import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.ScheduleTier
import com.yoyo.reminder.core.model.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime

class SchedulingTest {
    private val now = Instant.parse("2027-03-01T00:00:00Z")

    private fun instance(key: String, at: Instant, mode: AlertMode = AlertMode.RING) = ReminderInstance(
        id = key, namespace = "guest", specId = "s", sourceType = SourceType.EVENT, sourceId = key, dedupeKey = key,
        occurrenceLocal = LocalDateTime.of(2027, 3, 1, 8, 0), scheduledAt = at, alertMode = mode, scheduleTier = ScheduleTier.EXACT,
    )

    @Test
    fun tierFollowsModeAndPermission() {
        assertEquals(ScheduleTier.ALARM_CLOCK, TierSelector.select(AlertMode.ALARM, true, 35))
        assertEquals(ScheduleTier.EXACT, TierSelector.select(AlertMode.RING, true, 35))
        assertEquals(ScheduleTier.EXACT, TierSelector.select(AlertMode.SILENT, true, 35))
        for (mode in AlertMode.entries) assertEquals(ScheduleTier.INEXACT, TierSelector.select(mode, false, 35))
        // Before Android 12 exact alarms need no permission.
        assertEquals(ScheduleTier.ALARM_CLOCK, TierSelector.select(AlertMode.ALARM, false, 30))
    }

    @Test
    fun onlyExactAlarmModeMayStartForegroundService() {
        assertTrue(TierSelector.mayStartForegroundService(ScheduleTier.ALARM_CLOCK, AlertMode.ALARM))
        assertFalse(TierSelector.mayStartForegroundService(ScheduleTier.INEXACT, AlertMode.ALARM))
        assertFalse(TierSelector.mayStartForegroundService(ScheduleTier.EXACT, AlertMode.RING))
        assertTrue(TierSelector.mayBeDelayed(ScheduleTier.INEXACT))
    }

    @Test
    fun dedupeKeyCoversAbsoluteSpecsSourcesAndSnoozes() {
        val occ = LocalDateTime.of(2027, 3, 1, 8, 0)
        val a = DedupeKey.of(SourceType.EVENT, "e1", "s1", occ)
        assertEquals(a, DedupeKey.of(SourceType.EVENT, "e1", "s1", occ))
        assertNotEquals(a, DedupeKey.of(SourceType.EVENT, "e1", "s2", occ)) // second spec, e.g. an absolute reminder
        assertNotEquals(a, DedupeKey.of(SourceType.COURSE, "e1", "s1", occ))
        assertNotEquals(a, DedupeKey.of(SourceType.EVENT, "e1", "s1", occ, snoozeSeq = 1))
        assertNotEquals(a, DedupeKey.of(SourceType.EVENT, "e1", "s1", occ.plusDays(1)))
    }

    @Test
    fun budgetRegistersNearestTwoHundredAndDefersTheRest() {
        val past = instance("past", now.minusSeconds(60))
        val all = (0 until 450).map { instance("k%03d".format(it), now.plusSeconds(600L * (it + 1))) } + past
        val plan = AlarmBudget().plan(all.shuffled(java.util.Random(7)), now)
        assertEquals(200, plan.registered.size)
        assertEquals(250, plan.deferred.size)
        assertEquals("k000", plan.registered.first().instances.single().dedupeKey)
        assertTrue(plan.registered.last().triggerAt.isBefore(plan.deferred.first().scheduledAt))
        assertTrue(plan.deferred.none { it.dedupeKey == "past" } && plan.registered.none { s -> s.instances.any { it.dedupeKey == "past" } })
    }

    @Test
    fun sameMinuteInstancesShareOneSlotButAlarmsDoNot() {
        val t = now.plusSeconds(3600)
        val plan = AlarmBudget().plan(
            listOf(
                instance("a", t), instance("b", t.plusSeconds(20)), instance("c", t.plusSeconds(59)),
                instance("d", t.plusSeconds(60)), instance("alarm", t.plusSeconds(10), AlertMode.ALARM),
            ),
            now,
        )
        assertEquals(3, plan.registered.size)
        val grouped = plan.registered.first { it.instances.size > 1 }
        assertEquals(listOf("a", "b", "c"), grouped.instances.map { it.dedupeKey })
        assertEquals(1, plan.registered.single { s -> s.instances.any { it.dedupeKey == "alarm" } }.instances.size)
    }

    /** D16: 60 courses × 2 lead times + 100 events never exceed the 200-slot budget. */
    @Test
    fun heavyTimetableStaysWithinBudget() {
        val instances = ArrayList<ReminderInstance>()
        for (course in 0 until 60) for (week in 0 until 4) for (lead in listOf(15L, 5L)) for (session in 0 until 2) {
            val classStart = now.plusSeconds(86_400L * (7 * week + (course % 5) + session * 2) + 3600L * (8 + course % 10))
            instances += instance("c$course-w$week-l$lead-s$session", classStart.minusSeconds(lead * 60))
        }
        for (e in 0 until 100) instances += instance("e$e", now.plusSeconds(1800L * (e + 1)), if (e % 10 == 0) AlertMode.ALARM else AlertMode.RING)
        val plan = AlarmBudget().plan(instances, now)
        assertTrue(plan.registered.size <= 200)
        assertEquals(instances.size, plan.registered.sumOf { it.instances.size } + plan.deferred.size)
        val latestRegistered = plan.registered.maxOf { it.triggerAt }
        assertTrue(plan.deferred.all { !it.scheduledAt.isBefore(latestRegistered) })
    }

    @Test
    fun requestCodesAreUniqueAndIncludeNamespace() {
        val alloc = RequestCodeAllocator()
        val a = alloc.codeFor("guest", "k1")
        assertEquals(a, alloc.codeFor("guest", "k1"))
        val b = alloc.codeFor("acct-A", "k1")
        assertNotEquals(a, b)
        val codes = (0 until 1000).map { alloc.codeFor("guest", "x$it") }
        assertEquals(codes.size, codes.toSet().size)
        assertTrue(a !in codes && b !in codes)
        assertEquals(setOf("k1"), alloc.codesOf("acct-A").keys)
        alloc.release("acct-A", "k1")
        assertTrue(alloc.codesOf("acct-A").isEmpty())
    }

    @Test
    fun permissionWatcherDetectsGrantAndSilentRevocation() {
        val w = ExactAlarmPermissionWatcher(lastKnown = true)
        assertEquals(PermissionChange.NONE, w.check(true))
        assertEquals(PermissionChange.REVOKED, w.check(false))
        assertEquals(PermissionChange.NONE, w.check(false))
        assertEquals(PermissionChange.GRANTED, w.check(true))
    }

    @Test
    fun rebuildPolicyPerTrigger() {
        assertTrue(RebuildPolicy.actionFor(RebuildTrigger.BOOT_COMPLETED).fullRebuild)
        assertTrue(RebuildPolicy.actionFor(RebuildTrigger.MY_PACKAGE_REPLACED).fullRebuild)
        assertTrue(RebuildPolicy.actionFor(RebuildTrigger.TIMEZONE_CHANGED).clearOccurrenceCache)
        assertTrue(RebuildPolicy.actionFor(RebuildTrigger.TIME_SET).clearOccurrenceCache)
        assertTrue(RebuildPolicy.actionFor(RebuildTrigger.EXACT_ALARM_REVOKED_DETECTED).fullRebuild)
        val locked = RebuildPolicy.actionFor(RebuildTrigger.LOCKED_BOOT_COMPLETED)
        assertTrue(locked.directBootOnly && !locked.fullRebuild)
        assertFalse(RebuildPolicy.actionFor(RebuildTrigger.COLD_START).fullRebuild) // only a dirty check (R23.2)
    }
}
