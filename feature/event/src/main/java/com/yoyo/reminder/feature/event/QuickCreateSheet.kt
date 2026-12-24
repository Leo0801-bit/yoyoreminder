package com.yoyo.reminder.feature.event

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.ai.ScheduleAgentRunner
import com.yoyo.reminder.core.data.draft.DraftStore
import com.yoyo.reminder.core.data.model.INBOX_ID
import com.yoyo.reminder.core.data.platform.PlatformHealth
import com.yoyo.reminder.core.data.prefs.PrefsStore
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.agent.AgentDraft
import com.yoyo.reminder.core.domain.compliance.PermissionPlanner
import com.yoyo.reminder.core.domain.compliance.PermissionTrigger
import com.yoyo.reminder.core.domain.sync.SingleFlight
import com.yoyo.reminder.core.domain.validation.FieldLimits
import com.yoyo.reminder.core.domain.validation.LimitedField
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.CardEmphasis
import com.yoyo.reminder.core.ui.component.LocalAppScope
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoSheet
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.undoBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.text.isSystem24Hour
import com.yoyo.reminder.core.ui.theme.ColorToken
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject

data class QuickAgentState(
    val open: Boolean = false,
    val prompt: String = "",
    val running: Boolean = false,
    val reply: String = "",
    val trace: List<String> = emptyList(),
    val drafts: List<AgentDraft> = emptyList(),
    val confirmed: Set<Int> = emptySet(),
    val error: String? = null,
)

