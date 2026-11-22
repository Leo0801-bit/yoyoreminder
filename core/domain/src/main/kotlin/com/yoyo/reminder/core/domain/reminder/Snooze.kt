package com.yoyo.reminder.core.domain.reminder

import com.yoyo.reminder.core.domain.scheduling.DedupeKey
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.time.TimeConstants
import java.time.Instant

/** How a fired reminder is shown. */
data class ReminderUi(
    val escalated: Boolean,
    val fullScreen: Boolean,
    /** Without full-screen permission an escalation becomes a high-priority notification that keeps ringing. */
    val highPriorityContinuousRing: Boolean,
    val snoozeEnabled: Boolean,
    val snoozeOffered: Boolean,
)

/**
 * Snooze rules of PRD 3.6 / R24.7 as unified by C22: every snooze creates a new instance; from the
 * third snooze of the same occurrence on, the next firing is escalated (full screen if available,
 * otherwise a continuously ringing high-priority notification) and the snooze button is disabled for
 * the first five seconds; after ten snoozes only "close" and "complete" remain.
 */
object SnoozePolicy {
    val allowedMinutes: Set<Long> = setOf(5, 10, 15)
    const val ESCALATE_FROM_SNOOZE = 3
    const val MAX_SNOOZES = 10
    const val SNOOZE_LOCK_SECONDS = 5L

    fun snooze(fired: ReminderInstance, minutes: Long, now: Instant): ReminderInstance {
        require(minutes in allowedMinutes) { "snooze must be one of $allowedMinutes minutes" }
        require(fired.snoozeCount < MAX_SNOOZES) { "snooze limit reached" }
        val count = fired.snoozeCount + 1
        val key = DedupeKey.of(fired.sourceType, fired.sourceId, fired.specId, fired.occurrenceLocal, snoozeSeq = count)
        return fired.copy(
            id = key,
            dedupeKey = key,
            scheduledAt = now.plusSeconds(minutes * TimeConstants.SECONDS_PER_MINUTE),
            snoozeCount = count,
        )
    }

    fun uiFor(instance: ReminderInstance, fullScreenAvailable: Boolean, secondsShown: Long, alarmMode: Boolean): ReminderUi {
        val escalated = instance.snoozeCount >= ESCALATE_FROM_SNOOZE
        val offered = instance.snoozeCount < MAX_SNOOZES
        val fullScreen = (alarmMode || escalated) && fullScreenAvailable
        return ReminderUi(
            escalated = escalated,
            fullScreen = fullScreen,
            highPriorityContinuousRing = escalated && !fullScreenAvailable,
            snoozeEnabled = offered && (!escalated || secondsShown >= SNOOZE_LOCK_SECONDS),
            snoozeOffered = offered,
        )
    }
}
