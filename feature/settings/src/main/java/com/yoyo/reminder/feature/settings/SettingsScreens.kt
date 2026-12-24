package com.yoyo.reminder.feature.settings

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Celebration
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.outlined.ViewList
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoyo.reminder.core.data.platform.HealthItem
import com.yoyo.reminder.core.data.platform.PlatformHealth
import com.yoyo.reminder.core.data.platform.SystemSettings
import com.yoyo.reminder.core.data.prefs.AppLanguage
import com.yoyo.reminder.core.data.prefs.RegionMode
import com.yoyo.reminder.core.data.prefs.ThemePref
import com.yoyo.reminder.core.data.prefs.WeekStartPref
import com.yoyo.reminder.core.data.prefs.WidgetDensity
import com.yoyo.reminder.core.domain.reminder.SnoozePolicy
import com.yoyo.reminder.core.ui.component.LocalBottomBarInset
import com.yoyo.reminder.core.ui.component.BadgeTone
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.CardEmphasis
import com.yoyo.reminder.core.ui.component.YoyoBadge
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoRowStack
import com.yoyo.reminder.core.ui.component.YoyoGlassRow
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoEntryRow
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoNavRow
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoSegmented
import com.yoyo.reminder.core.ui.component.YoyoSheet
import com.yoyo.reminder.core.ui.component.YoyoSwitchRow
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.component.rememberOnResume
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.LocalChinaFeatures
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.text.isSystem24Hour
import com.yoyo.reminder.core.ui.glass.GlassSwitch
import com.yoyo.reminder.core.ui.theme.LocalThemeTransition
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import java.time.LocalTime

@Composable
fun healthLabel(item: HealthItem): String = stringResource(
    when (item) {
        HealthItem.NOTIFICATIONS -> R.string.health_notifications
        HealthItem.EXACT_ALARM -> R.string.health_exact
        HealthItem.FULL_SCREEN -> R.string.health_full_screen
        HealthItem.BATTERY -> R.string.health_battery
        HealthItem.AUTOSTART -> R.string.health_autostart
    },
)

