package com.yoyo.reminder.core.data.platform

import android.content.Intent
import com.yoyo.reminder.core.data.alarm.AlarmState
import com.yoyo.reminder.core.data.alarm.LoggedDelivery
import com.yoyo.reminder.core.model.AlertMode
import kotlinx.coroutines.flow.StateFlow

/**
 * What feature pages may see of the reminder scheduler. Implemented in :core-notification and bound with Hilt,
 * so feature modules depend on :core-data only (PRD 1.4).
 */
interface ReminderEngine {
    val state: StateFlow<AlarmState>
    fun canScheduleExact(): Boolean
    fun canFullScreen(): Boolean
    /** Reminder channels the user switched off in system settings (R26.2). */
    fun disabledChannels(): List<String>
    fun scheduleTest(mode: AlertMode, seconds: Long)
    fun requestRebuild(reason: String)
    fun missed(): List<LoggedDelivery>
    /** Opens the system page of one notification channel. */
    fun channelSettingsIntent(channelId: String): Intent
}
