package com.yoyo.reminder.core.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.util.Log
import com.yoyo.reminder.core.domain.scheduling.RebuildTrigger
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SchedulerEntryPoint {
    fun scheduler(): ReminderScheduler
}

private fun Context.userUnlocked(): Boolean = getSystemService(UserManager::class.java).isUserUnlocked

/** Only reached after unlock: injected singletons open the credential-protected database. */
fun Context.scheduler(): ReminderScheduler = EntryPointAccessors.fromApplication(applicationContext, SchedulerEntryPoint::class.java).scheduler()

/**
 * Alarm firing and notification buttons. Not exported: only our own immutable PendingIntents reach it (R26.8).
 * Direct-boot aware: before the first unlock it shows a content-free reminder from the mirror instead (R23.3).
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!context.userUnlocked()) {
            if (intent.action == ACTION_FIRE) LockedBootAlarms.fire(context, intent.getIntExtra(EXTRA_CODE, -1))
            return
        }
        val scheduler = context.scheduler()
        when (intent.action) {
            ACTION_FIRE -> scheduler.onAlarm(intent.getIntExtra(EXTRA_CODE, -1), goAsync())
            ReminderNotifier.ACTION_COMPLETE, ReminderNotifier.ACTION_SNOOZE, ReminderNotifier.ACTION_DISMISS -> {
                val key = intent.getStringExtra(ReminderNotifier.EXTRA_KEY) ?: return
                scheduler.onAction(key, intent.action!!, intent.getLongExtra(ReminderNotifier.EXTRA_MINUTES, DEFAULT_SNOOZE), goAsync())
            }
        }
    }

    companion object {
        const val ACTION_FIRE = "com.yoyo.reminder.FIRE"
        const val EXTRA_CODE = "code"
        private const val DEFAULT_SNOOZE = 10L
    }
}

/** Lifecycle events after which registered alarms may be gone or wrong (PRD R23.3–R23.6, T2, T11). */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            LockedBootAlarms.restore(context)
            return
        }
        if (!context.userUnlocked()) return
        val trigger = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> RebuildTrigger.BOOT_COMPLETED
            ACTION_QUICKBOOT -> RebuildTrigger.QUICKBOOT_POWERON
            Intent.ACTION_MY_PACKAGE_REPLACED -> RebuildTrigger.MY_PACKAGE_REPLACED
            Intent.ACTION_TIME_CHANGED -> RebuildTrigger.TIME_SET
            Intent.ACTION_TIMEZONE_CHANGED -> RebuildTrigger.TIMEZONE_CHANGED
            Intent.ACTION_DATE_CHANGED -> RebuildTrigger.DATE_CHANGED
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> RebuildTrigger.EXACT_ALARM_GRANTED
            else -> return
        }
        context.scheduler().onSystemEvent(trigger, goAsync())
    }

    companion object {
        const val ACTION_QUICKBOOT = "android.intent.action.QUICKBOOT_POWERON"
    }
}

/**
 * Before the first unlock after a reboot (R23.3): re-register the mirrored slots and, when one fires, show a
 * content-free reminder; alarm mode still rings. After unlock BOOT_COMPLETED runs the full rebuild, which replaces
 * these registrations (same PendingIntents) with complete ones.
 */
object LockedBootAlarms {
    private const val TAG = "YoyoDirectBoot"

    fun restore(context: Context) {
        val dp = context.createDeviceProtectedStorageContext()
        val am = context.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        val slots = DirectBootMirror(dp).read().filter { it.triggerAtMillis > now }
        for (s in slots) {
            val pi = ReminderScheduler.alarmPendingIntent(context, s.code, PendingIntent.FLAG_UPDATE_CURRENT) ?: continue
            runCatching {
                if (s.tier == "INEXACT" || !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.triggerAtMillis, pi)
                else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.triggerAtMillis, pi)
            }.onFailure { Log.w(TAG, "restore failed for ${s.code}", it) }
        }
        Log.i(TAG, "restored ${slots.size} alarm(s) before unlock")
    }

    fun fire(context: Context, code: Int) {
        val dp = context.createDeviceProtectedStorageContext()
        val slot = DirectBootMirror(dp).slot(code)
        val notifier = ReminderNotifier(context)
        notifier.ensureChannels()
        val n = notifier.buildLocked(slot?.channel ?: ReminderNotifier.CH_TASK)
        val id = ReminderNotifier.MAKEUP_ID + 1 + (code % LOCKED_ID_SPREAD)
        if (slot?.alarm == true && AlarmRingService.start(context, "locked-$code", id, n, slot.ignoreSilent)) return
        notifier.post(id, n)
        ReminderSound.playRingOnce(context)
    }

    private const val LOCKED_ID_SPREAD = 7
}