/** Settings overview (page 17) with the five-item health check (R3.5). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SettingsViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val p by vm.prefsFlow.collectAsStateWithLifecycle()
    val text = dateText()
    val health = rememberOnResume { PlatformHealth.read(context, vm.engine) }
    var pickAnchor by remember { mutableStateOf(false) }
    val bad = health.items.filter { it.readable && it.ok != true }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l).padding(bottom = LocalBottomBarInset.current)) {
        Spacer(Modifier.height(YoyoTheme.spacing.s))
        // Signed in: who, 退出登录, 注销账号. In 本地基础模式 there is no account and the guest note stays.
        if (p.localBasicMode) {
            YoyoGlassRow { YoyoListRow(stringResource(R.string.set_guest), subtitle = stringResource(R.string.set_guest_desc), onClick = { vm.acceptPrivacy() }) }
        } else {
            AccountSection()
        }
        YoyoSectionHeader(stringResource(R.string.set_health))
        // W9-01b: every row its own capsule glass; the group's emphasis tints each row.
        YoyoRowStack(emphasis = if (bad.isEmpty()) CardEmphasis.HIGHLIGHT else CardEmphasis.NORMAL) {
            YoyoGlassRow {
                YoyoListRow(if (bad.isEmpty()) stringResource(R.string.set_health_ok) else stringResource(R.string.set_health_issues, bad.size))
            }
            health.items.forEach { h ->
                YoyoGlassRow { YoyoListRow(
                    healthLabel(h.item),
                    trailing = {
                        when {
                            !h.readable -> YoyoButton(stringResource(R.string.health_manual), { nav.open(Routes.OEM_GUIDE) }, variant = ButtonVariant.TEXT)
                            h.ok == true -> YoyoBadge(stringResource(R.string.health_ok), BadgeTone.PRIMARY)
                            else -> YoyoButton(stringResource(R.string.health_fix), { nav.open(Routes.PERMISSIONS) }, variant = ButtonVariant.TEXT)
                        }
                    },
                ) }
            }
            if (health.disabledChannels.isNotEmpty()) {
                YoyoGlassRow {
                    YoyoListRow(stringResource(R.string.health_channels_off, health.disabledChannels.joinToString("、")), onClick = { SystemSettings.notifications(context) })
                }
            }
        }
        YoyoSectionHeader(stringResource(R.string.set_reminder_prefs))
        YoyoRowStack {
            YoyoGlassRow {
                YoyoListRow(stringResource(R.string.set_all_day_anchor), trailing = { YoyoButton(text.time(vm.today.atTime(p.allDayAnchor)), { pickAnchor = true }, variant = ButtonVariant.TEXT) })
            }
            YoyoGlassRow {
                YoyoSwitchRow(stringResource(R.string.set_lock_details), p.lockScreenDetails, { vm.setLockDetails(it) }, subtitle = stringResource(R.string.set_lock_details_desc))
            }
            YoyoGlassRow {
                YoyoSwitchRow(stringResource(R.string.set_alarm_loud), p.alarmIgnoresSilent, { vm.setAlarmLoud(it) }, subtitle = stringResource(R.string.set_alarm_loud_desc))
            }
            YoyoGlassRow { YoyoNavRow(stringResource(R.string.set_snooze), icon = Icons.Outlined.Snooze) { nav.open(Routes.SNOOZE_INFO) } }
        }
        YoyoSectionHeader(stringResource(R.string.set_section_features))
        YoyoRowStack {
            YoyoGlassRow {
                YoyoNavRow(stringResource(R.string.set_holidays), icon = Icons.Outlined.Celebration) { nav.open(Routes.HOLIDAYS) }
            }
            YoyoGlassRow { YoyoNavRow(stringResource(R.string.set_lists), icon = Icons.Outlined.ViewList) { nav.open(Routes.LISTS) } }
            YoyoGlassRow { YoyoNavRow(stringResource(R.string.set_batch), icon = Icons.Outlined.Checklist) { nav.open(Routes.BATCH) } }
            YoyoGlassRow { YoyoNavRow(stringResource(R.string.set_semesters), icon = Icons.Outlined.School) { nav.open(Routes.SEMESTERS) } }
            YoyoGlassRow { YoyoNavRow(stringResource(R.string.set_import), icon = Icons.Outlined.FileOpen) { nav.open(Routes.IMPORT) } }
            YoyoGlassRow {
                YoyoNavRow(stringResource(R.string.set_widget), icon = Icons.Outlined.Widgets) { nav.open(Routes.WIDGET_CONFIG) }
            }
            YoyoGlassRow {
                YoyoNavRow(stringResource(R.string.set_appearance), icon = Icons.Outlined.Palette) { nav.open(Routes.APPEARANCE) }
            }
        }
        YoyoSectionHeader(stringResource(R.string.set_section_data))
        YoyoRowStack {
            YoyoGlassRow { YoyoNavRow(stringResource(R.string.set_backup), icon = Icons.Outlined.Backup) { nav.open(Routes.BACKUP) } }
        }
        YoyoSectionHeader(stringResource(R.string.set_section_help))
        YoyoRowStack {
            YoyoGlassRow {
                YoyoNavRow(stringResource(R.string.set_selfcheck), icon = Icons.Outlined.Insights) { nav.open(Routes.SELF_CHECK) }
            }
            YoyoGlassRow {
                YoyoNavRow(stringResource(R.string.set_permissions), icon = Icons.Outlined.Security) { nav.open(Routes.PERMISSIONS) }
            }
            YoyoGlassRow { YoyoNavRow(stringResource(R.string.set_oem), icon = Icons.Outlined.BatteryAlert) { nav.open(Routes.OEM_GUIDE) } }
            YoyoGlassRow { YoyoNavRow(stringResource(R.string.set_recovery), icon = Icons.Outlined.Build) { nav.open(Routes.RECOVERY) } }
            YoyoGlassRow {
                YoyoNavRow(stringResource(R.string.set_feedback), icon = Icons.Outlined.BugReport) { nav.open(Routes.FEEDBACK) }
            }
            YoyoGlassRow { YoyoNavRow(stringResource(R.string.set_about), icon = Icons.Outlined.Info) { nav.open(Routes.ABOUT) } }
        }
        Spacer(Modifier.height(YoyoTheme.spacing.xxl * 3))
    }
    if (pickAnchor) {
        val state = rememberTimePickerState(p.allDayAnchor.hour, p.allDayAnchor.minute, is24Hour = isSystem24Hour())
        YoyoSheet(onDismiss = { pickAnchor = false }) {
            TimePicker(state)
            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), { vm.setAllDayAnchor(LocalTime.of(state.hour, state.minute)); pickAnchor = false }, Modifier.fillMaxWidth())
        }
    }
}

/** Snooze settings (page 22): default length and the escalation rules (C22). */
@Composable
fun SnoozeScreen(vm: SettingsViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val p by vm.prefsFlow.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.sn_title), onBack = nav::back)
        Column(Modifier.padding(horizontal = YoyoTheme.spacing.l)) {
            YoyoSectionHeader(stringResource(R.string.sn_default))
            YoyoChipFlow {
                SnoozePolicy.allowedMinutes.sorted().forEach { m -> YoyoChip(stringResource(R.string.sn_minutes, m.toInt()), p.defaultSnoozeMinutes == m, { vm.setSnooze(m) }) }
            }
            YoyoSectionHeader(stringResource(R.string.sn_rules))
            YoyoCard {
                listOf(R.string.sn_rule_1, R.string.sn_rule_2, R.string.sn_rule_3).forEach { YoyoListRow(stringResource(it)) }
            }
        }
    }
}

