package com.yoyo.reminder.core.domain.scheduling

import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.ScheduleTier
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.model.time.TimeConstants
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime

/** Android 12 (API 31) is where exact alarms started to need a permission (PRD 2.1). */
const val API_EXACT_ALARM_PERMISSION = 31

/**
 * Chooses how an instance is scheduled (PRD 6.3 R3.1 as revised by T5). The user only picks the
 * alert mode; without exact-alarm permission every mode degrades to INEXACT and the UI marks it.
 */
object TierSelector {
    fun select(mode: AlertMode, canScheduleExact: Boolean, sdkInt: Int): ScheduleTier {
        val exactAllowed = sdkInt < API_EXACT_ALARM_PERMISSION || canScheduleExact
        return when {
            !exactAllowed -> ScheduleTier.INEXACT
            mode == AlertMode.ALARM -> ScheduleTier.ALARM_CLOCK
            else -> ScheduleTier.EXACT
        }
    }

    /** Only exact alarms may start a foreground service from the background (T3). */
    fun mayStartForegroundService(tier: ScheduleTier, mode: AlertMode): Boolean =
        mode == AlertMode.ALARM && tier != ScheduleTier.INEXACT

    /** Inexact instances show "可能延迟" next to the event (PRD 2.1, R24.1). */
    fun mayBeDelayed(tier: ScheduleTier): Boolean = tier == ScheduleTier.INEXACT
}

/** Idempotency key of an instance (PRD 3.6 as revised by T21). */
object DedupeKey {
    fun of(sourceType: SourceType, sourceId: String, specId: String, occurrenceLocal: LocalDateTime, snoozeSeq: Int = 0): String {
        val raw = "${sourceType.name}|$sourceId|$specId|$occurrenceLocal|$snoozeSeq"
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    }
}

/** One AlarmManager registration: an alarm-mode instance alone, or a group of instances within 60 s. */
data class AlarmSlot(val triggerAt: Instant, val instances: List<ReminderInstance>)

data class BudgetPlan(val registered: List<AlarmSlot>, val deferred: List<ReminderInstance>)

/**
 * Global AlarmManager budget (PRD 8.4 as revised by T1): AOSP caps an app at 500 concurrent alarms,
 * so at most [budget] slots are registered, nearest first; the rest wait in the instance table and are
 * registered after each fire and by the daily WorkManager pass. Non-alarm instances due within the
 * same 60-second window share one slot (C23); alarm-mode instances always get their own.
 */
class AlarmBudget(
    private val budget: Int = TimeConstants.ALARM_BUDGET,
    private val groupWindowSeconds: Long = TimeConstants.GROUP_WINDOW_SECONDS,
) {
    fun plan(instances: Collection<ReminderInstance>, now: Instant): BudgetPlan {
        val future = instances.filter { it.scheduledAt.isAfter(now) }.sortedWith(compareBy({ it.scheduledAt }, { it.dedupeKey }))
        val slots = ArrayList<AlarmSlot>()
        var open: MutableList<ReminderInstance>? = null
        var openAnchor: Instant? = null
        fun close() {
            open?.let { slots += AlarmSlot(openAnchor!!, it.toList()) }
            open = null
            openAnchor = null
        }
        for (i in future) {
            if (i.alertMode == AlertMode.ALARM) {
                slots += AlarmSlot(i.scheduledAt, listOf(i))
                continue
            }
            val anchor = openAnchor
            if (anchor != null && i.scheduledAt.isBefore(anchor.plusSeconds(groupWindowSeconds))) {
                open!!.add(i)
            } else {
                close()
                open = mutableListOf(i)
                openAnchor = i.scheduledAt
            }
        }
        close()
        slots.sortBy { it.triggerAt }
        val registered = slots.take(budget)
        val registeredKeys = registered.flatMap { s -> s.instances.map { it.dedupeKey } }.toSet()
        return BudgetPlan(registered, future.filter { it.dedupeKey !in registeredKeys })
    }
}

/**
 * Stable, unique PendingIntent request codes (PRD 2.4, R26.8). Codes include the namespace so two
 * accounts never share one (R37). Codes are handed out sequentially; a released code is not reused
 * while its key is still registered.
 */
class RequestCodeAllocator {
    private val byKey = HashMap<String, Int>()
    private var next = 1

    fun codeFor(namespace: String, dedupeKey: String): Int = byKey.getOrPut("$namespace|$dedupeKey") { next++ }

    fun release(namespace: String, dedupeKey: String) {
        byKey.remove("$namespace|$dedupeKey")
    }

    fun codesOf(namespace: String): Map<String, Int> =
        byKey.filterKeys { it.startsWith("$namespace|") }.mapKeys { it.key.removePrefix("$namespace|") }
}

enum class PermissionChange { NONE, GRANTED, REVOKED }

/**
 * Detects exact-alarm permission changes (T2). The system broadcasts only grants; a revocation kills
 * the process and drops every exact alarm silently, so it can only be found by comparing the current
 * state with the last recorded one at cold start, at unlock and in the daily check.
 */
class ExactAlarmPermissionWatcher(private var lastKnown: Boolean) {
    fun check(current: Boolean): PermissionChange {
        val change = when {
            current == lastKnown -> PermissionChange.NONE
            current -> PermissionChange.GRANTED
            else -> PermissionChange.REVOKED
        }
        lastKnown = current
        return change
    }
}

enum class RebuildTrigger {
    BOOT_COMPLETED, QUICKBOOT_POWERON, LOCKED_BOOT_COMPLETED, MY_PACKAGE_REPLACED, TIME_SET, TIMEZONE_CHANGED,
    DATE_CHANGED, EXACT_ALARM_GRANTED, EXACT_ALARM_REVOKED_DETECTED, DAILY_CHECK, COLD_START,
}

data class RebuildAction(val fullRebuild: Boolean, val clearOccurrenceCache: Boolean, val directBootOnly: Boolean)

/** What each lifecycle trigger does (PRD R23 as revised by T2 and T11). */
object RebuildPolicy {
    fun actionFor(trigger: RebuildTrigger): RebuildAction = when (trigger) {
        RebuildTrigger.LOCKED_BOOT_COMPLETED -> RebuildAction(fullRebuild = false, clearOccurrenceCache = false, directBootOnly = true)
        RebuildTrigger.TIME_SET, RebuildTrigger.TIMEZONE_CHANGED, RebuildTrigger.DATE_CHANGED ->
            RebuildAction(fullRebuild = true, clearOccurrenceCache = true, directBootOnly = false)
        RebuildTrigger.COLD_START -> RebuildAction(fullRebuild = false, clearOccurrenceCache = false, directBootOnly = false)
        else -> RebuildAction(fullRebuild = true, clearOccurrenceCache = false, directBootOnly = false)
    }
}
