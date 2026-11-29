package com.yoyo.reminder.feature.timetable

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.CourseActions
import com.yoyo.reminder.core.data.ai.AiException
import com.yoyo.reminder.core.data.ai.ImportConfigStore
import com.yoyo.reminder.core.data.ai.SchoolTimesFinder
import com.yoyo.reminder.core.data.ai.SchoolTimesStep
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.importing.edu.SchoolTimetable
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.CardEmphasis
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/** What the 按学校匹配上课时间 page shows. */
sealed interface SchoolTimesState {
    data object Idle : SchoolTimesState

    data class Working(val step: SchoolTimesStep) : SchoolTimesState

    data class Found(val result: SchoolTimetable) : SchoolTimesState

    data class Failed(val message: String) : SchoolTimesState

    data object Applied : SchoolTimesState
}

@HiltViewModel
class SchoolTimesViewModel
    @Inject
    constructor(
        private val repo: Repository,
        private val courses: CourseActions,
        private val config: ImportConfigStore,
        private val finder: SchoolTimesFinder,
    ) : ViewModel() {
        val data = repo.data
        private val _state = MutableStateFlow<SchoolTimesState>(SchoolTimesState.Idle)
        val state = _state.asStateFlow()
        private var job: Job? = null

        suspend fun lastSchool(): Pair<String, String> = config.timesSchool.first()

        fun search(
            school: String,
            campus: String,
        ) {
            if (school.isBlank()) return
            job?.cancel()
            _state.value = SchoolTimesState.Working(SchoolTimesStep.SEARCHING)
            job =
                viewModelScope.launch {
                    config.saveTimesSchool(school, campus)
                    _state.value =
                        try {
                            SchoolTimesState.Found(finder.find(config.ai(), school.trim(), campus.trim()) { _state.value = SchoolTimesState.Working(it) })
                        } catch (e: AiException) {
                            SchoolTimesState.Failed(e.message.orEmpty())
                        }
                }
        }

        fun apply(result: SchoolTimetable) {
            val semester = repo.data.value?.semester ?: return
            courses.setSections(semester.id, result.sections)
            _state.value = SchoolTimesState.Applied
        }
    }

private val HM = DateTimeFormatter.ofPattern("HH:mm")

/**
 * 按学校匹配上课时间: asks for the school, looks its 作息时间表 up on the web, shows the section times with their sources
 * and applies them to the current semester once the user confirms.
 */
@Composable
fun SchoolTimesScreen(vm: SchoolTimesViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val d by vm.data.collectAsStateWithLifecycle()
    var school by rememberSaveable { mutableStateOf("") }
    var campus by rememberSaveable { mutableStateOf("") }
    var prefilled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!prefilled) {
            val (s, c) = vm.lastSchool()
            if (school.isEmpty()) school = s
            if (campus.isEmpty()) campus = c
            prefilled = true
        }
    }
    val semester = d?.semester
    val working = state is SchoolTimesState.Working

    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.st_title), onBack = nav::back)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l),
            verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s),
        ) {
            Text(stringResource(R.string.st_intro), style = YoyoTheme.type.body, color = YoyoTheme.colors.textSecondary)
            YoyoTextField(
                school,
                { school = it },
                stringResource(R.string.st_school),
                supporting = stringResource(R.string.st_school_hint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            YoyoTextField(
                campus,
                { campus = it },
                stringResource(R.string.st_campus),
                supporting = stringResource(R.string.st_campus_hint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
            YoyoButton(
                stringResource(R.string.st_search),
                { vm.search(school, campus) },
                Modifier.fillMaxWidth(),
                enabled = school.isNotBlank() && !working,
            )
            when (val s = state) {
                is SchoolTimesState.Working -> {
                    val line =
                        when (s.step) {
                            SchoolTimesStep.SEARCHING -> stringResource(R.string.st_searching, school.trim())
                            SchoolTimesStep.READING -> stringResource(R.string.st_reading)
                            SchoolTimesStep.ASKING_AI -> stringResource(R.string.st_asking)
                        }
                    YoyoCard(emphasis = CardEmphasis.HIGHLIGHT) {
                        Column(Modifier.padding(YoyoTheme.spacing.l), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
                            Text(line, style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
                is SchoolTimesState.Failed -> YoyoCard(emphasis = CardEmphasis.DANGER) { YoyoListRow(s.message) }
                is SchoolTimesState.Applied -> YoyoCard(emphasis = CardEmphasis.HIGHLIGHT) { YoyoListRow(stringResource(R.string.st_applied)) }
                is SchoolTimesState.Found -> {
                    val r = s.result
                    YoyoSectionHeader(stringResource(R.string.st_found, r.school.ifBlank { school.trim() }, r.sections.size))
                    YoyoCard(emphasis = if (r.fromWeb) CardEmphasis.NORMAL else CardEmphasis.WARNING) {
                        YoyoListRow(stringResource(if (r.fromWeb) R.string.st_from_web else R.string.st_guess), subtitle = r.note.ifBlank { null })
                    }
                    YoyoCard {
                        r.sections.forEachIndexed { i, (start, end) ->
                            if (i > 0) YoyoDivider()
                            YoyoListRow(stringResource(R.string.sem_section_line, i + 1), subtitle = "${start.format(HM)} – ${end.format(HM)}")
                        }
                    }
                    if (r.sources.isNotEmpty()) {
                        YoyoSectionHeader(stringResource(R.string.st_sources))
                        YoyoCard {
                            r.sources.forEachIndexed { i, url ->
                                if (i > 0) YoyoDivider()
                                YoyoListRow(url, onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } })
                            }
                        }
                    }
                    val used = d?.semesterSlots?.maxOfOrNull { it.endSection } ?: 0
                    if (used > r.sections.size) {
                        YoyoCard(emphasis = CardEmphasis.WARNING) { YoyoListRow(stringResource(R.string.st_fewer, used, r.sections.size)) }
                    }
                    if (semester == null) {
                        YoyoCard(emphasis = CardEmphasis.WARNING) { YoyoListRow(stringResource(R.string.st_no_semester)) }
                    } else {
                        YoyoButton(stringResource(R.string.st_apply, semester.name), { vm.apply(r) }, Modifier.fillMaxWidth())
                        YoyoButton(stringResource(R.string.st_search), { vm.search(school, campus) }, Modifier.fillMaxWidth(), variant = ButtonVariant.OUTLINED)
                    }
                }
                SchoolTimesState.Idle -> Unit
            }
            Text(stringResource(R.string.st_privacy), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
}
