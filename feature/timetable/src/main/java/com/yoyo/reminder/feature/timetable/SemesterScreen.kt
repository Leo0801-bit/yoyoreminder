package com.yoyo.reminder.feature.timetable

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.TravelExplore
import com.yoyo.reminder.core.ui.component.YoyoNavRow
import com.yoyo.reminder.core.ui.nav.Routes
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoyo.reminder.core.data.actions.CourseActions
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.model.Semester
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoSheet
import com.yoyo.reminder.core.ui.component.YoyoSkeletonList
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import javax.inject.Inject

@HiltViewModel
class SemesterViewModel @Inject constructor(private val repo: Repository, private val courses: CourseActions) : ViewModel() {
    val data = repo.data
    val today: LocalDate get() = repo.time.now().atZone(repo.time.zone()).toLocalDate()
    fun create(name: String, start: LocalDate, weeks: Int) = courses.createSemester(name, start, weeks)
    fun edit(id: String, name: String, start: LocalDate, weeks: Int) = courses.updateSemester(id, name, start, weeks)
    fun copy(id: String, name: String, start: LocalDate, weeks: Int) = courses.copySemester(id, name, start, weeks)
    fun switchTo(id: String) = courses.switchTo(id)
    fun archive(id: String) = courses.archive(id)
    fun setSections(id: String, times: List<Pair<LocalTime, LocalTime>>) = courses.setSections(id, times)
}

private enum class SemesterForm { NEW, EDIT, COPY }

