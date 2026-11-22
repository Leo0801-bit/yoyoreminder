package com.yoyo.reminder.feature.settings

import android.Manifest
import android.media.AudioManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoyo.reminder.core.data.platform.HealthItem
import com.yoyo.reminder.core.data.platform.Oem
import com.yoyo.reminder.core.data.platform.PlatformHealth
import com.yoyo.reminder.core.data.platform.SystemSettings
import com.yoyo.reminder.core.domain.delivery.DeliveryStatsCalculator
import com.yoyo.reminder.core.domain.delivery.MissedDetector
import com.yoyo.reminder.core.domain.delivery.TierStats
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.FailReason
import com.yoyo.reminder.core.model.SaveState
import com.yoyo.reminder.core.model.ScheduleTier
import com.yoyo.reminder.core.ui.component.BadgeTone
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.CardEmphasis
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoBadge
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.component.rememberOnResume
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
private fun tierLabel(t: ScheduleTier) = stringResource(when (t) { ScheduleTier.ALARM_CLOCK -> R.string.sc_tier_alarm; ScheduleTier.EXACT -> R.string.sc_tier_exact; ScheduleTier.INEXACT -> R.string.sc_tier_inexact })

@Composable
private fun reasonLabel(r: FailReason) = stringResource(
    when (r) {
        FailReason.PERMISSION_MISSING -> R.string.reason_permission
        FailReason.POWER_RESTRICTION -> R.string.reason_power
        FailReason.PROCESS_KILLED -> R.string.reason_killed
        FailReason.POWERED_OFF -> R.string.reason_off
        FailReason.FORCE_STOPPED -> R.string.reason_force
        FailReason.SYSTEM_QUOTA -> R.string.reason_quota
        FailReason.UNKNOWN -> R.string.reason_unknown
    },
)

private fun percent(v: Double) = String.format(Locale.ROOT, "%.1f%%", v * PERCENT)
private const val PERCENT = 100

