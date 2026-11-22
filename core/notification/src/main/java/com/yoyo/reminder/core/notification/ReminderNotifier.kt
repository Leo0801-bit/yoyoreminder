package com.yoyo.reminder.core.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.yoyo.reminder.core.data.alarm.ScheduledReminder
import com.yoyo.reminder.core.domain.reminder.ReminderUi
import com.yoyo.reminder.core.domain.scheduling.TierSelector
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.SourceType

/**
 * Builds and posts reminder notifications.
 *
 * Channels follow R26.1 (ids frozen: task, course, holiday, snooze, service) and carry no sound or vibration:
 * Android 15+ notification cooldown and HyperOS channel rewriting drop channel sounds, so the app plays them
 * itself (ReminderSound / AlarmRingService). Details are hidden on the lock screen unless the user allowed
 * them (R26.7). Every PendingIntent is immutable with a unique request code (R26.8).
 */
class ReminderNotifier(private val context: Context) {
    private val nm = NotificationManagerCompat.from(context)

    fun ensureChannels() {
        val m = context.getSystemService(NotificationManager::class.java)
        LEGACY_CHANNELS.forEach { m.deleteNotificationChannel(it) }
        fun channel(id: String, name: Int, desc: Int, importance: Int) = NotificationChannel(id, context.getString(name), importance).apply {
            description = context.getString(desc)
            setSound(null, null)
            enableVibration(false)
        }
        m.createNotificationChannels(
            listOf(
                channel(CH_TASK, R.string.ch_task, R.string.ch_task_desc, NotificationManager.IMPORTANCE_HIGH),
                channel(CH_COURSE, R.string.ch_course, R.string.ch_course_desc, NotificationManager.IMPORTANCE_HIGH),
                channel(CH_HOLIDAY, R.string.ch_holiday, R.string.ch_holiday_desc, NotificationManager.IMPORTANCE_HIGH),
                channel(CH_SNOOZE, R.string.ch_snooze, R.string.ch_snooze_desc, NotificationManager.IMPORTANCE_HIGH),
                channel(CH_SERVICE, R.string.ch_service, R.string.ch_service_desc, NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }

    fun canFullScreen(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    /** Channels the user switched off (R26.2: the home banner says reminders may be unreachable). */
    fun disabledChannels(): List<String> {
        val m = context.getSystemService(NotificationManager::class.java)
        return listOf(CH_TASK, CH_COURSE, CH_HOLIDAY, CH_SNOOZE).filter { m.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE }
    }

    fun channelFor(r: ScheduledReminder): String = when {
        r.instance.snoozeCount > 0 -> CH_SNOOZE
        r.instance.sourceType == SourceType.COURSE -> CH_COURSE
        r.instance.sourceType == SourceType.HOLIDAY -> CH_HOLIDAY
        else -> CH_TASK
    }

    /**
     * Builds the notification of one fired reminder; [ui] comes from the domain's snooze / escalation rules (C22).
     * [inUse]: screen on and unlocked. A 响铃 reminder then also carries a full-screen intent, which Android turns into a
     * persistent heads-up banner while the phone is in use, on every brand, even where ordinary heads-up banners for
     * third-party apps are off by default (HyperOS "悬浮通知"). With the screen off or locked it stays a normal notification.
     */
    fun build(r: ScheduledReminder, ui: ReminderUi, showOnLockScreen: Boolean, snoozeMinutes: Long, inUse: Boolean = false): Notification {
        val i = r.instance
        val id = notificationId(i.dedupeKey)
        val alarmLike = i.alertMode == AlertMode.ALARM || ui.escalated
        val b = NotificationCompat.Builder(context, channelFor(r))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(r.title)
            .setContentText(r.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(r.body))
            .setContentIntent(openIntent(r, id))
            .setDeleteIntent(actionIntent(i.dedupeKey, ACTION_DISMISS))
            .setWhen(i.scheduledAt.toEpochMilli())
            .setShowWhen(true)
            .setAutoCancel(!alarmLike)
            .setOngoing(alarmLike)
            .setSilent(i.alertMode == AlertMode.SILENT && !ui.escalated)
            .setCategory(if (alarmLike) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(if (i.alertMode == AlertMode.SILENT) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setVisibility(if (showOnLockScreen) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(privateVersion(channelFor(r)))
            .setGroup(GROUP)
            .addAction(0, context.getString(R.string.n_complete), actionIntent(i.dedupeKey, ACTION_COMPLETE))
        if (TierSelector.mayBeDelayed(i.scheduleTier)) b.setSubText(context.getString(R.string.n_may_delay))
        if (i.snoozeCount > 0) b.setSubText(context.getString(R.string.n_snoozed_times, i.snoozeCount))
        // Escalated reminders lock "稍后" for 5 s, which only the full-screen page can enforce, so the notification omits it.
        if (ui.snoozeOffered && !ui.escalated) {
            b.addAction(0, context.getString(R.string.n_snooze, snoozeMinutes.toInt()), actionIntent(i.dedupeKey, ACTION_SNOOZE, snoozeMinutes))
        }
        val ringBanner = i.alertMode == AlertMode.RING && !ui.escalated && inUse && canFullScreen()
        if ((alarmLike && ui.fullScreen) || ringBanner) {
            val full = PendingIntent.getActivity(
                context, id,
                Intent(context, AlarmActivity::class.java).putExtra(EXTRA_KEY, i.dedupeKey).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            b.setFullScreenIntent(full, true)
        }
        return b.build()
    }

    private fun privateVersion(channel: String): Notification = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(context.getString(R.string.n_private_title))
        .setContentText(context.getString(R.string.n_private_body))
        .build()

    /** Tapping opens the event detail through the deep link (R26.10); the activity also records the ack. */
    private fun openIntent(r: ScheduledReminder, id: Int): PendingIntent {
        val i = r.instance
        val data = if (i.sourceType == SourceType.EVENT) Uri.parse("yoyo://event/${Uri.encode(i.sourceId)}?occ=${i.occurrenceLocal}") else Uri.parse("yoyo://today")
        val intent = Intent(Intent.ACTION_VIEW, data).setPackage(context.packageName).putExtra(EXTRA_KEY, i.dedupeKey)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun post(id: Int, n: Notification) {
        try {
            nm.notify(id, n)
        } catch (e: SecurityException) {
            Log.w(TAG, "notification permission missing", e)
        }
    }

    fun showGroupSummary(count: Int) {
        if (count < 2) return
        post(
            SUMMARY_ID,
            NotificationCompat.Builder(context, CH_TASK)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.n_group_summary, count))
                .setGroup(GROUP).setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN).setSilent(true)
                .setAutoCancel(true)
                .build(),
        )
    }

    /** One digest for missed reminders on unlock / cold start (R3.3, 29.2: at most one per event). */
    fun showMakeupDigest(titles: List<String>) {
        if (titles.isEmpty()) return
        val open = PendingIntent.getActivity(
            context, MAKEUP_ID, Intent(Intent.ACTION_VIEW, Uri.parse("yoyo://makeup")).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        post(
            MAKEUP_ID,
            NotificationCompat.Builder(context, CH_SERVICE)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.n_makeup_title, titles.size))
                .setContentText(context.getString(R.string.n_makeup_body, titles.take(MAKEUP_TITLES).joinToString("、")))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(privateVersion(CH_SERVICE))
                .setContentIntent(open).setAutoCancel(true).setSilent(true)
                .build(),
        )
    }

    /** Before the first unlock after a reboot only a content-free notice is possible (direct boot, R23.3). */
    fun buildLocked(channel: String): Notification = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(context.getString(R.string.n_locked_title))
        .setContentText(context.getString(R.string.n_locked_body))
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .build()

    fun cancel(dedupeKey: String) = nm.cancel(notificationId(dedupeKey))

    private fun actionIntent(key: String, action: String, minutes: Long = 0): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, AlarmReceiver::class.java).setAction(action).setData(Uri.parse("yoyo-action://reminder/$key/$action/$minutes"))
            .putExtra(EXTRA_KEY, key).putExtra(EXTRA_MINUTES, minutes),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val TAG = "YoyoNotifier"
        // R26.1: frozen channel ids.
        const val CH_TASK = "task"
        const val CH_COURSE = "course"
        const val CH_HOLIDAY = "holiday"
        const val CH_SNOOZE = "snooze"
        const val CH_SERVICE = "service"
        private val LEGACY_CHANNELS = listOf("yoyo.alarm", "yoyo.ring", "yoyo.silent", "yoyo.alarm.v2", "yoyo.ring.v2")

        const val GROUP = "yoyo.reminders"
        const val SUMMARY_ID = 1
        const val MAKEUP_ID = 2
        private const val MAKEUP_TITLES = 3
        const val ACTION_OPEN = "com.yoyo.reminder.OPEN"
        const val ACTION_COMPLETE = "com.yoyo.reminder.COMPLETE"
        const val ACTION_SNOOZE = "com.yoyo.reminder.SNOOZE"
        const val ACTION_DISMISS = "com.yoyo.reminder.DISMISS"
        const val EXTRA_KEY = "key"
        const val EXTRA_MINUTES = "minutes"

        /** Stable id per dedupe key; ids 1..9 are reserved for summary / digest notifications. */
        fun notificationId(key: String): Int = (key.hashCode() and Int.MAX_VALUE).coerceAtLeast(RESERVED_IDS)
        private const val RESERVED_IDS = 10
    }
}
