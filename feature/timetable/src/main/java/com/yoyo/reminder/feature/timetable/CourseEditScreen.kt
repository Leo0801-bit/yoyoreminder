package com.yoyo.reminder.feature.timetable

import com.yoyo.reminder.core.ui.component.YoyoSchemePicker
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoSegmented
import com.yoyo.reminder.core.ui.component.YoyoSkeletonList
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.ColorToken
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import javax.inject.Inject

data class CourseEditUiState(
    val loading: Boolean = true,
    val editingSlotId: String? = null,
    val input: CourseActions.CourseInput? = null,
    val sectionCount: Int = 0,
    val totalWeeks: Int = CourseActions.DEFAULT_WEEKS,
    val hasSemester: Boolean = true,
)

@HiltViewModel
class CourseEditViewModel @Inject constructor(handle: SavedStateHandle, private val repo: Repository, private val courses: CourseActions) : ViewModel() {
    private val slotId = handle.get<String>("slot")?.takeIf { it.isNotBlank() }
    private val weekday = handle.get<String>("weekday")?.toIntOrNull()
    private val section = handle.get<String>("section")?.toIntOrNull()
    private val _state = MutableStateFlow(CourseEditUiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val d = repo.await()
            val sem = d.semester
            if (sem == null) {
                _state.value = CourseEditUiState(loading = false, hasSemester = false)
                return@launch
            }
            val slot = slotId?.let { id -> d.slots.firstOrNull { it.id == id } }
            val course = slot?.let { s -> d.courses.firstOrNull { it.id == s.courseId } }
            val input = if (slot != null && course != null) {
                CourseActions.CourseInput(course.name, course.teacher, slot.locationOverride ?: course.location, course.color, slot.weekday, slot.startSection, slot.endSection, slot.weekPattern, course.leadMinutes, course.alertMode)
            } else {
                val start = section ?: 1
                CourseActions.CourseInput("", "", "", ColorToken.PALETTE[d.semesterCourses.size % ColorToken.PALETTE.size].toArgb(), weekday?.let(DayOfWeek::of) ?: DayOfWeek.MONDAY, start, start + 1, "1-${sem.totalWeeks}")
            }
            _state.value = CourseEditUiState(false, slot?.id, input, d.semesterSections.size, sem.totalWeeks)
        }
    }

    fun update(change: (CourseActions.CourseInput) -> CourseActions.CourseInput) {
        val s = _state.value
        val i = s.input ?: return
        val n = change(i)
        val max = s.sectionCount.coerceAtLeast(1)
        _state.value = s.copy(input = n.copy(startSection = n.startSection.coerceIn(1, max), endSection = n.endSection.coerceIn(n.startSection.coerceIn(1, max), max)))
    }

    fun conflicts(): List<CourseSlot> = _state.value.input?.let { courses.conflictsFor(it, _state.value.editingSlotId) }.orEmpty()
    fun save(): Boolean = _state.value.input?.let { courses.save(it, _state.value.editingSlotId) } ?: false
    fun delete() { _state.value.editingSlotId?.let(courses::deleteSlot) }
    fun courseName(slot: CourseSlot): String = repo.data.value?.courses?.firstOrNull { it.id == slot.courseId }?.name.orEmpty()
}

