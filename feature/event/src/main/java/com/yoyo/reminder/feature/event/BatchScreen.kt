package com.yoyo.reminder.feature.event

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.CourseActions
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.actions.HolidayActions
import com.yoyo.reminder.core.data.actions.ReminderDraft
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.holiday.HolidayOccurrence
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.EventStatus
import com.yoyo.reminder.core.model.HolidayCategory
import com.yoyo.reminder.core.ui.component.ButtonEmphasis
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoSegmented
import com.yoyo.reminder.core.ui.component.YoyoSkeletonList
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.component.undoBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

enum class BatchTab { EVENTS, COURSES, HOLIDAYS }

data class BatchUiState(val data: AppData? = null, val holidays: List<HolidayOccurrence> = emptyList(), val today: LocalDate = LocalDate.MIN)

@HiltViewModel
class BatchViewModel @Inject constructor(
    private val repo: Repository,
    private val agenda: Agenda,
    private val events: EventActions,
    private val courses: CourseActions,
    private val holidays: HolidayActions,
) : ViewModel() {
    val state: StateFlow<BatchUiState> = repo.data.map { d ->
        val today = repo.time.now().atZone(repo.time.zone()).toLocalDate()
        val upcoming = (agenda.holidaysOf(today.year) + agenda.holidaysOf(today.year + 1))
            .filter { !it.dateLocal.isBefore(today) && it.category != HolidayCategory.WORKDAY_SHIFT }.distinctBy { it.key + it.dateLocal }
        BatchUiState(d, upcoming, today)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), BatchUiState())

    /** Each batch is one snapshot change, i.e. one Room transaction: all or nothing (R38). */
    fun complete(ids: Set<String>) {
        val d = repo.data.value ?: return
        val zone = repo.time.zone()
        val now = repo.time.now().atZone(zone).toLocalDateTime()
        events.completeAll(d.activeEvents.filter { it.id in ids }.mapNotNull { agenda.nextOccurrence(d, it, now, zone) })
    }

    fun setReminders(ids: Set<String>, offsets: List<Long>, mode: AlertMode) = events.setReminders(ids, offsets.map { ReminderDraft(it, null, mode) })
    fun moveTo(ids: Set<String>, listId: String) = events.moveToList(ids, listId)
    fun delete(ids: Set<String>) = events.delete(ids)
    fun undo(u: com.yoyo.reminder.core.data.actions.Undo) = events.undo(u)
    fun deleteSlots(ids: Set<String>) = ids.forEach(courses::deleteSlot)
    fun mute(keys: Set<String>) = holidays.muteAll(keys)

    companion object {
        private const val STOP_MS = 5_000L
    }
}

