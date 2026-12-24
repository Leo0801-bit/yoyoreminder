package com.yoyo.reminder.feature.timetable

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.CourseActions
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.timetable.WeekPatternParser
import com.yoyo.reminder.core.domain.validation.FieldLimits
import com.yoyo.reminder.core.domain.validation.LimitedField
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.ui.component.ButtonEmphasis
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoSchemePicker
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoSegmented
import com.yoyo.reminder.core.ui.component.YoyoSheet
import com.yoyo.reminder.core.ui.component.YoyoSkeletonList
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.LocalChinaFeatures
import com.yoyo.reminder.core.ui.text.LocalWeekStart
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.text.isSystem24Hour
import com.yoyo.reminder.core.ui.theme.ColorToken
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalTime
import javax.inject.Inject

enum class CourseTimeMode { BY_SECTION, BY_TIME }

data class CourseEditUiState(
    val loading: Boolean = true,
    val editingSlotId: String? = null,
    val input: CourseActions.CourseInput? = null,
    val mode: CourseTimeMode? = null,
    val weekdays: Set<DayOfWeek> = setOf(DayOfWeek.MONDAY),
    val startTime: LocalTime = LocalTime.of(DEFAULT_START_HOUR, 0),
    val endTime: LocalTime = LocalTime.of(DEFAULT_START_HOUR, DEFAULT_CLASS_MIN),
    val sectionCount: Int = 0,
    val totalWeeks: Int = CourseActions.DEFAULT_WEEKS,
    val hasSemester: Boolean = true,
)