/** Delivery self-check (page 18): 30-day rate per tier by the 12.2 definition, missed list and reasons. */
@Composable
fun SelfCheckScreen(vm: SettingsViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val text = dateText()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val alarms by vm.alarms.collectAsStateWithLifecycle()
    val scheduled = stringResource(R.string.sc_test_scheduled)
    val report = remember(alarms) { DeliveryStatsCalculator.compute(alarms.deliveryLogs, vm.now) }
    val volumes = rememberOnResume {
        val am = context.getSystemService(AudioManager::class.java)
        listOf(am.getStreamVolume(AudioManager.STREAM_ALARM), am.getStreamMaxVolume(AudioManager.STREAM_ALARM), am.getStreamVolume(AudioManager.STREAM_NOTIFICATION), am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION), am.ringerMode)
    }
    val missed = alarms.logs.filter { MissedDetector.isMissed(it.log, vm.now) }.sortedByDescending { it.log.scheduledAt }
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.sc_title), subtitle = stringResource(R.string.sc_window), onBack = nav::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            if (alarms.logs.isEmpty()) YoyoCard { YoyoListRow(stringResource(R.string.sc_unavailable), muted = true) }
            YoyoCard {
                ScheduleTier.entries.forEachIndexed { i, t ->
                    if (i > 0) YoyoDivider()
                    val st: TierStats = report.byTier.getValue(t)
                    YoyoListRow(
                        tierLabel(t),
                        subtitle = stringResource(R.string.sc_rate, st.planned, st.delivered, st.rate?.let(::percent) ?: stringResource(R.string.sc_insufficient)),
                        trailing = { YoyoBadge(stringResource(R.string.sc_target, percent(TierStats.target(t))), if (st.meetsTarget() == false) BadgeTone.DANGER else BadgeTone.NEUTRAL) },
                    )
                }
            }
            YoyoCard {
                YoyoListRow(stringResource(R.string.sc_registered, alarms.slots.size))
                YoyoDivider()
                val ringer = stringResource(when (volumes[4]) { AudioManager.RINGER_MODE_NORMAL -> R.string.sc_ringer_normal; AudioManager.RINGER_MODE_VIBRATE -> R.string.sc_ringer_vibrate; else -> R.string.sc_ringer_silent })
                YoyoListRow(
                    stringResource(R.string.sc_volumes, volumes[0], volumes[1], volumes[2], volumes[3], ringer),
                    subtitle = if (volumes[0] == 0 || volumes[2] == 0) stringResource(R.string.sc_volume_zero) else null,
                )
            }
            YoyoSectionHeader(stringResource(R.string.sc_test))
            YoyoChipFlow {
                listOf(AlertMode.RING to R.string.mode_ring, AlertMode.ALARM to R.string.mode_alarm, AlertMode.SILENT to R.string.mode_silent).forEach { (m, label) ->
                    YoyoButton(stringResource(label), { vm.test(m); scope.launch { snackbar.showSnackbar(scheduled) } }, variant = ButtonVariant.OUTLINED)
                }
            }
            if (report.failReasons.isNotEmpty()) {
                YoyoSectionHeader(stringResource(R.string.sc_reasons))
                YoyoCard { report.failReasons.forEach { (r, n) -> YoyoListRow(stringResource(R.string.sc_reason_line, reasonLabel(r), n)) } }
            }
            YoyoSectionHeader(stringResource(R.string.sc_missed))
            YoyoCard {
                if (missed.isEmpty()) YoyoListRow(stringResource(R.string.sc_missed_none), muted = true)
                missed.take(MAX_MISSED).forEachIndexed { i, m ->
                    if (i > 0) YoyoDivider()
                    val at = m.log.scheduledAt.atZone(vm.zone).toLocalDateTime()
                    val reason = if (m.log.firedAt != null && m.log.failReason == null) stringResource(R.string.reason_unhandled) else reasonLabel(m.log.failReason ?: FailReason.UNKNOWN)
                    YoyoListRow(m.title.ifBlank { stringResource(R.string.sc_missed_untitled) }, subtitle = "${text.mdw(at.toLocalDate())} ${text.time(at)} · ${tierLabel(m.log.scheduleTier)} · $reason")
                }
            }
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
}

private const val MAX_MISSED = 30