/** Semester management (page 11): create, edit, switch, archive, copy the last one; section times. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SemesterScreen(vm: SemesterViewModel = hiltViewModel()) {
    val d by vm.data.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val text = dateText()
    var form by remember { mutableStateOf<Pair<SemesterForm, Semester?>?>(null) }
    var editSection by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.sem_title), onBack = nav::back) {
            YoyoButton(stringResource(R.string.sem_new), { form = SemesterForm.NEW to null }, variant = ButtonVariant.TEXT)
        }
        val data = d
        if (data == null) {
            YoyoSkeletonList(modifier = Modifier.padding(YoyoTheme.spacing.l))
            return@Column
        }
        val current = data.semester
        val archived = data.semesters.filter { !it.deleted && it != current }.sortedByDescending { it.firstMondayLocal }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l)) {
            if (current == null && archived.isEmpty()) {
                YoyoEmptyState(stringResource(R.string.sem_none), icon = Icons.Outlined.School) { YoyoButton(stringResource(R.string.sem_new), { form = SemesterForm.NEW to null }) }
            }
            if (current != null) {
                YoyoSectionHeader(stringResource(R.string.sem_current))
                YoyoCard {
                    YoyoListRow(current.name, subtitle = stringResource(R.string.sem_line, text.ymd(current.firstMondayLocal), current.totalWeeks, data.semesterCourses.size))
                    YoyoChipFlow(Modifier.padding(horizontal = YoyoTheme.spacing.l)) {
                        YoyoButton(stringResource(R.string.sem_edit), { form = SemesterForm.EDIT to current }, variant = ButtonVariant.OUTLINED)
                        YoyoButton(stringResource(R.string.sem_copy), { form = SemesterForm.COPY to current }, variant = ButtonVariant.OUTLINED)
                        YoyoButton(stringResource(R.string.sem_archive), { vm.archive(current.id) }, variant = ButtonVariant.TEXT)
                    }
                }
                YoyoSectionHeader(stringResource(R.string.sem_sections))
                val sections = data.semesterSections
                YoyoCard {
                    YoyoNavRow(stringResource(R.string.sem_match_school), subtitle = stringResource(R.string.sem_match_school_desc), icon = Icons.Outlined.TravelExplore) { nav.open(Routes.SCHOOL_TIMES) }
                    YoyoDivider()
                    sections.forEachIndexed { i, sec ->
                        if (i > 0) YoyoDivider()
                        YoyoListRow(
                            stringResource(R.string.sem_section_line, sec.index),
                            subtitle = "${text.time(vm.today.atTime(sec.startLocal))} – ${text.time(vm.today.atTime(sec.endLocal))}",
                            onClick = { editSection = i to true },
                        )
                    }
                    YoyoChipFlow(Modifier.padding(YoyoTheme.spacing.l)) {
                        YoyoButton(stringResource(R.string.sem_add_section), {
                            val last = sections.lastOrNull()
                            val start = last?.endLocal?.plusMinutes(BREAK_MINUTES) ?: LocalTime.of(FIRST_HOUR, 0)
                            vm.setSections(current.id, sections.map { it.startLocal to it.endLocal } + (start to start.plusMinutes(LESSON_MINUTES)))
                        }, variant = ButtonVariant.OUTLINED, enabled = sections.size < MAX_SECTIONS)
                        if (sections.isNotEmpty()) YoyoButton(stringResource(R.string.sem_remove_section), { vm.setSections(current.id, sections.dropLast(1).map { it.startLocal to it.endLocal }) }, variant = ButtonVariant.TEXT)
                    }
                }
                editSection?.let { (index, isStart) ->
                    val sec = sections.getOrNull(index)
                    if (sec != null) {
                        val t = if (isStart) sec.startLocal else sec.endLocal
                        val state = rememberTimePickerState(t.hour, t.minute, is24Hour = true)
                        YoyoSheet(onDismiss = { editSection = null }) {
                            TimePicker(state)
                            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), {
                                val picked = LocalTime.of(state.hour, state.minute)
                                val times = sections.map { it.startLocal to it.endLocal }.toMutableList()
                                times[index] = if (isStart) picked to maxOf(picked.plusMinutes(1), times[index].second) else times[index].first to picked
                                vm.setSections(current.id, times)
                                editSection = if (isStart) index to false else null
                            }, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            if (archived.isNotEmpty()) {
                YoyoSectionHeader(stringResource(R.string.sem_archived))
                YoyoCard {
                    archived.forEachIndexed { i, s ->
                        if (i > 0) YoyoDivider()
                        YoyoListRow(
                            s.name, subtitle = stringResource(R.string.sem_line, text.ymd(s.firstMondayLocal), s.totalWeeks, data.courses.count { !it.deleted && it.semesterId == s.id }),
                            trailing = {
                                YoyoChipFlow {
                                    YoyoButton(stringResource(R.string.sem_switch), { vm.switchTo(s.id) }, variant = ButtonVariant.TEXT)
                                    YoyoButton(stringResource(R.string.sem_copy), { form = SemesterForm.COPY to s }, variant = ButtonVariant.TEXT)
                                }
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
    form?.let { (kind, src) -> SemesterDialog(kind, src, vm.today, onDismiss = { form = null }) { name, start, weeks ->
        when (kind) {
            SemesterForm.NEW -> vm.create(name, start, weeks)
            SemesterForm.EDIT -> src?.let { vm.edit(it.id, name, start, weeks) }
            SemesterForm.COPY -> src?.let { vm.copy(it.id, name, start, weeks) }
        }
        form = null
    } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SemesterDialog(kind: SemesterForm, src: Semester?, today: LocalDate, onDismiss: () -> Unit, onSave: (String, LocalDate, Int) -> Unit) {
    val text = dateText()
    val defaultName = stringResource(R.string.sem_default_name)
    var name by remember { mutableStateOf(if (kind == SemesterForm.EDIT) src?.name.orEmpty() else defaultName) }
    var start by remember { mutableStateOf(if (kind == SemesterForm.EDIT) src?.firstMondayLocal ?: today else today) }
    var weeks by remember { mutableStateOf((src?.totalWeeks ?: CourseActions.DEFAULT_WEEKS).toString()) }
    var pickDate by remember { mutableStateOf(false) }
    val w = weeks.toIntOrNull()
    YoyoDialog(
        stringResource(when (kind) { SemesterForm.NEW -> R.string.sem_new; SemesterForm.EDIT -> R.string.sem_edit; SemesterForm.COPY -> R.string.sem_copy }),
        onDismiss = onDismiss, confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_save), dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
        confirmEnabled = name.isNotBlank() && w != null && w in 1..MAX_WEEKS, onConfirm = { onSave(name, start, w ?: CourseActions.DEFAULT_WEEKS) },
    ) {
        YoyoTextField(name, { name = it }, stringResource(R.string.sem_name))
        YoyoButton(stringResource(R.string.sem_start, text.ymd(start)), { pickDate = true }, variant = ButtonVariant.TEXT)
        YoyoTextField(weeks, { weeks = it.filter(Char::isDigit) }, stringResource(R.string.sem_weeks), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = start.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        YoyoSheet(onDismiss = { pickDate = false }) {
            DatePicker(state, showModeToggle = false)
            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), {
                state.selectedDateMillis?.let { start = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                pickDate = false
            }, Modifier.fillMaxWidth())
        }
    }
}

private const val MAX_WEEKS = 30
private const val MAX_SECTIONS = 12
private const val BREAK_MINUTES = 10L
private const val LESSON_MINUTES = 45L
private const val FIRST_HOUR = 8
