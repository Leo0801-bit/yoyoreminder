package com.yoyo.reminder.feature.holiday

import com.yoyo.reminder.core.ui.nav.yoyoComposable
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Celebration
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraphBuilder
import com.yoyo.reminder.core.data.actions.HolidayActions
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.data.platform.PlatformHealth
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.compliance.PermissionPlanner
import com.yoyo.reminder.core.domain.compliance.PermissionTrigger
import com.yoyo.reminder.core.domain.holiday.CategorySetting
import com.yoyo.reminder.core.domain.holiday.HolidayOccurrence
import com.yoyo.reminder.core.domain.holiday.HolidayReminderPlanner
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.HolidayCategory
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.ui.component.BadgeTone
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.YoyoBadge
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoRowStack
import com.yoyo.reminder.core.ui.component.YoyoGlassRow
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoNavRow
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoSegmented
import com.yoyo.reminder.core.ui.component.YoyoSheet
import com.yoyo.reminder.core.ui.component.YoyoSkeletonList
import com.yoyo.reminder.core.ui.component.YoyoSwitchRow
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.text.isSystem24Hour
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import javax.inject.Inject

data class HolidayUiState(
    val data: AppData? = null,
    val upcoming: List<HolidayOccurrence> = emptyList(),
    val byCategory: Map<HolidayCategory, List<HolidayOccurrence>> = emptyMap(),
    val today: LocalDate = LocalDate.MIN,
    val version: String = "",
    val years: List<Int> = emptyList(),
    val missingYears: List<Int> = emptyList(),
    val preview: List<ReminderInstance> = emptyList(),
    val zone: java.time.ZoneId = java.time.ZoneOffset.UTC,
    val solarTermsAvailable: Boolean = false,
)

@HiltViewModel
class HolidayViewModel @Inject constructor(
    handle: SavedStateHandle,
    private val repo: Repository,
    private val agenda: Agenda,
    private val actions: HolidayActions,
) : ViewModel() {
    val category: HolidayCategory? = handle.get<String>("category")?.let { runCatching { HolidayCategory.valueOf(it) }.getOrNull() }

    val state: StateFlow<HolidayUiState> = repo.data.map { d ->
        val zone = repo.time.zone()
        val now = repo.time.now()
        val today = now.atZone(zone).toLocalDate()
        val items = (agenda.holidaysOf(today.year) + agenda.holidaysOf(today.year + 1)).filter { !it.dateLocal.isBefore(today) }
        val preview = if (d == null || category == null) emptyList() else
            HolidayReminderPlanner.plan(items.filter { it.category == category }, d.namespace, d.holidaySettings, d.mutedHolidayKeys, now, zone, true, android.os.Build.VERSION.SDK_INT)
                .take(PREVIEW)
        HolidayUiState(
            data = d,
            upcoming = items.filter { it.category != HolidayCategory.WORKDAY_SHIFT }.distinctBy { it.key + it.dateLocal }.take(UPCOMING),
            byCategory = items.groupBy { it.category },
            today = today,
            version = agenda.holidays.version,
            years = agenda.holidays.years.keys.sorted(),
            missingYears = agenda.workdays.missingYears(today.year..today.year + 1),
            preview = preview,
            zone = zone,
            solarTermsAvailable = agenda.solarTermsAvailable(today.year) && agenda.solarTermsAvailable(today.year + 1),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), HolidayUiState())

    fun setEnabled(c: HolidayCategory, on: Boolean) = actions.setEnabled(c, on)
    fun oneClick() = actions.oneClickEnable()
    fun setMuted(key: String, muted: Boolean) = actions.setMuted(key, muted)
    fun update(s: CategorySetting) = actions.setCategory(s)

    companion object {
        private const val UPCOMING = 8
        private const val PREVIEW = 6
        private const val STOP_MS = 5_000L
    }
}

@Composable
fun categoryLabel(c: HolidayCategory): String = stringResource(
    when (c) {
        HolidayCategory.LEGAL -> R.string.cat_legal
        HolidayCategory.WORKDAY_SHIFT -> R.string.cat_shift
        HolidayCategory.TRADITIONAL -> R.string.cat_traditional
        HolidayCategory.SOLAR -> R.string.cat_solar
        HolidayCategory.SOLAR_TERM -> R.string.cat_term
    },
)

