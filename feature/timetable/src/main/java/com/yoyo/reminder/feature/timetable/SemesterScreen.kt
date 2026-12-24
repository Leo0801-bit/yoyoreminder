package com.yoyo.reminder.feature.timetable

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import com.yoyo.reminder.core.ui.component.YoyoSegmented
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
import com.yoyo.reminder.core.ui.text.isSystem24Hour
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
                        SectionTimeSheet(
                            index = sec.index,
                            start = sec.startLocal,
                            end = sec.endLocal,
                            startFirst = isStart,
                            onDismiss = { editSection = null },
                        ) { start, end ->
                            val times = sections.map { it.startLocal to it.endLocal }.toMutableList()
                            times[index] = start to end
                            vm.setSections(current.id, times)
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

private enum class SectionPhase { START, END }

private val HHMM = java.time.format.DateTimeFormatter.ofPattern("HH:mm")

/**
 * Start and end time of one section, as two steps. The dock at the top says which one is being set; confirming the
 * start slides its lens to 结束 while the clock slides out to the left and the end clock comes in from the right, so
 * it is clear the second clock is the end time. Both are saved together at the end.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SectionTimeSheet(
    index: Int,
    start: LocalTime,
    end: LocalTime,
    startFirst: Boolean,
    onDismiss: () -> Unit,
    onSave: (LocalTime, LocalTime) -> Unit,
) {
    var phase by remember { mutableStateOf(if (startFirst) SectionPhase.START else SectionPhase.END) }
    val is24h = isSystem24Hour()
    val startState = rememberTimePickerState(start.hour, start.minute, is24Hour = is24h)
    val endState = rememberTimePickerState(end.hour, end.minute, is24Hour = is24h)
    val pickedStart = LocalTime.of(startState.hour, startState.minute)
    val pickedEnd = LocalTime.of(endState.hour, endState.minute)
    val endOk = pickedEnd.isAfter(pickedStart)
    val duration = YoyoTheme.motion.long
    YoyoSheet(onDismiss = onDismiss) {
        Text(stringResource(R.string.sem_section_edit, index), style = YoyoTheme.type.subtitle, color = YoyoTheme.colors.textPrimary)
        YoyoSegmented(
            listOf(
                SectionPhase.START to stringResource(R.string.sem_section_start, pickedStart.format(HHMM)),
                SectionPhase.END to stringResource(R.string.sem_section_end, pickedEnd.format(HHMM)),
            ),
            phase,
            { phase = it },
        )
        AnimatedContent(
            targetState = phase,
            transitionSpec = {
                val dir = if (targetState == SectionPhase.END) 1 else -1
                (slideInHorizontally(tween(duration)) { it * dir } + fadeIn(tween(duration))) togetherWith
                    (slideOutHorizontally(tween(duration)) { -it * dir } + fadeOut(tween(duration))) using SizeTransform(clip = false)
            },
            label = "section-phase",
        ) { ph ->
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(if (ph == SectionPhase.START) R.string.sem_section_pick_start else R.string.sem_section_pick_end),
                    style = YoyoTheme.type.body,
                    color = YoyoTheme.colors.primary,
                    modifier = Modifier.padding(vertical = YoyoTheme.spacing.s),
                )
                TimePicker(if (ph == SectionPhase.START) startState else endState)
            }
        }
        if (phase == SectionPhase.END && !endOk) {
            Text(stringResource(R.string.sem_section_end_error), style = YoyoTheme.type.caption, color = YoyoTheme.colors.danger)
        }
        if (phase == SectionPhase.START) {
            YoyoButton(stringResource(R.string.sem_section_next), { phase = SectionPhase.END }, Modifier.fillMaxWidth())
        } else {
            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), {
                onSave(pickedStart, pickedEnd)
                onDismiss()
            }, Modifier.fillMaxWidth(), enabled = endOk)
        }
    }
}

private const val MAX_WEEKS = 30
private const val MAX_SECTIONS = 12
private const val BREAK_MINUTES = 10L
private const val LESSON_MINUTES = 45L
private const val FIRST_HOUR = 8