@HiltViewModel
class QuickCreateViewModel @Inject constructor(
    private val repo: Repository,
    private val actions: EventActions,
    private val drafts: DraftStore,
    private val prefs: PrefsStore,
    private val agentRunner: ScheduleAgentRunner,
) : ViewModel() {
    private val singleFlight = SingleFlight()
    private val _form = MutableStateFlow<EventForm?>(null)
    val form = _form.asStateFlow()
    private val _agent = MutableStateFlow(QuickAgentState())
    val agent = _agent.asStateFlow()

    val today: LocalDate get() = repo.time.now().atZone(repo.time.zone()).toLocalDate()
    val aiAvailable: Boolean get() = !prefs.current.localBasicMode

    fun start(date: LocalDate?) {
        if (_form.value != null) return
        val now = repo.time.now().atZone(repo.time.zone()).toLocalDateTime()
        val draft = actions.newDraft(repo.namespace, date ?: today, now)
        _form.value = EventForm(
            id = draft.id,
            listId = INBOX_ID,
            date = date ?: today,
            time = draft.startLocal?.toLocalTime() ?: LocalTime.of(EventForm.DEFAULT_HOUR, 0),
        )
        _agent.value = QuickAgentState()
    }

    fun update(change: (EventForm) -> EventForm) { _form.value = _form.value?.let(change) }

    fun toggleAgent() {
        _agent.value = _agent.value.copy(open = !_agent.value.open)
    }

    fun setAgentPrompt(prompt: String) {
        _agent.value = _agent.value.copy(prompt = prompt, error = null)
    }

    fun runAgent() {
        val cur = _agent.value
        if (cur.running || cur.prompt.isBlank()) return
        viewModelScope.launch {
            _agent.value = cur.copy(running = true, error = null, reply = "", trace = emptyList(), drafts = emptyList(), confirmed = emptySet())
            try {
                val res = agentRunner.ask(cur.prompt)
                _agent.value = _agent.value.copy(running = false, reply = res.reply, trace = res.toolTrace, drafts = res.drafts)
            } catch (e: Exception) {
                _agent.value = _agent.value.copy(running = false, error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun confirmDraft(index: Int, draft: AgentDraft, defaultColor: Int): String? {
        if (index in _agent.value.confirmed) return null
        val saved = agentRunner.applyDraft(draft, defaultColor)
        if (saved != null) {
            _agent.value = _agent.value.copy(confirmed = _agent.value.confirmed + index)
        }
        return saved
    }

    val valid: Boolean get() = _form.value?.let { FieldLimits.check(LimitedField.EVENT_TITLE, it.title).ok } == true

    /** Saves with single-flight protection; returns the undo and title, or null when nothing was saved. */
    fun save(): Pair<com.yoyo.reminder.core.data.actions.Undo, String>? {
        val f = _form.value ?: return null
        if (!valid || !singleFlight.tryBegin(f.id)) return null
        return try {
            val base = actions.newDraft(repo.namespace, f.date, repo.time.now().atZone(repo.time.zone()).toLocalDateTime()).copy(id = f.id)
            val e = f.toEvent(base, IcuLunarOf)
            actions.save(e, f.reminders(repo.time.zone())) to e.title
        } finally {
            singleFlight.end(f.id)
            _form.value = null
            _agent.value = QuickAgentState()
        }
    }

    /** "更多设置": hand the content to the full editor through the quick-create draft (R33). */
    fun expand(onReady: (LocalDate) -> Unit) {
        val f = _form.value ?: return
        viewModelScope.launch {
            drafts.save(repo.namespace, DraftStore.FORM_QUICK_CREATE, f.toJson())
            _form.value = null
            _agent.value = QuickAgentState()
            onReady(f.date)
        }
    }

    fun discard() {
        _form.value = null
        _agent.value = QuickAgentState()
    }

    /** Works after the sheet closed: the undo goes through the singleton EventActions. */
    fun undo(u: com.yoyo.reminder.core.data.actions.Undo) = actions.undo(u)
}

/** Quick create (page 6): title + time + reminder + V2.0 Multilingual AI Scheduling Agent in a bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickCreateSheet(date: LocalDate?, onDismiss: () -> Unit, vm: QuickCreateViewModel = hiltViewModel()) {
    LaunchedEffect(date) { vm.start(date) }
    val f by vm.form.collectAsStateWithLifecycle()
    val ag by vm.agent.collectAsStateWithLifecycle()
    val form = f ?: return
    val nav = LocalNavigator.current
    val text = dateText()
    val is24h = isSystem24Hour()
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val appScope = LocalAppScope.current
    var pickTime by remember { mutableStateOf(false) }
    var confirmClose by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val msgCreated = stringResource(R.string.ev_created, "%s")
    val undoLabel = stringResource(com.yoyo.reminder.core.ui.R.string.ui_undo)
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    fun close() {
        if (form.title.isNotBlank() || (ag.drafts.isNotEmpty() && ag.confirmed.size < ag.drafts.size)) {
            confirmClose = true
        } else {
            vm.discard()
            onDismiss()
        }
    }

    YoyoSheet(onDismiss = ::close) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.quick_title), style = YoyoTheme.type.subtitle, color = YoyoTheme.colors.textPrimary)
            if (vm.aiAvailable) {
                YoyoChip(stringResource(R.string.quick_ai_toggle), ag.open, vm::toggleAgent, icon = Icons.Outlined.AutoAwesome)
            }
        }

        if (ag.open && vm.aiAvailable) {
            YoyoCard(emphasis = CardEmphasis.HIGHLIGHT) {
                Column(Modifier.padding(YoyoTheme.spacing.m), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
                    YoyoTextField(
                        ag.prompt,
                        vm::setAgentPrompt,
                        stringResource(R.string.quick_ai_toggle),
                        supporting = stringResource(R.string.quick_ai_hint),
                    )
                    YoyoButton(
                        stringResource(R.string.quick_ai_run),
                        vm::runAgent,
                        Modifier.fillMaxWidth(),
                        enabled = !ag.running && ag.prompt.isNotBlank(),
                    )
                    if (ag.running) {
                        Text(stringResource(R.string.quick_ai_thinking), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    ag.error?.let { err ->
                        Text(err, style = YoyoTheme.type.caption, color = YoyoTheme.colors.danger)
                    }
                    if (ag.trace.isNotEmpty()) {
                        Text(
                            stringResource(R.string.quick_ai_trace, ag.trace.joinToString(" → ")),
                            style = YoyoTheme.type.caption,
                            color = YoyoTheme.colors.textSecondary,
                        )
                    }
                    if (ag.reply.isNotBlank()) {
                        Text(ag.reply, style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary)
                    }
                    ag.drafts.forEachIndexed { idx, draft ->
                        val added = idx in ag.confirmed
                        val paletteColor = ColorToken.PALETTE[idx % ColorToken.PALETTE.size].toArgb()
                        AgentDraftCard(
                            draft = draft,
                            added = added,
                            onConfirm = {
                                val savedTitle = vm.confirmDraft(idx, draft, paletteColor)
                                if (savedTitle != null) {
                                    appScope.launch { snackbar.showSnackbar(msgCreated.replace("%s", savedTitle)) }
                                }
                            },
                        )
                    }
                }
            }
        }

        if (!ag.open) {
            YoyoTextField(
                form.title, { v -> vm.update { it.copy(title = v) } }, stringResource(R.string.ev_title_label),
                modifier = Modifier.focusRequester(focus),
                supporting = if (form.title.isBlank()) stringResource(R.string.quick_empty_title) else null,
            )
            YoyoChipFlow {
                YoyoChip(stringResource(R.string.quick_today), form.mode != DateMode.NONE && form.date == vm.today, { vm.update { it.copy(mode = DateMode.TIMED, date = vm.today) } })
                YoyoChip(stringResource(R.string.quick_tomorrow), form.mode != DateMode.NONE && form.date == vm.today.plusDays(1), { vm.update { it.copy(mode = DateMode.TIMED, date = vm.today.plusDays(1)) } })
                if (form.date != vm.today && form.date != vm.today.plusDays(1)) YoyoChip(text.mdw(form.date), true, {})
                YoyoChip(stringResource(R.string.quick_no_date), form.mode == DateMode.NONE, { vm.update { it.copy(mode = DateMode.NONE) } })
                if (form.mode == DateMode.TIMED) YoyoChip(text.time(form.date.atTime(form.time)), false, { pickTime = true }, icon = Icons.Outlined.AccessTime)
            }
            if (form.mode != DateMode.NONE) {
                YoyoChipFlow {
                    listOf(0L, 10L, 30L, 60L).forEach { o -> YoyoChip(text.offset(o), form.offsets == listOf(o), { vm.update { it.copy(offsets = listOf(o)) } }) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = YoyoTheme.spacing.s), horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
                YoyoButton(stringResource(R.string.quick_more), { vm.expand { d -> onDismiss(); nav.open(Routes.eventEdit(null, d)) } }, variant = ButtonVariant.TEXT)
                YoyoButton(stringResource(R.string.ev_save), {
                    val timed = form.mode != DateMode.NONE
                    vm.save()?.let { (undo, title) ->
                        onDismiss()
                        val granted = PlatformHealth.read(context, null).granted()
                        if (timed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            PermissionPlanner.POST_NOTIFICATIONS in PermissionPlanner.promptsFor(PermissionTrigger.SAVE_TIMED_REMINDER, Build.VERSION.SDK_INT, granted)
                        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        appScope.launch { if (snackbar.undoBar(msgCreated.replace("%s", title), undoLabel)) vm.undo(undo) }
                    }
                }, Modifier.weight(1f), enabled = vm.valid)
            }
        }
    }
    if (pickTime) {
        val state = rememberTimePickerState(form.time.hour, form.time.minute, is24Hour = is24h)
        YoyoSheet(onDismiss = { pickTime = false }) {
            TimePicker(state)
            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), { vm.update { it.copy(time = LocalTime.of(state.hour, state.minute)) }; pickTime = false }, Modifier.fillMaxWidth())
        }
    }
    if (confirmClose) {
        YoyoDialog(
            stringResource(R.string.ev_discard_title), onDismiss = { confirmClose = false },
            confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_close), onConfirm = { confirmClose = false; vm.discard(); onDismiss() },
            dismissText = stringResource(R.string.ev_discard_keep), danger = true,
        )
    }
}

@Composable
private fun AgentDraftCard(
    draft: AgentDraft,
    added: Boolean,
    onConfirm: () -> Unit,
) {
    val text = dateText()
    YoyoCard {
        when (draft) {
            is AgentDraft.EventProposal -> {
                val timePart = if (draft.allDay) {
                    text.mdw(draft.date)
                } else {
                    val s = draft.startTime?.let(text::time).orEmpty()
                    val e = draft.endTime?.let { " – ${text.time(it)}" }.orEmpty()
                    "${text.mdw(draft.date)} $s$e"
                }
                val sub = listOfNotNull(
                    timePart,
                    draft.rrule,
                    stringResource(R.string.quick_ai_lead, draft.leadMinutes.toInt()),
                ).joinToString(" · ")
                YoyoListRow(
                    stringResource(R.string.quick_ai_draft_event, draft.title),
                    subtitle = sub,
                    trailing = {
                        YoyoButton(
                            stringResource(if (added) R.string.quick_ai_added else R.string.quick_ai_confirm),
                            onConfirm,
                            enabled = !added,
                            variant = if (added) ButtonVariant.TEXT else ButtonVariant.FILLED,
                        )
                    },
                )
            }
            is AgentDraft.CourseProposal -> {
                val days = draft.weekdays.joinToString("/") { text.weekday(it) }
                val sub = listOfNotNull(
                    "$days ${text.time(draft.startTime)} – ${text.time(draft.endTime)}",
                    draft.location.takeIf { it.isNotBlank() },
                    stringResource(R.string.quick_ai_lead, draft.leadMinutes.toInt()),
                ).joinToString(" · ")
                YoyoListRow(
                    stringResource(R.string.quick_ai_draft_course, draft.name),
                    subtitle = sub,
                    trailing = {
                        YoyoButton(
                            stringResource(if (added) R.string.quick_ai_added else R.string.quick_ai_confirm),
                            onConfirm,
                            enabled = !added,
                            variant = if (added) ButtonVariant.TEXT else ButtonVariant.FILLED,
                        )
                    },
                )
            }
        }
    }
}