/** Notification permission is asked when holiday reminders are switched on (PRD 10.1). */
@Composable
private fun rememberHolidayPermission(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        val prompts = PermissionPlanner.promptsFor(PermissionTrigger.ENABLE_HOLIDAYS, Build.VERSION.SDK_INT, PlatformHealth.read(context, null).granted())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && PermissionPlanner.POST_NOTIFICATIONS in prompts) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/** Holiday centre (page 7). */
@Composable
fun HolidayCenterScreen(vm: HolidayViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val text = dateText()
    val askPermission = rememberHolidayPermission()
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.hol_title), onBack = nav::back) {
            YoyoButton(stringResource(R.string.hol_one_click), { vm.oneClick(); askPermission() }, variant = ButtonVariant.TEXT)
        }
        val d = s.data
        if (d == null) {
            YoyoSkeletonList(modifier = Modifier.padding(YoyoTheme.spacing.l))
            return@Column
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l)) {
            if (d.holidaySettings.values.none { it.enabled }) {
                YoyoCard {
                    YoyoEmptyState(stringResource(R.string.hol_none_enabled), icon = Icons.Outlined.Celebration) {
                        YoyoButton(stringResource(R.string.hol_one_click), { vm.oneClick(); askPermission() })
                    }
                }
            }
            Spacer(Modifier.height(YoyoTheme.spacing.m))
            YoyoCard {
                HolidayCategory.entries.forEachIndexed { i, c ->
                    if (i > 0) YoyoDivider()
                    val setting = d.holidaySettings[c]
                    val available = c != HolidayCategory.SOLAR_TERM || s.solarTermsAvailable
                    YoyoNavRow(
                        categoryLabel(c),
                        subtitle = when {
                            !available -> stringResource(R.string.cat_term_unavailable)
                            setting == null -> null
                            else -> stringResource(R.string.cat_summary, setting.leadDays.sortedDescending().joinToString("/"), text.time(s.today.atTime(setting.fireTimeLocal)))
                        },
                        status = { Switch(checked = setting?.enabled == true && available, enabled = available, onCheckedChange = { on -> vm.setEnabled(c, on); if (on) askPermission() }) },
                        onClick = { nav.open(Routes.holidaySettings(c.name)) },
                    )
                }
            }
            YoyoSectionHeader(stringResource(R.string.hol_upcoming))
            YoyoCard {
                s.upcoming.forEachIndexed { i, h ->
                    if (i > 0) YoyoDivider()
                    val muted = h.key in d.mutedHolidayKeys
                    val days = ChronoUnit.DAYS.between(s.today, h.dateLocal)
                    YoyoListRow(
                        h.name, subtitle = "${text.mdw(h.dateLocal)} · ${categoryLabel(h.category)}", muted = muted,
                        trailing = {
                            if (muted) YoyoBadge(stringResource(R.string.hol_muted))
                            else YoyoBadge(if (days == 0L) stringResource(R.string.hol_today) else stringResource(R.string.hol_days_left, days.toInt()), BadgeTone.HOLIDAY)
                        },
                        onClick = { vm.setMuted(h.key, !muted) },
                    )
                }
            }
            YoyoSectionHeader(stringResource(R.string.hol_data))
            YoyoCard {
                YoyoListRow(stringResource(R.string.hol_data_version, s.version, s.years.joinToString("、")), subtitle = stringResource(R.string.hol_data_builtin))
                if (s.missingYears.isNotEmpty()) YoyoListRow(stringResource(R.string.hol_data_missing, s.missingYears.joinToString("、")), muted = true)
            }
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
}

