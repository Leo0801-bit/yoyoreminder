package com.yoyo.reminder.core.domain.delivery

import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.DeliveryLog
import com.yoyo.reminder.core.model.FailReason
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.ScheduleTier
import com.yoyo.reminder.core.model.time.TimeConstants
import java.time.Duration
import java.time.Instant

/** On-time window per tier (PRD 12.2 as revised by T17). */
fun onTimeWindow(tier: ScheduleTier): Duration = when (tier) {
    ScheduleTier.ALARM_CLOCK, ScheduleTier.EXACT -> Duration.ofSeconds(TimeConstants.ON_TIME_WINDOW_EXACT_SECONDS)
    ScheduleTier.INEXACT -> Duration.ofMinutes(TimeConstants.ON_TIME_WINDOW_INEXACT_MINUTES)
}

/**
 * Splits instances into the rebuildable future and the permanent history (C19). Due instances become
 * DeliveryLog rows; a later rebuild only ever replaces future instances, so history survives reboots,
 * updates and zone changes.
 */
object DeliveryArchiver {
    data class Result(val future: List<ReminderInstance>, val newLogs: List<DeliveryLog>)

    fun archiveDue(instances: List<ReminderInstance>, now: Instant): Result {
        val (due, future) = instances.partition { !it.scheduledAt.isAfter(now) }
        return Result(future, due.map {
            DeliveryLog(it.dedupeKey, it.namespace, it.alertMode, it.scheduleTier, it.scheduledAt, snoozeCount = it.snoozeCount)
        })
    }

    fun purgeExpired(logs: List<DeliveryLog>, now: Instant): List<DeliveryLog> {
        val cutoff = now.minus(Duration.ofDays(TimeConstants.DELIVERY_LOG_RETENTION_DAYS))
        return logs.filter { it.scheduledAt.isAfter(cutoff) }
    }
}

/** A rebuild replaces registered future instances with freshly planned ones (A6, A7). */
object RebuildDiff {
    data class Diff(val cancel: Set<String>, val register: List<ReminderInstance>, val keep: Set<String>)

    fun compute(registered: Collection<ReminderInstance>, planned: Collection<ReminderInstance>): Diff {
        val old = registered.associateBy { it.dedupeKey }
        val new = planned.associateBy { it.dedupeKey }
        val keep = new.filter { (k, v) -> old[k] == v }.keys
        return Diff(old.keys - keep, new.values.filter { it.dedupeKey !in keep }, keep)
    }
}

/** System time moved backwards: an occurrence that already fired must not ring again (PRD 3.2, R25.5). */
object FireGuard {
    fun shouldFire(dedupeKey: String, logs: Collection<DeliveryLog>): Boolean =
        logs.none { it.dedupeKey == dedupeKey && it.firedAt != null }
}

/** Missed-reminder rules of PRD 3.6 as revised by T22. */
object MissedDetector {
    fun isMissed(log: DeliveryLog, now: Instant): Boolean {
        if (log.cancelledByUserAt != null) return false
        if (log.firedAt == null) return now.isAfter(log.scheduledAt.plus(onTimeWindow(log.scheduleTier)))
        if (log.alertMode == AlertMode.SILENT) return false
        return log.ackAt == null && now.isAfter(log.scheduledAt.plus(Duration.ofMinutes(TimeConstants.MISSED_GRACE_MINUTES)))
    }
}

/**
 * Make-up queue (PRD 3.6, R34): on unlock or cold start, missed reminders of the last 24 hours that
 * were not announced yet are bundled into one digest notification; older ones are archived silently
 * but stay queryable in the make-up list.
 */
class MakeupQueue {
    private val announced = HashSet<String>()

    data class Decision(val digest: List<DeliveryLog>, val silentlyArchived: List<DeliveryLog>, val allMissed: List<DeliveryLog>)

    fun onUnlockOrColdStart(logs: Collection<DeliveryLog>, now: Instant): Decision {
        val missed = logs.filter { MissedDetector.isMissed(it, now) }.sortedBy { it.scheduledAt }
        val windowStart = now.minus(Duration.ofHours(TimeConstants.MAKEUP_WINDOW_HOURS))
        val (recent, old) = missed.partition { it.scheduledAt.isAfter(windowStart) }
        val digest = recent.filter { it.dedupeKey !in announced }
        announced += digest.map { it.dedupeKey }
        return Decision(digest, old, missed)
    }
}

