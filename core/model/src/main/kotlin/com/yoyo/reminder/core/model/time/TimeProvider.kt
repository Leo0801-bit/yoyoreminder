package com.yoyo.reminder.core.model.time

import java.time.Instant
import java.time.ZoneId

/**
 * The single entry point for reading the clock (PRD R27.7). Business code must not call
 * Instant.now() or System.currentTimeMillis(); tools/check.sh enforces this outside this file.
 */
interface TimeProvider {
    fun now(): Instant
    fun zone(): ZoneId
}

object SystemTimeProvider : TimeProvider {
    override fun now(): Instant = Instant.now()
    override fun zone(): ZoneId = ZoneId.systemDefault()
}

/** Deterministic clock for tests and for replaying scenarios. */
class FixedTimeProvider(private var instant: Instant, private var zoneId: ZoneId) : TimeProvider {
    override fun now(): Instant = instant
    override fun zone(): ZoneId = zoneId
    fun set(newInstant: Instant) { instant = newInstant }
    fun advanceSeconds(seconds: Long) { instant = instant.plusSeconds(seconds) }
    fun moveTo(newZone: ZoneId) { zoneId = newZone }
}

/** Time constants live here instead of magic numbers (PRD 1.6). */
object TimeConstants {
    const val SECONDS_PER_MINUTE: Long = 60
    const val MINUTES_PER_HOUR: Long = 60
    const val HOURS_PER_DAY: Long = 24
    const val DAYS_PER_WEEK: Long = 7

    /** Missed-reminder grace for alarm and ring modes (PRD 3.6). */
    const val MISSED_GRACE_MINUTES: Long = 15

    /** Make-up queue window (PRD 3.6). */
    const val MAKEUP_WINDOW_HOURS: Long = 24

    /** Notification grouping window (PRD 3.6 as revised by C23). */
    const val GROUP_WINDOW_SECONDS: Long = 60

    /** On-time windows per tier for the delivery rate (PRD 12.2 as revised by T17). */
    const val ON_TIME_WINDOW_EXACT_SECONDS: Long = 60
    const val ON_TIME_WINDOW_INEXACT_MINUTES: Long = 15

    /** Delivery statistics window and minimum sample (PRD 12.2). */
    const val DELIVERY_WINDOW_DAYS: Long = 30
    const val DELIVERY_MIN_SAMPLE: Int = 30

    /** DeliveryLog retention (C19). */
    const val DELIVERY_LOG_RETENTION_DAYS: Long = 90

    /** Expansion limits (PRD 3.1 step 6). */
    const val EXPANSION_MAX_INSTANCES: Int = 500
    const val EXPANSION_MAX_MONTHS: Long = 12

    /** Global AlarmManager budget (PRD 8.4 as revised by T1). */
    const val ALARM_BUDGET: Int = 200

    /** Course reminders are expanded four weeks ahead (PRD 8.4). */
    const val COURSE_WINDOW_WEEKS: Long = 4

    /** Default anchor for all-day reminders (PRD 29.2). */
    const val ALL_DAY_DEFAULT_HOUR: Int = 9

    /** Account deletion cooling-off (PRD R21). */
    const val ACCOUNT_DELETION_COOLING_DAYS: Long = 7

    /** Verification code resend interval (PRD R29.1). */
    const val VERIFICATION_RESEND_SECONDS: Long = 60
}