/** Per-category settings (page 8): lead days, time, alert mode, and on/off of every single item (单条编辑). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HolidaySettingsScreen(vm: HolidayViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val text = dateText()
    val askPermission = rememberHolidayPermission()
    var pickTime by remember { mutableStateOf(false) }
    val c = vm.category
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(c?.let { categoryLabel(it) } ?: stringResource(R.string.hol_title), onBack = nav::back)
        val d = s.data
        val setting = c?.let { d?.holidaySettings?.get(it) }
        if (d == null || c == null || setting == null) {
            YoyoSkeletonList(modifier = Modifier.padding(YoyoTheme.spacing.l))
            return@Column
        }
        if (c == HolidayCategory.SOLAR_TERM && !s.solarTermsAvailable) {
            YoyoEmptyState(stringResource(R.string.cat_term_unavailable)) { YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_back), nav::back, variant = ButtonVariant.OUTLINED) }
            return@Column
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l)) {
            YoyoCard { YoyoSwitchRow(stringResource(R.string.hs_enabled), setting.enabled, { on -> vm.update(setting.copy(enabled = on)); if (on) askPermission() }) }
            YoyoSectionHeader(stringResource(R.string.hs_lead))
            YoyoChipFlow {
                LEAD_CHOICES.forEach { n ->
                    val on = n in setting.leadDays
                    YoyoChip(
                        if (n == 0) stringResource(R.string.hs_lead_same_day) else stringResource(R.string.hs_lead_day, n), on,
                        { val next = if (on) setting.leadDays - n else (setting.leadDays + n).sorted(); if (next.isNotEmpty()) vm.update(setting.copy(leadDays = next)) },
                    )
                }
            }
            YoyoSectionHeader(stringResource(R.string.hs_time))
            YoyoButton(text.time(s.today.atTime(setting.fireTimeLocal)), { pickTime = true }, variant = ButtonVariant.OUTLINED, icon = Icons.Outlined.AccessTime)
            YoyoSectionHeader(stringResource(R.string.hs_mode))
            YoyoSegmented(
                listOf(AlertMode.ALARM to stringResource(R.string.mode_alarm), AlertMode.RING to stringResource(R.string.mode_ring), AlertMode.SILENT to stringResource(R.string.mode_silent)),
                setting.alertMode, { m -> vm.update(setting.copy(alertMode = m)) },
            )
            YoyoSectionHeader(stringResource(R.string.hs_preview))
            // W9-01b: every row its own capsule glass, 8 dp apart.
            YoyoRowStack {
                if (s.preview.isEmpty()) YoyoGlassRow { YoyoListRow(stringResource(R.string.hs_preview_none), muted = true) }
                s.preview.forEach { p ->
                    val at = p.scheduledAt.atZone(s.zone).toLocalDateTime()
                    YoyoGlassRow {
                        YoyoListRow(stringResource(R.string.hs_preview_line, text.mdw(at.toLocalDate()), text.time(at), p.sourceId.split(':').getOrElse(1) { "" }))
                    }
                }
            }
            YoyoSectionHeader(stringResource(R.string.hs_items))
            YoyoRowStack {
                s.byCategory[c].orEmpty().distinctBy { it.key }.forEach { h ->
                    val muted = h.key in d.mutedHolidayKeys
                    YoyoGlassRow {
                        YoyoSwitchRow(h.name, !muted, { on -> vm.setMuted(h.key, !on) }, subtitle = if (muted) stringResource(R.string.hs_item_off) else text.mdw(h.dateLocal))
                    }
                }
            }
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
        if (pickTime) {
            val state = rememberTimePickerState(setting.fireTimeLocal.hour, setting.fireTimeLocal.minute, is24Hour = isSystem24Hour())
            YoyoSheet(onDismiss = { pickTime = false }) {
                TimePicker(state)
                YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), { vm.update(setting.copy(fireTimeLocal = LocalTime.of(state.hour, state.minute))); pickTime = false }, Modifier.fillMaxWidth())
            }
        }
    }
}

private val LEAD_CHOICES = listOf(0, 1, 2, 3, 7, 14, 30)

fun NavGraphBuilder.holidayGraph() {
    yoyoComposable(Routes.HOLIDAYS) { HolidayCenterScreen() }
    yoyoComposable(Routes.HOLIDAY_SETTINGS) { HolidaySettingsScreen() }
}
