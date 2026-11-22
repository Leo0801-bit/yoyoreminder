package com.yoyo.reminder.core.domain.delivery

import com.yoyo.reminder.core.model.AckType
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.DeliveryLog
import com.yoyo.reminder.core.model.FailReason
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.ScheduleTier
import com.yoyo.reminder.core.model.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime

class DeliveryTest {
    private val now = Instant.parse("2027-03-31T12:00:00Z")

    private fun log(
        key: String,
        at: Instant,
        tier: ScheduleTier = ScheduleTier.EXACT,
        mode: AlertMode = AlertMode.RING,
        firedAfterSec: Long? = 2,
        postedAfterSec: Long? = 3,
        ackAfterSec: Long? = null,
        fail: FailReason? = null,
        cancelled: Instant? = null,
    ) = DeliveryLog(
        key, "guest", mode, tier, at,
        firedAt = firedAfterSec?.let { at.plusSeconds(it) }, postedAt = postedAfterSec?.let { at.plusSeconds(it) },
        ackAt = ackAfterSec?.let { at.plusSeconds(it) }, ackType = ackAfterSec?.let { AckType.OPENED },
        failReason = fail, cancelledByUserAt = cancelled,
    )

    private fun instance(key: String, at: Instant, source: String = "e1") = ReminderInstance(
        key, "guest", "s", SourceType.COURSE, source, key, LocalDateTime.of(2027, 3, 1, 8, 0), at, AlertMode.RING, ScheduleTier.EXACT,
    )

    @Test
    fun dueInstancesMoveToTheLogAndRebuildNeverTouchesIt() {
        val all = listOf(instance("past", now.minusSeconds(10)), instance("future", now.plusSeconds(10)))
        val r = DeliveryArchiver.archiveDue(all, now)
        assertEquals(listOf("future"), r.future.map { it.dedupeKey })
        assertEquals(listOf("past"), r.newLogs.map { it.dedupeKey })
        val purged = DeliveryArchiver.purgeExpired(listOf(log("old", now.minusSeconds(91L * 86_400)), log("new", now.minusSeconds(86_400))), now)
        assertEquals(listOf("new"), purged.map { it.dedupeKey })
    }

    /** A6: deleting a course removes every one of its instances in one rebuild. */
    @Test
    fun rebuildCancelsEverythingOfADeletedSource() {
        val registered = (1..5).map { instance("c1-$it", now.plusSeconds(it * 3600L), "c1") } + instance("c2-1", now.plusSeconds(7200), "c2")
        val planned = registered.filter { it.sourceId != "c1" }
        val diff = RebuildDiff.compute(registered, planned)
        assertEquals((1..5).map { "c1-$it" }.toSet(), diff.cancel)
        assertEquals(setOf("c2-1"), diff.keep)
        assertTrue(diff.register.isEmpty())
    }

    @Test
    fun clockRollbackDoesNotRingTwice() {
        val logs = listOf(log("k", now.minusSeconds(600)))
        assertFalse(FireGuard.shouldFire("k", logs))
        assertTrue(FireGuard.shouldFire("other", logs))
    }

    @Test
    fun missedRules() {
        val at = now.minusSeconds(3600)
        assertTrue(MissedDetector.isMissed(log("notFired", at, firedAfterSec = null, postedAfterSec = null), now))
        assertTrue(MissedDetector.isMissed(log("ringNoAck", at), now))
        assertFalse(MissedDetector.isMissed(log("acked", at, ackAfterSec = 30), now))
        assertFalse(MissedDetector.isMissed(log("silent", at, mode = AlertMode.SILENT), now))
        assertFalse(MissedDetector.isMissed(log("cancelled", at, firedAfterSec = null, cancelled = at.minusSeconds(5)), now))
        // An inexact reminder is only missed after its 15-minute window.
        assertFalse(MissedDetector.isMissed(log("inexact", now.minusSeconds(600), ScheduleTier.INEXACT, firedAfterSec = null, postedAfterSec = null), now))
        assertTrue(MissedDetector.isMissed(log("inexact2", now.minusSeconds(1000), ScheduleTier.INEXACT, firedAfterSec = null, postedAfterSec = null), now))
        // A ring reminder fired ten minutes ago is not missed yet.
        assertFalse(MissedDetector.isMissed(log("recent", now.minusSeconds(600)), now))
    }