/** Course editor (page 10): conflicts must be confirmed before they are written (R28.4). */
@Composable
fun CourseEditScreen(vm: CourseEditViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val text = dateText()
    var conflicts by remember { mutableStateOf<List<CourseSlot>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding()) {
        val i = s.input
        val nameOk = i != null && FieldLimits.check(LimitedField.COURSE_NAME, i.name).ok
        YoyoTopBar(stringResource(if (s.editingSlotId == null) R.string.ce_new else R.string.ce_edit), onBack = nav::back) {
            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_save), {
                val c = vm.conflicts()
                if (c.isEmpty()) { if (vm.save()) nav.back() } else conflicts = c
            }, enabled = nameOk && i?.valid == true, modifier = Modifier.padding(end = YoyoTheme.spacing.s))
        }
        when {
            !s.hasSemester -> YoyoEmptyState(stringResource(R.string.ce_no_semester)) { YoyoButton(stringResource(R.string.tt_menu_semesters), { nav.open(Routes.SEMESTERS) }) }
            s.loading || i == null -> YoyoSkeletonList(modifier = Modifier.padding(YoyoTheme.spacing.l))
            s.sectionCount == 0 -> YoyoEmptyState(stringResource(R.string.tt_no_sections)) { YoyoButton(stringResource(R.string.tt_config_sections), { nav.open(Routes.SEMESTERS) }) }
            else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l)) {
                YoyoTextField(i.name, { v -> vm.update { it.copy(name = v) } }, stringResource(R.string.ce_name), isError = i.name.isNotEmpty() && !nameOk, supporting = if (i.name.isNotEmpty() && !nameOk) stringResource(R.string.ce_name_invalid) else null)
                YoyoTextField(i.teacher, { v -> vm.update { it.copy(teacher = v) } }, stringResource(R.string.ce_teacher))
                YoyoTextField(i.location, { v -> vm.update { it.copy(location = v) } }, stringResource(R.string.ce_location))
                YoyoSectionHeader(stringResource(R.string.ce_color))
                // W9-01d: one colour from the 8 schemes (stored in the course's colour; persisted on save).
                YoyoSchemePicker(i.color, { c -> vm.update { it.copy(color = c) } })
                YoyoSectionHeader(stringResource(R.string.ce_weekday))
                YoyoChipFlow { DayOfWeek.entries.forEach { d -> YoyoChip(text.weekday(d), i.weekday == d, { vm.update { it.copy(weekday = d) } }) } }
                YoyoSectionHeader(stringResource(R.string.ce_sections, i.startSection, i.endSection))
                Text(stringResource(R.string.ce_start), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                YoyoChipFlow { (1..s.sectionCount).forEach { n -> YoyoChip(n.toString(), i.startSection == n, { vm.update { it.copy(startSection = n, endSection = maxOf(n, it.endSection)) } }) } }
                Text(stringResource(R.string.ce_end), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                YoyoChipFlow { (i.startSection..s.sectionCount).forEach { n -> YoyoChip(n.toString(), i.endSection == n, { vm.update { it.copy(endSection = n) } }) } }
                val parsed = WeekPatternParser.parse(i.weeks, s.totalWeeks)
                YoyoTextField(
                    i.weeks, { v -> vm.update { it.copy(weeks = v) } }, stringResource(R.string.ce_weeks), isError = parsed.needsConfirmation,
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
                    listOf(AlertMode.ALARM to stringResource(R.string.mode_alarm), AlertMode.RING to stringResource(R.string.mode_ring), AlertMode.SILENT to stringResource(R.string.mode_silent)),
                    i.alertMode, { m -> vm.update { it.copy(alertMode = m) } },
                )
                if (s.editingSlotId != null) {
                    Spacer(Modifier.height(YoyoTheme.spacing.xl))
                    YoyoButton(stringResource(R.string.ce_delete), { confirmDelete = true }, variant = ButtonVariant.TEXT, emphasis = ButtonEmphasis.DANGER)
                }
                Spacer(Modifier.height(YoyoTheme.spacing.xxl))
            }
        }
    }
    conflicts?.let { c ->
        YoyoDialog(
            stringResource(R.string.ce_conflict_title), onDismiss = { conflicts = null },
            confirmText = stringResource(R.string.ce_save_anyway), onConfirm = { conflicts = null; if (vm.save()) nav.back() },
            dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
        ) { Text(stringResource(R.string.ce_conflict_body, c.joinToString("、") { "${vm.courseName(it)} ${text.weekday(it.weekday)} ${it.startSection}-${it.endSection}" }), style = YoyoTheme.type.body) }
    }
    if (confirmDelete) {
        YoyoDialog(
            stringResource(R.string.ce_delete), onDismiss = { confirmDelete = false }, danger = true,
            confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_delete), onConfirm = { confirmDelete = false; vm.delete(); nav.back() },
            dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
        )
    }
}

private val LEADS = listOf(5L, 10L, 15L, 30L)
private const val WEEKS_PREVIEW = 10