/** Appearance (page 26): theme and reduced motion; the reskin lives behind the tokens (PRD 23). */
@Composable
fun AppearanceScreen(vm: SettingsViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val p by vm.prefsFlow.collectAsStateWithLifecycle()
    val currentLang = AppLanguage.of(p.languageTag)
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.ap_title), onBack = nav::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l)) {
            YoyoSectionHeader(stringResource(R.string.set_language))
            YoyoChipFlow {
                AppLanguage.entries.forEach { lang ->
                    val label = if (lang == AppLanguage.SYSTEM) stringResource(R.string.ap_system) else lang.nativeLabel
                    YoyoChip(label, currentLang == lang, { vm.setLanguage(context, lang) })
                }
            }
            YoyoSectionHeader(stringResource(R.string.ap_week_start))
            YoyoSegmented(
                listOf(
                    WeekStartPref.SYSTEM to stringResource(R.string.ap_system),
                    WeekStartPref.MONDAY to stringResource(R.string.ap_week_monday),
                    WeekStartPref.SUNDAY to stringResource(R.string.ap_week_sunday),
                ),
                p.weekStart,
                { vm.setWeekStart(it) },
            )
            YoyoSectionHeader(stringResource(R.string.ap_china_mode))
            YoyoSegmented(
                listOf(
                    RegionMode.AUTO to stringResource(R.string.ap_mode_auto),
                    RegionMode.ON to stringResource(R.string.ap_mode_on),
                    RegionMode.OFF to stringResource(R.string.ap_mode_off),
                ),
                p.chinaMode,
                { vm.setChinaMode(it) },
            )
            Text(stringResource(R.string.ap_china_desc), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary, modifier = Modifier.padding(top = YoyoTheme.spacing.xs))
            YoyoSectionHeader(stringResource(R.string.ap_theme))
            // W9-01e: the same cross-fade as the top-bar capsule.
            val transition = LocalThemeTransition.current
            YoyoSegmented(
                listOf(
                    ThemePref.SYSTEM to stringResource(R.string.ap_system),
                    ThemePref.LIGHT to stringResource(R.string.ap_light),
                    ThemePref.DARK to stringResource(R.string.ap_dark),
                ),
                p.theme,
                { t ->
                    val apply = {
                        vm.setTheme(t)
                        Unit
                    }
                    transition?.switch(apply) ?: apply()
                },
            )
            Spacer(Modifier.height(YoyoTheme.spacing.m))
            YoyoCard { YoyoSwitchRow(stringResource(R.string.ap_motion), p.reduceMotion, { vm.setReduceMotion(it) }, subtitle = stringResource(R.string.ap_motion_desc)) }
            Spacer(Modifier.height(YoyoTheme.spacing.m))
            YoyoCard { YoyoSwitchRow(stringResource(R.string.ap_glass), GlassSwitch.localEnabled, { GlassSwitch.localEnabled = it }, subtitle = stringResource(R.string.ap_glass_desc)) }
            YoyoSectionHeader(stringResource(R.string.ap_preview))
            YoyoCard { YoyoEntryRow(stringResource(R.string.ap_preview_title), stringResource(R.string.ap_preview_sub), "18:00", YoyoTheme.colors.primary, onToggle = {}) }
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
}

private const val BEIAN_URL = "https://beian.miit.gov.cn"