    /** A15: missed items of the last 24 hours become one digest; older ones are archived quietly. */
    @Test
    fun makeupQueueSendsOneDigest() {
        val logs = listOf(
            log("a", now.minusSeconds(2 * 3600), firedAfterSec = null, postedAfterSec = null),
            log("b", now.minusSeconds(5 * 3600)),
            log("c", now.minusSeconds(20 * 3600), mode = AlertMode.ALARM),
            log("old", now.minusSeconds(30 * 3600), firedAfterSec = null, postedAfterSec = null),
            log("fine", now.minusSeconds(3 * 3600), ackAfterSec = 20),
        )
        val q = MakeupQueue()
        val first = q.onUnlockOrColdStart(logs, now)
        assertEquals(listOf("c", "b", "a"), first.digest.map { it.dedupeKey })
        assertEquals(listOf("old"), first.silentlyArchived.map { it.dedupeKey })
        assertEquals(4, first.allMissed.size)
        val second = q.onUnlockOrColdStart(logs, now.plusSeconds(60))
        assertTrue(second.digest.isEmpty())
        assertEquals(4, second.allMissed.size)
    }

    @Test
    fun deliveryRatePerTierWithWindowsAndExclusions() {
        val base = now.minusSeconds(10L * 86_400)
        val exact = (0 until 40).map { log("x$it", base.plusSeconds(it * 600L), postedAfterSec = if (it == 0) 120 else 5) }
        val inexact = (0 until 30).map { log("i$it", base.plusSeconds(it * 900L + 7), ScheduleTier.INEXACT, firedAfterSec = 590, postedAfterSec = 600) }
        val alarms = (0 until 10).map { log("a$it", base.plusSeconds(it * 700L + 3), ScheduleTier.ALARM_CLOCK) }
        val offAt = base.plusSeconds(400_000)
        val poweredOff = log("off", offAt, firedAfterSec = null, postedAfterSec = null, fail = FailReason.POWERED_OFF)
        val cancelled = log("cancel", base.plusSeconds(500_000), firedAfterSec = null, postedAfterSec = null, cancelled = base.plusSeconds(499_000))
        val notYet = log("notYet", now.minusSeconds(30), firedAfterSec = null, postedAfterSec = null)
        val tooOld = log("tooOld", now.minusSeconds(31L * 86_400))
        val powerRestricted = log("pr", base.plusSeconds(600_000), firedAfterSec = null, postedAfterSec = null, fail = FailReason.POWER_RESTRICTION)

        val report = DeliveryStatsCalculator.compute(
            exact + inexact + alarms + listOf(poweredOff, cancelled, notYet, tooOld, powerRestricted),
            now,
            unreachable = listOf(UnreachablePeriod(TimeRange(offAt.minusSeconds(60), offAt.plusSeconds(3600)), UnreachableReason.POWERED_OFF)),
            permissionGranted = listOf(TimeRange(now.minusSeconds(15L * 86_400), now)),
        )
        val ex = report.byTier.getValue(ScheduleTier.EXACT)
        assertEquals(41, ex.planned) // 40 + the power-restricted one, which stays in the denominator (C20)
        assertEquals(39, ex.delivered)
        assertEquals(false, ex.meetsTarget())
        val inx = report.byTier.getValue(ScheduleTier.INEXACT)
        assertEquals(30, inx.delivered) // ten minutes late is on time for the inexact tier (T17)
        assertEquals(1.0, inx.rate!!, 0.0)
        val al = report.byTier.getValue(ScheduleTier.ALARM_CLOCK)
        assertTrue(al.insufficientSample)
        assertNull(al.rate)
        assertEquals(mapOf(FailReason.POWER_RESTRICTION to 1, FailReason.UNKNOWN to 1), report.failReasons)
        assertEquals(0.5, report.permissionCoverage, 0.001)
        assertEquals(3660L, report.unreachable.seconds)
    }

    @Test
    fun thresholdsMatchPrd() {
        assertEquals(true, TierStats(ScheduleTier.ALARM_CLOCK, 200, 199, 0.995, false).meetsTarget())
        assertEquals(false, TierStats(ScheduleTier.ALARM_CLOCK, 200, 198, 0.99, false).meetsTarget())
        assertEquals(true, TierStats(ScheduleTier.EXACT, 200, 196, 0.98, false).meetsTarget())
        assertEquals(true, TierStats(ScheduleTier.INEXACT, 200, 180, 0.90, false).meetsTarget())
    }
}
