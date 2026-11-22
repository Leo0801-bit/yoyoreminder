package com.yoyo.reminder.core.notification

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.lifecycleScope
import com.yoyo.reminder.core.data.alarm.ScheduledReminder
import com.yoyo.reminder.core.domain.reminder.SnoozePolicy
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.ui.component.ButtonEmphasis
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/**
 * Full-screen alarm page over the lock screen (page 21): its own activity and task, never part of the main
 * navigation stack (22.3); no gesture closes it, only buttons (22.4). If the reminder is gone it says so (29.3).
 */
class AlarmActivity : ComponentActivity() {
    /**
     * singleInstance: a reminder that fires while this page is open arrives here. Without switching to it, "完成" acted on
     * the old reminder and closed the page while the new one kept ringing, so it took several taps to silence.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getStringExtra(ReminderNotifier.EXTRA_KEY) == this.intent.getStringExtra(ReminderNotifier.EXTRA_KEY)) return
        setIntent(intent)
        recreate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val key = intent.getStringExtra(ReminderNotifier.EXTRA_KEY)
        if (key == null) {
            finish()
            return
        }
        val scheduler = scheduler()
        var loaded by mutableStateOf<ScheduledReminder?>(null)
        var missing by mutableStateOf(false)
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { scheduler.reminderFor(key) }
            if (r == null) missing = true else loaded = r
        }
        // One tap, one action: a second tap while the page is closing must not record a second acknowledgement.
        var handled = false
        fun act(action: String, minutes: Long = 0) {
            if (handled) return
            handled = true
            scheduler.onAction(key, action, minutes, null)
            finish()
        }
        setContent {
            YoyoTheme {
                val r = loaded
                when {
                    r != null -> {
                        val ui = SnoozePolicy.uiFor(r.instance, scheduler.notifier.canFullScreen(), 0, r.instance.alertMode == AlertMode.ALARM)
                        AlarmPage(r, ui.escalated, ui.snoozeOffered, onComplete = { act(ReminderNotifier.ACTION_COMPLETE) }, onSnooze = { act(ReminderNotifier.ACTION_SNOOZE, it) }, onClose = { act(ReminderNotifier.ACTION_DISMISS); scheduler.notifier.cancel(key) })
                    }
                    missing -> CancelledPage { AlarmRingService.stop(this, key); finish() }
                    else -> Column(Modifier.fillMaxSize().background(YoyoTheme.colors.alarmBackground)) {}
                }
            }
        }
    }
}

@Composable
private fun CancelledPage(onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(YoyoTheme.colors.alarmBackground).safeDrawingPadding().padding(YoyoTheme.spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(R.string.alarm_cancelled), style = YoyoTheme.type.title, color = YoyoTheme.colors.onAlarm)
        Spacer(Modifier.height(YoyoTheme.spacing.xl))
        YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_close), onClose, emphasis = ButtonEmphasis.ACCENT)
    }
}

@Composable
private fun AlarmPage(r: ScheduledReminder, escalated: Boolean, snoozeOffered: Boolean, onComplete: () -> Unit, onSnooze: (Long) -> Unit, onClose: () -> Unit) {
    var shownSeconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (shownSeconds < SnoozePolicy.SNOOZE_LOCK_SECONDS) { delay(ONE_SECOND_MS); shownSeconds++ }
    }
    val snoozeEnabled = snoozeOffered && (!escalated || shownSeconds >= SnoozePolicy.SNOOZE_LOCK_SECONDS)
    val c = YoyoTheme.colors
    Column(Modifier.fillMaxSize().background(c.alarmBackground).safeDrawingPadding().padding(YoyoTheme.spacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Text(dateText().time(r.instance.scheduledAt.atZone(ZoneId.systemDefault()).toLocalDateTime()), color = c.onAlarm, style = YoyoTheme.type.clock)
        Spacer(Modifier.height(YoyoTheme.spacing.l))
        Text(r.title, color = c.onAlarm, style = YoyoTheme.type.title, textAlign = TextAlign.Center)
        Spacer(Modifier.height(YoyoTheme.spacing.s))
        Text(r.body, color = c.onAlarm, style = YoyoTheme.type.body, textAlign = TextAlign.Center)
        if (r.instance.snoozeCount > 0) {
            Text(stringResource(R.string.alarm_snoozed_count, r.instance.snoozeCount), color = c.accent, style = YoyoTheme.type.caption, modifier = Modifier.padding(top = YoyoTheme.spacing.s))
        }
        Spacer(Modifier.weight(1f))
        YoyoButton(stringResource(R.string.n_complete), onComplete, Modifier.fillMaxWidth().heightIn(min = YoyoTheme.spacing.touch * 2), emphasis = ButtonEmphasis.ACCENT)
        Spacer(Modifier.height(YoyoTheme.spacing.m))
        if (snoozeOffered) {
            Text(
                if (snoozeEnabled) stringResource(R.string.alarm_snooze_label) else stringResource(R.string.alarm_snooze_locked, (SnoozePolicy.SNOOZE_LOCK_SECONDS - shownSeconds).toInt()),
                color = c.onAlarm, style = YoyoTheme.type.caption, modifier = Modifier.padding(bottom = YoyoTheme.spacing.s),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
                SnoozePolicy.allowedMinutes.sorted().forEach { m ->
                    YoyoButton(stringResource(R.string.alarm_snooze_minutes, m.toInt()), { onSnooze(m) }, Modifier.weight(1f), variant = ButtonVariant.OUTLINED, emphasis = ButtonEmphasis.ON_ALARM, enabled = snoozeEnabled)
                }
            }
        }
        YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_close), onClose, Modifier.padding(top = YoyoTheme.spacing.s), variant = ButtonVariant.TEXT, emphasis = ButtonEmphasis.ON_ALARM)
    }
}

private const val ONE_SECOND_MS = 1000L