/** About & privacy (page 27): everything is bundled, nothing is loaded from the network (29.3). */
@Composable
fun AboutScreen(vm: SettingsViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    var confirmWithdraw by remember { mutableStateOf(false) }
    val info = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull() }
    val version = info?.versionName ?: "?"
    val code = info?.longVersionCode?.toInt() ?: 0
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.ab_title), onBack = nav::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l)) {
            YoyoCard {
                YoyoListRow(stringResource(R.string.ab_version, version, code), trailing = {
                    YoyoButton(stringResource(if (copied) R.string.ab_copied else R.string.ab_copy), {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("version", "$version ($code)"))
                        copied = true
                    }, variant = ButtonVariant.TEXT)
                })
                if (LocalChinaFeatures.current) {
                    YoyoDivider()
                    YoyoNavRow(
                        stringResource(R.string.ab_beian),
                        subtitle = stringResource(R.string.ab_beian_desc),
                        icon = Icons.Outlined.Info,
                    ) {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BEIAN_URL)))
                        }
                    }
                }
            }
            YoyoSectionHeader(stringResource(R.string.ab_privacy))
            YoyoCard { Text(stringResource(R.string.privacy_policy_text), Modifier.padding(YoyoTheme.spacing.l), style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary) }
            // 工信部要求 App 内可查的两张清单（个人信息收集 / 第三方共享）。
            YoyoSectionHeader(stringResource(R.string.ab_collect))
            YoyoCard { Text(stringResource(R.string.ab_collect_text), Modifier.padding(YoyoTheme.spacing.l), style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary) }
            YoyoSectionHeader(stringResource(R.string.ab_share))
            YoyoCard { Text(stringResource(R.string.ab_share_text), Modifier.padding(YoyoTheme.spacing.l), style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary) }
            YoyoSectionHeader(stringResource(R.string.ab_sdk))
            YoyoCard { YoyoListRow(stringResource(R.string.ab_sdk_none)) }
            // 个人信息保护法要求可撤回同意：撤回后回到首启隐私页，本机数据保留。
            YoyoCard {
                YoyoNavRow(stringResource(R.string.ab_withdraw), subtitle = stringResource(R.string.ab_withdraw_desc),
                    icon = Icons.Outlined.Security) { confirmWithdraw = true }
            }
            YoyoSectionHeader(stringResource(R.string.ab_licenses))
            YoyoCard { YoyoListRow(stringResource(R.string.ab_licenses_text)) }
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
    if (confirmWithdraw) {
        YoyoDialog(
            title = stringResource(R.string.ab_withdraw_title),
            onDismiss = { confirmWithdraw = false },
            confirmText = stringResource(R.string.ab_withdraw_confirm),
            onConfirm = {
                confirmWithdraw = false
                vm.withdrawPrivacy()
            },
            dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
            danger = true,
        ) {
            Text(stringResource(R.string.ab_withdraw_body), style = YoyoTheme.type.body, color = YoyoTheme.colors.textSecondary)
        }
    }
}

/** Widget configuration (page 28): which list and how dense. */
@Composable
fun WidgetConfigScreen(vm: SettingsViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val p by vm.prefsFlow.collectAsStateWithLifecycle()
    val d by vm.data.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.wg_title), onBack = nav::back)
        Column(Modifier.padding(horizontal = YoyoTheme.spacing.l)) {
            YoyoSectionHeader(stringResource(R.string.wg_list))
            YoyoChipFlow {
                YoyoChip(stringResource(R.string.wg_all), p.widgetListId == null, { vm.setWidget(null, p.widgetDensity) })
                d?.visibleLists?.forEach { l -> YoyoChip(l.name, p.widgetListId == l.id, { vm.setWidget(l.id, p.widgetDensity) }, dot = Color(l.color)) }
            }
            YoyoSectionHeader(stringResource(R.string.wg_density))
            YoyoSegmented(listOf(WidgetDensity.COMFORTABLE to stringResource(R.string.wg_comfortable), WidgetDensity.COMPACT to stringResource(R.string.wg_compact)), p.widgetDensity, { vm.setWidget(p.widgetListId, it) })
            Text(stringResource(R.string.wg_hint), Modifier.padding(top = YoyoTheme.spacing.l), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
        }
    }
}

/** Startup privacy agreement (page 1): full screen, no back; agree, local-only, or exit (R22, R23.1). */
@Composable
fun PrivacyScreen(onAccepted: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    androidx.activity.compose.BackHandler { (context as? Activity)?.finish() }
    Column(Modifier.fillMaxSize().padding(YoyoTheme.spacing.l)) {
        Text(stringResource(R.string.pv_title), style = YoyoTheme.type.title, color = YoyoTheme.colors.textPrimary, modifier = Modifier.padding(top = YoyoTheme.spacing.xl))
        Text(stringResource(R.string.pv_body), style = YoyoTheme.type.body, color = YoyoTheme.colors.textSecondary, modifier = Modifier.padding(vertical = YoyoTheme.spacing.m))
        YoyoCard(Modifier.weight(1f)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(YoyoTheme.spacing.l)) {
                Text(stringResource(R.string.privacy_policy_text), style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary)
                Spacer(Modifier.height(YoyoTheme.spacing.m))
                Text(stringResource(R.string.ab_sdk_none), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
            }
        }
        Spacer(Modifier.height(YoyoTheme.spacing.m))
        YoyoButton(stringResource(R.string.pv_agree), { vm.acceptPrivacy(); onAccepted() }, Modifier.fillMaxWidth())
        YoyoButton(stringResource(R.string.pv_local), { vm.localBasicMode(); onAccepted() }, Modifier.fillMaxWidth(), variant = ButtonVariant.OUTLINED)
        YoyoButton(stringResource(R.string.pv_exit), { (context as? Activity)?.finish() }, Modifier.fillMaxWidth(), variant = ButtonVariant.TEXT)
    }
}