@HiltViewModel
class CourseEditViewModel @Inject constructor(
    handle: SavedStateHandle,
    private val repo: Repository,
    private val courses: CourseActions,
) : ViewModel() {
    private val slotId = handle.get<String>("slot")?.takeIf { it.isNotBlank() }
    private val weekday = handle.get<String>("weekday")?.toIntOrNull()
    private val section = handle.get<String>("section")?.toIntOrNull()
    private val _state = MutableStateFlow(CourseEditUiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val d = repo.await()
            val sem = d.semester
            val totalWeeks = sem?.totalWeeks ?: CourseActions.DEFAULT_WEEKS
            val slot = slotId?.let { id -> d.slots.firstOrNull { it.id == id } }
            val course = slot?.let { s -> d.courses.firstOrNull { it.id == s.courseId } }
            val initDay = slot?.weekday ?: weekday?.let(DayOfWeek::of) ?: DayOfWeek.MONDAY
            val startSec = slot?.startSection ?: (section ?: 1).coerceAtLeast(1)
            val endSec = slot?.endSection ?: (startSec + 1)
            val sTime = d.semesterSections.firstOrNull { it.index == startSec }?.startLocal ?: LocalTime.of(DEFAULT_START_HOUR, 0)
            val eTime = d.semesterSections.firstOrNull { it.index == (slot?.endSection ?: startSec) }?.endLocal
                ?.takeIf { it.isAfter(sTime) }
                ?: plusMinutesClamped(sTime, DEFAULT_CLASS_MIN.toLong())
            val input = if (slot != null && course != null) {
                CourseActions.CourseInput(
                    course.name, course.teacher, slot.locationOverride ?: course.location,
                    course.color, slot.weekday, slot.startSection, slot.endSection,
                    slot.weekPattern, course.leadMinutes, course.alertMode,
                )
            } else {
                CourseActions.CourseInput(
                    "", "", "",
                    ColorToken.PALETTE[d.semesterCourses.size % ColorToken.PALETTE.size].toArgb(),
                    initDay, startSec, endSec, "1-$totalWeeks",
                )
            }
            _state.value = CourseEditUiState(
                loading = false,
                editingSlotId = slot?.id,
                input = input,
                weekdays = setOf(initDay),
                startTime = sTime,
                endTime = eTime,
                sectionCount = d.semesterSections.size,
                totalWeeks = totalWeeks,
                hasSemester = sem != null,
            )
        }
    }

    fun setMode(mode: CourseTimeMode) {
        _state.value = _state.value.copy(mode = mode)
    }

    fun update(change: (CourseActions.CourseInput) -> CourseActions.CourseInput) {
        val s = _state.value
        val i = s.input ?: return
        val n = change(i)
        val max = s.sectionCount.coerceAtLeast(1)
        _state.value = s.copy(
            input = n.copy(
                startSection = n.startSection.coerceIn(1, max),
                endSection = n.endSection.coerceIn(n.startSection.coerceIn(1, max), max),
            ),
            weekdays = if (n.weekday != i.weekday) setOf(n.weekday) else s.weekdays,
        )
    }

    fun toggleWeekday(day: DayOfWeek, multiSelect: Boolean) {
        val s = _state.value
        val i = s.input ?: return
        val nextDays = if (!multiSelect || s.editingSlotId != null) {
            setOf(day)
        } else if (day in s.weekdays && s.weekdays.size > 1) {
            s.weekdays - day
        } else {
            s.weekdays + day
        }
        _state.value = s.copy(weekdays = nextDays, input = i.copy(weekday = nextDays.first()))
    }

    fun setWeekdayPreset(days: Set<DayOfWeek>) {
        val s = _state.value
        val i = s.input ?: return
        if (days.isEmpty()) return
        _state.value = s.copy(weekdays = days, input = i.copy(weekday = days.first()))
    }

    fun setStartTime(start: LocalTime) {
        val s = _state.value
        val end = if (s.endTime.isAfter(start)) s.endTime else plusMinutesClamped(start, DEFAULT_CLASS_MIN.toLong())
        _state.value = s.copy(startTime = start, endTime = end)
    }

    fun setEndTime(end: LocalTime) {
        val s = _state.value
        val adjustedStart = if (end.isAfter(s.startTime)) s.startTime else minusMinutesClamped(end, DEFAULT_CLASS_MIN.toLong())
        _state.value = s.copy(startTime = adjustedStart, endTime = end)
    }

    private fun toTimeInput(): CourseActions.TimeCourseInput? {
        val s = _state.value
        val i = s.input ?: return null
        return CourseActions.TimeCourseInput(
            name = i.name,
            teacher = i.teacher,
            location = i.location,
            color = i.color,
            weekdays = s.weekdays,
            startTime = s.startTime,
            endTime = s.endTime,
            weeks = i.weeks,
            leadMinutes = i.leadMinutes,
            alertMode = i.alertMode,
        )
    }

    fun valid(byTime: Boolean): Boolean =
        if (byTime) toTimeInput()?.valid == true else _state.value.input?.valid == true

    fun conflicts(byTime: Boolean): List<CourseSlot> =
        if (byTime) {
            toTimeInput()?.let { courses.conflictsForTime(it, _state.value.editingSlotId) }.orEmpty()
        } else {
            _state.value.input?.let { courses.conflictsFor(it, _state.value.editingSlotId) }.orEmpty()
        }

    fun save(byTime: Boolean): Boolean =
        if (byTime) {
            toTimeInput()?.let { courses.saveByTime(it, _state.value.editingSlotId) } ?: false
        } else {
            _state.value.input?.let { courses.save(it, _state.value.editingSlotId) } ?: false
        }

    fun delete() { _state.value.editingSlotId?.let(courses::deleteSlot) }
    fun courseName(slot: CourseSlot): String = repo.data.value?.courses?.firstOrNull { it.id == slot.courseId }?.name.orEmpty()
}