/** Permission guide (page 19): explanation, jump, and a re-check after returning (R29.6). */
@Composable
fun PermissionScreen(vm: SettingsViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    var recheck by remember { mutableIntStateOf(0) }
    // Re-read on every resume (returning from system settings) and on the explicit re-check button.
    val resumed = rememberOnResume { PlatformHealth.read(context, vm.engine) }
    val fresh = remember(recheck, resumed) { PlatformHealth.read(context, vm.engine) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { recheck++ }
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.pg_title), onBack = nav::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            fresh.items.filter { it.readable }.forEach { h ->
                val (desc, manual) = when (h.item) {
                    HealthItem.NOTIFICATIONS -> R.string.pg_notifications_desc to R.string.pg_manual_notifications
                    HealthItem.EXACT_ALARM -> R.string.pg_exact_desc to R.string.pg_manual_exact
                    HealthItem.FULL_SCREEN -> R.string.pg_full_desc to R.string.pg_manual_full
                    else -> R.string.pg_battery_desc to R.string.pg_manual_battery
                }
                YoyoCard(emphasis = if (h.ok == true) CardEmphasis.HIGHLIGHT else CardEmphasis.NORMAL) {
                    YoyoListRow(healthLabel(h.item), subtitle = stringResource(desc), trailing = { if (h.ok == true) YoyoBadge(stringResource(R.string.pg_done), BadgeTone.PRIMARY) })
                    if (h.ok != true) {
                        Text(stringResource(R.string.pg_manual, stringResource(manual)), Modifier.padding(horizontal = YoyoTheme.spacing.l), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                        YoyoChipFlow(Modifier.padding(YoyoTheme.spacing.l)) {
                            YoyoButton(stringResource(R.string.pg_open), {
                                when (h.item) {
                                    HealthItem.NOTIFICATIONS ->
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else SystemSettings.notifications(context)
                                    HealthItem.EXACT_ALARM -> SystemSettings.exactAlarm(context)
                                    HealthItem.FULL_SCREEN -> SystemSettings.fullScreen(context)
                                    HealthItem.BATTERY -> SystemSettings.battery(context)
                                    HealthItem.AUTOSTART -> SystemSettings.oem(context)
                                }
                            })
                            YoyoButton(stringResource(R.string.pg_recheck), { recheck++ }, variant = ButtonVariant.TEXT)
                        }
                    }
                }
            }
            YoyoCard { YoyoListRow(stringResource(R.string.set_oem), onClick = { nav.open(Routes.OEM_GUIDE) }) }
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
}

/** Vendor background / autostart guide (page 20, R23.8): steps per vendor and one jump; no auto loop. */
@Composable
fun OemGuideScreen() {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val oem = remember { Oem.current() }
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.oem_title), onBack = nav::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            Text(stringResource(R.string.oem_current, "${Build.MANUFACTURER} ${Build.MODEL}"), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
            YoyoCard {
                Text(
                    stringResource(
                        when (oem) {
                            Oem.XIAOMI -> R.string.oem_xiaomi
                            Oem.HUAWEI, Oem.HONOR -> R.string.oem_huawei
                            Oem.OPPO -> R.string.oem_oppo
                            Oem.VIVO -> R.string.oem_vivo
                            Oem.ONEPLUS -> R.string.oem_oneplus
                            Oem.OTHER -> R.string.oem_other
                        },
                    ),
                    Modifier.padding(YoyoTheme.spacing.l), style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary,
                )
            }
            YoyoButton(stringResource(R.string.oem_open), { SystemSettings.oem(context, oem) })
            Text(stringResource(R.string.oem_recheck), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
        }
    }
}

/** Errors & recovery (page 25): never clears data by itself; points to backup first. */
@Composable
fun RecoveryScreen(vm: SettingsViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val save by vm.saveState.collectAsStateWithLifecycle()
    val health = rememberOnResume { PlatformHealth.read(context, vm.engine) }
    var dbOk by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { dbOk = vm.integrityOk() }
    val lost = health.items.filter { it.readable && it.ok != true && it.item != HealthItem.BATTERY }
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.rc_title), onBack = nav::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            YoyoCard(emphasis = if (dbOk == false) CardEmphasis.DANGER else CardEmphasis.NORMAL) {
                YoyoListRow(
                    stringResource(when (dbOk) { null -> R.string.rc_checking; true -> R.string.rc_db_ok; false -> R.string.rc_db_bad }),
                    trailing = if (dbOk == false) ({ YoyoButton(stringResource(R.string.rc_backup_first), { nav.open(Routes.BACKUP) }, variant = ButtonVariant.TEXT) }) else null,
                )
            }
            if (save == SaveState.SAVE_FAILED) {
                YoyoCard(emphasis = CardEmphasis.DANGER) { YoyoListRow(stringResource(R.string.rc_save_failed), trailing = { YoyoButton(stringResource(R.string.rc_retry_save), vm::retrySave, variant = ButtonVariant.TEXT) }) }
            }
            if (lost.isNotEmpty()) {
                val names = lost.map { healthLabel(it.item) }.joinToString("、")
                YoyoCard(emphasis = CardEmphasis.WARNING) { YoyoListRow(stringResource(R.string.rc_permission_lost, names), trailing = { YoyoButton(stringResource(R.string.rc_fix), { nav.open(Routes.PERMISSIONS) }, variant = ButtonVariant.TEXT) }) }
            }
            if (dbOk == true && save != SaveState.SAVE_FAILED && lost.isEmpty()) YoyoCard(emphasis = CardEmphasis.HIGHLIGHT) { YoyoListRow(stringResource(R.string.rc_none)) }
            YoyoCard { YoyoListRow(stringResource(R.string.rc_import_failed), muted = true) }
        }
    }
}
