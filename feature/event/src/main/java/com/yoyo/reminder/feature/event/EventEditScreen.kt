package com.yoyo.reminder.feature.event

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoyo.reminder.core.data.actions.EditScope
import com.yoyo.reminder.core.data.lunar.IcuLunarCalendar
import com.yoyo.reminder.core.data.lunar.LunarText
import com.yoyo.reminder.core.data.platform.PlatformHealth
import com.yoyo.reminder.core.data.platform.SystemSettings
import com.yoyo.reminder.core.domain.compliance.PermissionPlanner
import com.yoyo.reminder.core.domain.compliance.PermissionTrigger
import com.yoyo.reminder.core.domain.reminder.MAX_REMINDERS_PER_EVENT
import com.yoyo.reminder.core.domain.validation.LimitedField
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.LeapPolicy
import com.yoyo.reminder.core.ui.component.ButtonEmphasis
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.LocalAppScope
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoSegmented
import com.yoyo.reminder.core.ui.component.YoyoSheet
import com.yoyo.reminder.core.ui.component.YoyoSkeletonList
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.component.undoBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.text.LocalChinaFeatures
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.text.isSystem24Hour
import com.yoyo.reminder.core.ui.theme.ColorToken
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

private val PRESET_OFFSETS = listOf(0L, 5L, 10L, 15L, 30L, 60L, 60L * 24)