/** Periods excluded from the denominator (PRD 12.2). Battery optimisation is deliberately absent (C20). */
enum class UnreachableReason { POWERED_OFF, FORCE_STOPPED, NOTIFICATIONS_DISABLED, CHANNEL_DISABLED }

data class TimeRange(val from: Instant, val to: Instant) {
    operator fun contains(t: Instant): Boolean = !t.isBefore(from) && t.isBefore(to)
    fun overlapWith(other: TimeRange): Duration {
        val start = maxOf(from, other.from)
        val end = minOf(to, other.to)
        return if (end.isAfter(start)) Duration.between(start, end) else Duration.ZERO
    }
}

data class UnreachablePeriod(val range: TimeRange, val reason: UnreachableReason)

data class TierStats(val tier: ScheduleTier, val planned: Int, val delivered: Int, val rate: Double?, val insufficientSample: Boolean) {
    fun meetsTarget(): Boolean? = rate?.let { it >= target(tier) }

    companion object {
        /** PRD 12.2 thresholds. */
        fun target(tier: ScheduleTier): Double = when (tier) {
            ScheduleTier.ALARM_CLOCK -> 0.995
            ScheduleTier.EXACT -> 0.98
            ScheduleTier.INEXACT -> 0.90
        }
    }
}

data class DeliveryReport(
    val byTier: Map<ScheduleTier, TierStats>,
    val undelivered: List<DeliveryLog>,
    val failReasons: Map<FailReason, Int>,
    val unreachable: Duration,
    /** Share of the window with exact-alarm and notification permission granted (PRD 12.2 "权限覆盖率"). */
    val permissionCoverage: Double,
)

/**
 * The delivery-rate definition of PRD 12.2 as revised by T17, C20 and C21. An instance enters the
 * denominator once its on-time window has fully elapsed, unless the user cancelled it before it was due
 * or it was due during an unreachable period. It counts as delivered when it fired and its notification
 * was posted inside the window. Fewer than 30 samples show "样本不足" instead of a percentage.
 */
object DeliveryStatsCalculator {
    fun compute(
        logs: Collection<DeliveryLog>,
        now: Instant,
        unreachable: List<UnreachablePeriod> = emptyList(),
        permissionGranted: List<TimeRange> = emptyList(),
    ): DeliveryReport {
        val window = TimeRange(now.minus(Duration.ofDays(TimeConstants.DELIVERY_WINDOW_DAYS)), now)
        val eligible = logs.filter { log ->
            log.scheduledAt in window &&
                !log.scheduledAt.plus(onTimeWindow(log.scheduleTier)).isAfter(now) &&
                log.cancelledByUserAt.let { it == null || it.isAfter(log.scheduledAt) } &&
                unreachable.none { log.scheduledAt in it.range }
        }
        val delivered = eligible.filter(::isDelivered)
        val byTier = ScheduleTier.entries.associateWith { tier ->
            val planned = eligible.count { it.scheduleTier == tier }
            val ok = delivered.count { it.scheduleTier == tier }
            val insufficient = planned < TimeConstants.DELIVERY_MIN_SAMPLE
            TierStats(tier, planned, ok, if (insufficient) null else ok.toDouble() / planned, insufficient)
        }
        val undelivered = eligible.filterNot(::isDelivered)
        val failReasons = undelivered.groupingBy { it.failReason ?: FailReason.UNKNOWN }.eachCount()
        val unreachableTotal = unreachable.fold(Duration.ZERO) { acc, p -> acc + p.range.overlapWith(window) }
        val granted = permissionGranted.fold(Duration.ZERO) { acc, r -> acc + r.overlapWith(window) }
        val coverage = granted.toMillis().toDouble() / Duration.between(window.from, window.to).toMillis()
        return DeliveryReport(byTier, undelivered, failReasons, unreachableTotal, coverage.coerceIn(0.0, 1.0))
    }

    fun isDelivered(log: DeliveryLog): Boolean {
        val posted = log.postedAt ?: return false
        if (log.firedAt == null) return false
        // "<= ZERO" rather than !isPositive: Duration.isPositive is JDK 18+, the target is JVM 17 / Android.
        return Duration.between(log.scheduledAt, posted).minus(onTimeWindow(log.scheduleTier)) <= Duration.ZERO
    }
}