/** Batch operations (page 24): selection survives a failed transaction; empty selection disables the buttons. */
@Composable
fun BatchScreen(vm: BatchViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val text = dateText()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(BatchTab.EVENTS) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var pickReminders by remember { mutableStateOf(false) }
    var pickList by remember { mutableStateOf(false) }
    val doneMsg = stringResource(R.string.batch_done, selected.size)
    val undoLabel = stringResource(com.yoyo.reminder.core.ui.R.string.ui_undo)
    val d = s.data
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.batch_title), subtitle = stringResource(R.string.batch_selected, selected.size), onBack = nav::back)
        Column(Modifier.padding(horizontal = YoyoTheme.spacing.l)) {
            YoyoSegmented(
                listOf(BatchTab.EVENTS to stringResource(R.string.batch_events), BatchTab.COURSES to stringResource(R.string.batch_courses), BatchTab.HOLIDAYS to stringResource(R.string.batch_holidays)),
                tab, { tab = it; selected = emptySet() },
            )
        }
        if (d == null) {
            YoyoSkeletonList(modifier = Modifier.padding(YoyoTheme.spacing.l))
            return@Column
        }
        val rows: List<Pair<String, Pair<String, String>>> = when (tab) {
            BatchTab.EVENTS -> d.activeEvents.filter { it.status != EventStatus.COMPLETED }.sortedBy { it.title }.map { it.id to (it.title to d.listName(it.listId)) }
            BatchTab.COURSES -> d.semesterSlots.mapNotNull { sl -> d.courses.firstOrNull { it.id == sl.courseId }?.let { c -> sl.id to (c.name to "${text.weekday(sl.weekday)} ${sl.startSection}-${sl.endSection} · ${sl.weekPattern}") } }
            BatchTab.HOLIDAYS -> s.holidays.filter { it.key !in d.mutedHolidayKeys }.map { it.key to (it.name to text.mdw(it.dateLocal)) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = YoyoTheme.spacing.s), verticalAlignment = Alignment.CenterVertically) {
            YoyoButton(stringResource(R.string.batch_select_all), { selected = if (selected.size == rows.size) emptySet() else rows.map { it.first }.toSet() }, variant = ButtonVariant.TEXT)
        }
        if (rows.isEmpty()) YoyoEmptyState(stringResource(R.string.search_no_result))
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = YoyoTheme.spacing.l)) {
            items(rows, key = { it.first }) { (id, label) ->
                val on = id in selected
                YoyoListRow(
                    label.first, subtitle = label.second,
                    leading = { Checkbox(checked = on, onCheckedChange = { selected = if (on) selected - id else selected + id }) },
                    onClick = { selected = if (on) selected - id else selected + id },
                )
            }
        }
        YoyoChipFlow(Modifier.padding(YoyoTheme.spacing.l)) {
            val none = selected.isEmpty()
            when (tab) {
                BatchTab.EVENTS -> {
                    YoyoButton(stringResource(R.string.batch_complete), { vm.complete(selected); selected = emptySet(); scope.launch { snackbar.showSnackbar(doneMsg) } }, enabled = !none)
                    YoyoButton(stringResource(R.string.batch_reminders), { pickReminders = true }, enabled = !none, variant = ButtonVariant.OUTLINED)
                    YoyoButton(stringResource(R.string.batch_move), { pickList = true }, enabled = !none, variant = ButtonVariant.OUTLINED)
                    YoyoButton(stringResource(R.string.batch_delete), {
                        val u = vm.delete(selected)
                        selected = emptySet()
                        scope.launch { if (snackbar.undoBar(doneMsg, undoLabel)) vm.undo(u) }
                    }, enabled = !none, variant = ButtonVariant.TEXT, emphasis = ButtonEmphasis.DANGER)
                }
                BatchTab.COURSES -> YoyoButton(stringResource(R.string.batch_delete_courses), { vm.deleteSlots(selected); selected = emptySet(); scope.launch { snackbar.showSnackbar(doneMsg) } }, enabled = !none, emphasis = ButtonEmphasis.DANGER)
                BatchTab.HOLIDAYS -> YoyoButton(stringResource(R.string.batch_mute), { vm.mute(selected); selected = emptySet(); scope.launch { snackbar.showSnackbar(doneMsg) } }, enabled = !none)
            }
        }
    }
    if (pickReminders) {
        var offsets by remember { mutableStateOf(listOf(10L)) }
        var mode by remember { mutableStateOf(AlertMode.RING) }
        YoyoDialog(
            stringResource(R.string.batch_pick_reminders), onDismiss = { pickReminders = false },
            confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), onConfirm = { vm.setReminders(selected, offsets, mode); pickReminders = false; selected = emptySet() },
            dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
        ) {
            YoyoChipFlow { listOf(0L, 10L, 30L, 60L, 60L * 24).forEach { o -> YoyoChip(text.offset(o), o in offsets, { offsets = if (o in offsets) offsets - o else offsets + o }) } }
            YoyoSegmented(listOf(AlertMode.ALARM to stringResource(R.string.ev_alert_alarm), AlertMode.RING to stringResource(R.string.ev_alert_ring), AlertMode.SILENT to stringResource(R.string.ev_alert_silent)), mode, { mode = it })
        }
    }
    if (pickList && d != null) {
        YoyoDialog(stringResource(R.string.batch_pick_list), onDismiss = { pickList = false }, confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel), onConfirm = { pickList = false }) {
            d.visibleLists.forEach { l -> YoyoListRow(l.name, leading = { com.yoyo.reminder.core.ui.component.ColorDot(Color(l.color), large = true) }, onClick = { vm.moveTo(selected, l.id); pickList = false; selected = emptySet() }) }
        }
    }
}