/** Full event editor (page 5). */
@Composable
fun EventEditScreen(vm: EventEditViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val appScope = LocalAppScope.current
    var askScope by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val msgSaved = stringResource(R.string.ev_saved, "%s")
    val msgCreated = stringResource(R.string.ev_created, "%s")
    val msgDeleted = stringResource(R.string.ev_deleted, "%s")
    val msgFailed = stringResource(R.string.ev_save_failed)
    val msgExpired = stringResource(R.string.ev_undo_expired)
    val msgExact = stringResource(R.string.ev_exact_needed)
    val undoLabel = stringResource(com.yoyo.reminder.core.ui.R.string.ui_undo)
    val grantLabel = stringResource(R.string.ev_grant)

    LaunchedEffect(Unit) {
        vm.events.collect { e ->
            when (e) {
                is EditEvent.Saved -> {
                    // Permissions are asked in context, when the first timed reminder is saved (PRD 10.1).
                    val health = PlatformHealth.read(context, null)
                    val prompts = PermissionPlanner.promptsFor(PermissionTrigger.SAVE_TIMED_REMINDER, Build.VERSION.SDK_INT, health.granted())
                    if (e.asksNotifications && PermissionPlanner.POST_NOTIFICATIONS in prompts && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    nav.back()
                    appScope.launch {
                        if (e.needsExactAlarm && !health.exactAlarm) {
                            if (snackbar.showSnackbar(msgExact, actionLabel = grantLabel) == androidx.compose.material3.SnackbarResult.ActionPerformed) SystemSettings.exactAlarm(context)
                        } else if (snackbar.undoBar((if (e.isNew) msgCreated else msgSaved).replace("%s", e.title), undoLabel) && !vm.undo(e.undo)) {
                            snackbar.showSnackbar(msgExpired)
                        }
                    }
                }
                EditEvent.SaveFailed -> snackbar.showSnackbar(msgFailed)
                is EditEvent.Deleted -> {
                    nav.back()
                    appScope.launch { if (snackbar.undoBar(msgDeleted.replace("%s", e.title), undoLabel) && !vm.undo(e.undo)) snackbar.showSnackbar(msgExpired) }
                }
            }
        }
    }

    fun back() {
        if (vm.isDirty) confirmLeave = true else { vm.leave(); nav.back() }
    }
    BackHandler(onBack = ::back)

    Column(Modifier.fillMaxSize().imePadding()) {
        YoyoTopBar(stringResource(if (s.isNew) R.string.ev_new else R.string.ev_edit), onBack = ::back) {
            YoyoButton(stringResource(R.string.ev_save), { if (s.asksScope) askScope = true else vm.save() }, enabled = s.canSave, loading = s.saving, modifier = Modifier.padding(end = YoyoTheme.spacing.s))
        }
        val f = s.form
        if (s.loading || f == null) {
            YoyoSkeletonList(modifier = Modifier.padding(YoyoTheme.spacing.l))
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l)) {
            if (s.draftRestored) Text(stringResource(R.string.ev_draft_restored), style = YoyoTheme.type.caption, color = YoyoTheme.colors.primary)
            val tc = s.titleCheck
            YoyoTextField(
                f.title, { v -> vm.update { it.copy(title = v) } }, stringResource(R.string.ev_title_label), isError = f.title.isNotEmpty() && !tc.ok,
                supporting = if (tc.remaining < 0) stringResource(R.string.ev_title_over, -tc.remaining) else stringResource(R.string.ev_title_count, tc.length, LimitedField.EVENT_TITLE.max),
            )
            YoyoTextField(f.note, { v -> vm.update { it.copy(note = v) } }, stringResource(R.string.ev_note_label), singleLine = false, minLines = 2, isError = !s.noteCheck.ok)

            YoyoSectionHeader(stringResource(R.string.ev_list))
            YoyoChipFlow {
                s.lists.forEach { l -> YoyoChip(l.name, f.listId == l.id, { vm.update { it.copy(listId = l.id) } }, dot = Color(l.color)) }
            }
            TagPicker(s, f, vm)
            TimeSection(f, vm)
            if (f.mode != DateMode.NONE) {
                RepeatSection(f, vm)
                ReminderSection(s, f, vm)
                YoyoSectionHeader(stringResource(R.string.ev_alert))
                YoyoSegmented(
                    listOf(AlertMode.ALARM to stringResource(R.string.ev_alert_alarm), AlertMode.RING to stringResource(R.string.ev_alert_ring), AlertMode.SILENT to stringResource(R.string.ev_alert_silent)),
                    f.alertMode, { m -> vm.update { it.copy(alertMode = m) } },
                )
                Text(
                    stringResource(when (f.alertMode) { AlertMode.ALARM -> R.string.ev_alert_alarm_desc; AlertMode.RING -> R.string.ev_alert_ring_desc; AlertMode.SILENT -> R.string.ev_alert_silent_desc }),
                    style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary, modifier = Modifier.padding(top = YoyoTheme.spacing.xs),
                )
                PreviewSection(s)
            }
            if (!s.isNew) {
                Spacer(Modifier.height(YoyoTheme.spacing.xl))
                YoyoButton(stringResource(R.string.ev_delete), { confirmDelete = true }, variant = ButtonVariant.TEXT, emphasis = ButtonEmphasis.DANGER)
            }
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }

    if (askScope) {
        YoyoDialog(stringResource(R.string.scope_title), onDismiss = { askScope = false }, confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel), onConfirm = { askScope = false }) {
            listOf(EditScope.THIS_ONLY to R.string.scope_this, EditScope.THIS_AND_FOLLOWING to R.string.scope_following, EditScope.WHOLE_SERIES to R.string.scope_all).forEach { (scope, label) ->
                YoyoButton(stringResource(label), { askScope = false; vm.save(scope) }, Modifier.fillMaxWidth(), variant = ButtonVariant.OUTLINED)
            }
        }
    }
    if (confirmLeave) {
        YoyoDialog(
            stringResource(R.string.ev_discard_title), onDismiss = { confirmLeave = false },
            confirmText = stringResource(R.string.ev_discard_leave), onConfirm = { confirmLeave = false; nav.back() },
            dismissText = stringResource(R.string.ev_discard_keep),
        ) { Text(stringResource(R.string.ev_discard_body), style = YoyoTheme.type.body) }
    }
    if (confirmDelete) {
        YoyoDialog(
            stringResource(R.string.ev_delete), onDismiss = { confirmDelete = false }, danger = true,
            confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_delete), onConfirm = { confirmDelete = false; vm.delete() },
            dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
        )
    }
}