/** Course editor (page 10): supports both period-based ("按节次") and exact clock-time ("按具体时间") scheduling. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseEditScreen(vm: CourseEditViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val text = dateText()
    val chinaFeatures = LocalChinaFeatures.current
    val weekStart = LocalWeekStart.current
    val is24h = isSystem24Hour()
    val activeMode = s.mode ?: if (!chinaFeatures || s.sectionCount == 0) CourseTimeMode.BY_TIME else CourseTimeMode.BY_SECTION
    val byTime = activeMode == CourseTimeMode.BY_TIME
    val orderedWeekdays = remember(weekStart) {
        if (weekStart == DayOfWeek.SUNDAY) {
            listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)
        } else {
            DayOfWeek.entries
        }
    }

    var conflicts by remember { mutableStateOf<List<CourseSlot>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pickStart by remember { mutableStateOf(false) }
    var pickEnd by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().imePadding()) {
        val i = s.input
        val nameOk = i != null && FieldLimits.check(LimitedField.COURSE_NAME, i.name).ok
        YoyoTopBar(stringResource(if (s.editingSlotId == null) R.string.ce_new else R.string.ce_edit), onBack = nav::back) {
            YoyoButton(
                stringResource(com.yoyo.reminder.core.ui.R.string.ui_save),
                {
                    val c = vm.conflicts(byTime)
                    if (c.isEmpty()) {
                        if (vm.save(byTime)) nav.back()
                    } else {
                        conflicts = c
                    }
                },
                enabled = nameOk && vm.valid(byTime) && (byTime || (s.hasSemester && s.sectionCount > 0)),
                modifier = Modifier.padding(end = YoyoTheme.spacing.s),
            )
        }
        when {
            s.loading || i == null -> YoyoSkeletonList(modifier = Modifier.padding(YoyoTheme.spacing.l))
            !byTime && !s.hasSemester -> YoyoEmptyState(stringResource(R.string.ce_no_semester)) {
                YoyoButton(stringResource(R.string.tt_menu_semesters), { nav.open(Routes.SEMESTERS) })
            }
            else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l)) {
                YoyoTextField(
                    i.name, { v -> vm.update { it.copy(name = v) } }, stringResource(R.string.ce_name),
                    isError = i.name.isNotEmpty() && !nameOk,
                    supporting = if (i.name.isNotEmpty() && !nameOk) stringResource(R.string.ce_name_invalid) else null,
                )
                YoyoTextField(i.teacher, { v -> vm.update { it.copy(teacher = v) } }, stringResource(R.string.ce_teacher))
                YoyoTextField(i.location, { v -> vm.update { it.copy(location = v) } }, stringResource(R.string.ce_location))
                YoyoSectionHeader(stringResource(R.string.ce_color))
                YoyoSchemePicker(i.color, { c -> vm.update { it.copy(color = c) } })

                YoyoSectionHeader(stringResource(R.string.ce_schedule_mode))
                YoyoSegmented(
                    listOf(
                        CourseTimeMode.BY_TIME to stringResource(R.string.ce_mode_time),
                        CourseTimeMode.BY_SECTION to stringResource(R.string.ce_mode_section),
                    ),
                    activeMode,
                    vm::setMode,
                )

                YoyoSectionHeader(stringResource(R.string.ce_weekday))
                if (byTime && s.editingSlotId == null) {
                    YoyoChipFlow {
                        YoyoChip(stringResource(R.string.ce_preset_mwf), s.weekdays == PRESET_MWF, { vm.setWeekdayPreset(PRESET_MWF) })
                        YoyoChip(stringResource(R.string.ce_preset_tuth), s.weekdays == PRESET_TUTH, { vm.setWeekdayPreset(PRESET_TUTH) })
                    }
                    Spacer(Modifier.height(YoyoTheme.spacing.xs))
                }
                YoyoChipFlow {
                    orderedWeekdays.forEach { d ->
                        val selected = if (byTime) d in s.weekdays else i.weekday == d
                        YoyoChip(text.weekday(d), selected, { vm.toggleWeekday(d, multiSelect = byTime) })
                    }
                }

                if (byTime) {
                    YoyoSectionHeader(stringResource(R.string.ce_time_range, text.time(s.startTime), text.time(s.endTime)))
                    Row(horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
                        YoyoChip("${stringResource(R.string.ce_start)} ${text.time(s.startTime)}", false, { pickStart = true }, icon = Icons.Outlined.AccessTime)
                        YoyoChip("${stringResource(R.string.ce_end)} ${text.time(s.endTime)}", false, { pickEnd = true }, icon = Icons.Outlined.AccessTime)
                    }
                } else if (s.sectionCount == 0) {
                    Spacer(Modifier.height(YoyoTheme.spacing.m))
                    YoyoEmptyState(stringResource(R.string.tt_no_sections)) {
                        YoyoButton(stringResource(R.string.tt_config_sections), { nav.open(Routes.SEMESTERS) })
                    }
                } else {
                    YoyoSectionHeader(stringResource(R.string.ce_sections, i.startSection, i.endSection))
                    Text(stringResource(R.string.ce_start), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                    YoyoChipFlow {
                        (1..s.sectionCount).forEach { n ->
                            YoyoChip(n.toString(), i.startSection == n, { vm.update { it.copy(startSection = n, endSection = maxOf(n, it.endSection)) } })
                        }
                    }
                    Text(stringResource(R.string.ce_end), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                    YoyoChipFlow {
                        (i.startSection..s.sectionCount).forEach { n ->
                            YoyoChip(n.toString(), i.endSection == n, { vm.update { it.copy(endSection = n) } })
                        }
                    }
                }

                val parsed = WeekPatternParser.parse(i.weeks, s.totalWeeks)
                YoyoTextField(
                    i.weeks, { v -> vm.update { it.copy(weeks = v) } }, stringResource(R.string.ce_weeks),
                    isError = parsed.needsConfirmation,
                    supporting = if (parsed.needsConfirmation) stringResource(R.string.ce_weeks_bad, parsed.error.orEmpty())
                    else stringResource(R.string.ce_weeks_ok, parsed.weeks.weeks().size, parsed.weeks.weeks().take(WEEKS_PREVIEW).joinToString(",")),
                )
                YoyoSectionHeader(stringResource(R.string.ce_lead))
                YoyoChipFlow {
                    LEADS.forEach { m ->
                        val on = m in i.leadMinutes
                        YoyoChip(stringResource(R.string.ce_lead_minutes, m.toInt()), on, {
                            vm.update { it.copy(leadMinutes = if (on) it.leadMinutes - m else (it.leadMinutes + m).sorted().takeLast(2)) }
                        })
                    }
                }
                YoyoSectionHeader(stringResource(R.string.ce_alert))
                YoyoSegmented(
                    listOf(
                        AlertMode.ALARM to stringResource(R.string.mode_alarm),
                        AlertMode.RING to stringResource(R.string.mode_ring),
                        AlertMode.SILENT to stringResource(R.string.mode_silent),
                    ),
                    i.alertMode,
                    { m -> vm.update { it.copy(alertMode = m) } },
                )
                if (s.editingSlotId != null) {
                    Spacer(Modifier.height(YoyoTheme.spacing.xl))
                    YoyoButton(stringResource(R.string.ce_delete), { confirmDelete = true }, variant = ButtonVariant.TEXT, emphasis = ButtonEmphasis.DANGER)
                }
                Spacer(Modifier.height(YoyoTheme.spacing.xxl))
            }
        }
    }

    if (pickStart) {
        val tp = rememberTimePickerState(s.startTime.hour, s.startTime.minute, is24Hour = is24h)
        YoyoSheet(onDismiss = { pickStart = false }) {
            TimePicker(tp)
            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), {
                vm.setStartTime(LocalTime.of(tp.hour, tp.minute))
                pickStart = false
            }, Modifier.fillMaxWidth())
        }
    }
    if (pickEnd) {
        val tp = rememberTimePickerState(s.endTime.hour, s.endTime.minute, is24Hour = is24h)
        YoyoSheet(onDismiss = { pickEnd = false }) {
            TimePicker(tp)
            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), {
                vm.setEndTime(LocalTime.of(tp.hour, tp.minute))
                pickEnd = false
            }, Modifier.fillMaxWidth())
        }
    }
    conflicts?.let { c ->
        YoyoDialog(
            stringResource(R.string.ce_conflict_title), onDismiss = { conflicts = null },
            confirmText = stringResource(R.string.ce_save_anyway), onConfirm = { conflicts = null; if (vm.save(byTime)) nav.back() },
            dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
        ) {
            Text(
                stringResource(R.string.ce_conflict_body, c.joinToString("、") { "${vm.courseName(it)} ${text.weekday(it.weekday)} ${it.startSection}-${it.endSection}" }),
                style = YoyoTheme.type.body,
            )
        }
    }
    if (confirmDelete) {
        YoyoDialog(
            stringResource(R.string.ce_delete), onDismiss = { confirmDelete = false }, danger = true,
            confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_delete), onConfirm = { confirmDelete = false; vm.delete(); nav.back() },
            dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
        )
    }
}

private fun plusMinutesClamped(time: LocalTime, minutes: Long): LocalTime {
    val total = (time.hour * 60 + time.minute + minutes.toInt()).coerceAtMost(23 * 60 + 59)
    return LocalTime.of(total / 60, total % 60)
}

private fun minusMinutesClamped(time: LocalTime, minutes: Long): LocalTime {
    val total = (time.hour * 60 + time.minute - minutes.toInt()).coerceAtLeast(0)
    return LocalTime.of(total / 60, total % 60)
}

private val PRESET_MWF = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
private val PRESET_TUTH = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY)
private val LEADS = listOf(5L, 10L, 15L, 30L)
private const val WEEKS_PREVIEW = 10
private const val DEFAULT_START_HOUR = 10
private const val DEFAULT_CLASS_MIN = 50