@Composable
private fun TagPicker(s: EditUiState, f: EventForm, vm: EventEditViewModel) {
    var adding by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    YoyoSectionHeader(stringResource(R.string.ev_tags))
    YoyoChipFlow {
        s.tags.forEach { t -> YoyoChip(t.name, t.id in f.tagIds, { vm.update { it.copy(tagIds = if (t.id in it.tagIds) it.tagIds - t.id else it.tagIds + t.id) } }, dot = Color(t.color)) }
        YoyoChip(stringResource(R.string.ev_tag_new), false, { adding = true })
    }
    if (adding) {
        YoyoDialog(
            stringResource(R.string.ev_tag_new), onDismiss = { adding = false }, confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm),
            confirmEnabled = name.isNotBlank(), onConfirm = { vm.createTag(name, ColorToken.PALETTE[s.tags.size % ColorToken.PALETTE.size].toArgb()); name = ""; adding = false },
            dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
        ) { YoyoTextField(name, { name = it }, stringResource(R.string.ev_tag_name)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeSection(f: EventForm, vm: EventEditViewModel) {
    val text = dateText()
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf<String?>(null) }
    YoyoSectionHeader(stringResource(R.string.ev_time))
    YoyoSegmented(
        listOf(
            DateMode.TIMED to stringResource(R.string.ev_mode_timed), DateMode.ALL_DAY to stringResource(R.string.ev_mode_all_day),
            DateMode.DATE_ONLY to stringResource(R.string.ev_mode_date_only), DateMode.NONE to stringResource(R.string.ev_mode_none),
        ),
        f.mode, { m -> vm.update { it.copy(mode = m) } },
    )
    if (f.mode == DateMode.NONE) return
    Row(Modifier.padding(top = YoyoTheme.spacing.s), horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
        YoyoButton("${text.ymd(f.date)} ${text.weekday(f.date.dayOfWeek)}", { pickDate = true }, variant = ButtonVariant.OUTLINED, icon = Icons.Outlined.CalendarToday)
        if (f.mode == DateMode.TIMED) YoyoButton(text.time(f.date.atTime(f.time)), { pickTime = "start" }, variant = ButtonVariant.OUTLINED, icon = Icons.Outlined.AccessTime)
    }
    if (f.mode == DateMode.TIMED) {
        Row(horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            YoyoButton(f.endTime?.let { stringResource(R.string.ev_end_time, text.time(f.date.atTime(it))) } ?: stringResource(R.string.ev_no_end), { pickTime = "end" }, variant = ButtonVariant.TEXT)
            if (f.endTime != null) YoyoButton(stringResource(R.string.ev_no_end), { vm.update { it.copy(endTime = null) } }, variant = ButtonVariant.TEXT)
        }
    }
    if (LocalChinaFeatures.current) {
        val lunar = IcuLunarCalendar.fromSolar(f.date).let { LunarText.full(it.month, it.day, it.leap) }
        Text(stringResource(R.string.ev_lunar, lunar), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
    }
    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = f.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        YoyoSheet(onDismiss = { pickDate = false }) {
            DatePicker(state, showModeToggle = false)
            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), {
                state.selectedDateMillis?.let { ms -> vm.update { it.copy(date = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()) } }
                pickDate = false
            }, Modifier.fillMaxWidth())
        }
    }
    pickTime?.let { which ->
        val initial = if (which == "end") f.endTime ?: f.time.plusHours(1) else f.time
        val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = isSystem24Hour())
        YoyoSheet(onDismiss = { pickTime = null }) {
            TimePicker(state)
            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), {
                val t = LocalTime.of(state.hour, state.minute)
                vm.update { if (which == "end") it.copy(endTime = t) else it.copy(time = t) }
                pickTime = null
            }, Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RepeatSection(f: EventForm, vm: EventEditViewModel) {
    val text = dateText()
    var pickUntil by remember { mutableStateOf(false) }
    YoyoSectionHeader(stringResource(R.string.ev_repeat))
    val chinaFeatures = LocalChinaFeatures.current
    val kinds = buildList {
        add(RepeatKind.NONE to R.string.rep_none)
        add(RepeatKind.DAILY to R.string.rep_daily)
        add(RepeatKind.EVERY_N_DAYS to R.string.rep_every_n_days)
        add(RepeatKind.WORKDAYS to R.string.rep_workdays)
        add(RepeatKind.WEEKLY to R.string.rep_weekly)
        add(RepeatKind.MONTHLY_DAY to R.string.rep_monthly_day)
        add(RepeatKind.MONTHLY_LAST to R.string.rep_monthly_last)
        add(RepeatKind.LAST_WORKDAY to R.string.rep_last_workday)
        add(RepeatKind.YEARLY to R.string.rep_yearly)
        if (chinaFeatures || f.repeat == RepeatKind.LUNAR) add(RepeatKind.LUNAR to R.string.rep_lunar)
        if (f.repeat == RepeatKind.CUSTOM) add(RepeatKind.CUSTOM to R.string.rep_custom)
    }
    YoyoChipFlow { kinds.forEach { (k, label) -> YoyoChip(stringResource(label), f.repeat == k, { vm.update { it.copy(repeat = k) } }) } }
    when (f.repeat) {
        RepeatKind.EVERY_N_DAYS -> YoyoTextField(
            f.interval.toString(), { v -> v.toIntOrNull()?.let { n -> vm.update { it.copy(interval = n.coerceIn(2, EventForm.MAX_INTERVAL)) } } },
            stringResource(R.string.rep_interval), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        RepeatKind.WEEKLY -> YoyoChipFlow {
            DayOfWeek.entries.forEach { d ->
                val on = d in f.weekdays || (f.weekdays.isEmpty() && d == f.date.dayOfWeek)
                YoyoChip(text.weekdayShort(d), on, {
                    vm.update { cur ->
                        val set = cur.weekdays.ifEmpty { setOf(cur.date.dayOfWeek) }
                        cur.copy(weekdays = if (d in set && set.size > 1) set - d else set + d)
                    }
                })
            }
        }
        RepeatKind.LUNAR -> {
            val l = IcuLunarCalendar.fromSolar(f.date)
            if (l.leap) {
                Text(stringResource(R.string.rep_leap_title), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                YoyoSegmented(
                    listOf(LeapPolicy.SKIP to stringResource(R.string.rep_leap_skip), LeapPolicy.FALLBACK_TO_NORMAL to stringResource(R.string.rep_leap_fallback)),
                    f.leapPolicy, { p -> vm.update { it.copy(leapPolicy = p) } },
                )
            }
        }
        else -> Unit
    }
    val rruleBased = f.repeat in setOf(RepeatKind.DAILY, RepeatKind.EVERY_N_DAYS, RepeatKind.WEEKLY, RepeatKind.MONTHLY_DAY, RepeatKind.MONTHLY_LAST, RepeatKind.YEARLY)
    if (rruleBased) {
        Text(stringResource(R.string.rep_end), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary, modifier = Modifier.padding(top = YoyoTheme.spacing.s))
        YoyoSegmented(
            listOf(EndKind.NEVER to stringResource(R.string.rep_end_never), EndKind.COUNT to stringResource(R.string.rep_end_count), EndKind.UNTIL to stringResource(R.string.rep_end_until)),
            f.end, { e -> vm.update { it.copy(end = e) } },
        )
        when (f.end) {
            EndKind.COUNT -> YoyoTextField(
                f.count.toString(), { v -> v.toIntOrNull()?.let { n -> vm.update { it.copy(count = n.coerceIn(1, EventForm.MAX_COUNT)) } } },
                stringResource(R.string.rep_count), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            EndKind.UNTIL -> YoyoButton(stringResource(R.string.rep_until, text.ymd(f.until)), { pickUntil = true }, variant = ButtonVariant.TEXT)
            EndKind.NEVER -> Unit
        }
    }
    if (pickUntil) {
        val state = rememberDatePickerState(initialSelectedDateMillis = f.until.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        YoyoSheet(onDismiss = { pickUntil = false }) {
            DatePicker(state, showModeToggle = false)
            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), {
                state.selectedDateMillis?.let { ms -> vm.update { it.copy(until = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()) } }
                pickUntil = false
            }, Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderSection(s: EditUiState, f: EventForm, vm: EventEditViewModel) {
    val text = dateText()
    var custom by remember { mutableStateOf(false) }
    var minutes by remember { mutableStateOf("") }
    var absoluteDate by remember { mutableStateOf<LocalDate?>(null) }
    var pickAbsolute by remember { mutableStateOf(false) }
    val full = f.reminderCount >= MAX_REMINDERS_PER_EVENT
    YoyoSectionHeader(stringResource(R.string.ev_reminders, MAX_REMINDERS_PER_EVENT))
    YoyoChipFlow {
        PRESET_OFFSETS.forEach { o -> YoyoChip(text.offset(o), o in f.offsets, { vm.toggleOffset(o) }, enabled = o in f.offsets || !full) }
        f.offsets.filter { it !in PRESET_OFFSETS }.forEach { o -> YoyoChip(text.offset(o), true, { vm.toggleOffset(o) }) }
        f.absolutes.forEach { a -> YoyoChip(stringResource(R.string.ev_reminder_at, text.md(a.toLocalDate()), text.time(a)), true, { vm.removeAbsolute(a) }) }
        YoyoChip(stringResource(R.string.ev_reminder_custom), false, { custom = true }, enabled = !full)
        YoyoChip(stringResource(R.string.ev_reminder_absolute), false, { pickAbsolute = true }, enabled = !full)
    }
    if (f.mode != DateMode.TIMED) {
        Text(stringResource(R.string.ev_all_day_anchor, text.time(f.date.atTime(s.allDayAnchor))), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
    }
    if (custom) {
        YoyoDialog(
            stringResource(R.string.ev_reminder_custom), onDismiss = { custom = false }, confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm),
            confirmEnabled = minutes.toLongOrNull()?.let { it in 0..MAX_CUSTOM_MINUTES } == true,
            onConfirm = { minutes.toLongOrNull()?.let(vm::toggleOffset); minutes = ""; custom = false },
            dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
        ) { YoyoTextField(minutes, { minutes = it.filter(Char::isDigit) }, stringResource(R.string.ev_reminder_custom_minutes), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) }
    }
    if (pickAbsolute) {
        val dateState = rememberDatePickerState(initialSelectedDateMillis = f.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        YoyoSheet(onDismiss = { pickAbsolute = false; absoluteDate = null }) {
            val d = absoluteDate
            if (d == null) {
                DatePicker(dateState, showModeToggle = false)
                YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), {
                    absoluteDate = dateState.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: f.date
                }, Modifier.fillMaxWidth())
            } else {
                val timeState = rememberTimePickerState(f.time.hour, f.time.minute, is24Hour = isSystem24Hour())
                TimePicker(timeState)
                YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), {
                    vm.addAbsolute(d.atTime(timeState.hour, timeState.minute))
                    absoluteDate = null
                    pickAbsolute = false
                }, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun PreviewSection(s: EditUiState) {
    val text = dateText()
    val today = s.today
    YoyoSectionHeader(stringResource(R.string.ev_preview))
    YoyoCard {
        Column(Modifier.padding(YoyoTheme.spacing.l), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.xs)) {
            val r = s.preview
            when {
                r == null -> Text("—", color = YoyoTheme.colors.textSecondary)
                r.isFailure -> Text(stringResource(R.string.ev_preview_invalid, r.exceptionOrNull()?.message.orEmpty()), color = YoyoTheme.colors.danger, style = YoyoTheme.type.caption)
                r.getOrThrow().isEmpty() -> Text(stringResource(R.string.ev_preview_none), color = YoyoTheme.colors.textSecondary)
                else -> r.getOrThrow().forEach { t ->
                    val l = IcuLunarCalendar.fromSolar(t.toLocalDate())
                    val f = s.form
                    val timeText = if (f != null && f.mode == DateMode.TIMED) text.time(t) else stringResource(R.string.ev_mode_all_day)
                    Text("${text.relativeDay(t.toLocalDate(), today)}  $timeText  ${LunarText.full(l.month, l.day, l.leap)}", style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary)
                }
            }
            if (s.skippedLunarYears.isNotEmpty()) Text(stringResource(R.string.ev_preview_skipped, s.skippedLunarYears.joinToString("、")), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
        }
    }
}

private const val MAX_CUSTOM_MINUTES = 60L * 24 * 30
