package com.yoyo.reminder.feature.event

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.draft.DraftStore
import com.yoyo.reminder.core.data.model.INBOX_ID
import com.yoyo.reminder.core.data.platform.PlatformHealth
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.compliance.PermissionPlanner
import com.yoyo.reminder.core.domain.compliance.PermissionTrigger
import com.yoyo.reminder.core.domain.sync.SingleFlight
import com.yoyo.reminder.core.domain.validation.FieldLimits
import com.yoyo.reminder.core.domain.validation.LimitedField
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.LocalAppScope
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoSheet
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.undoBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject

@HiltViewModel
class QuickCreateViewModel @Inject constructor(
    private val repo: Repository,
    private val actions: EventActions,
    private val drafts: DraftStore,
) : ViewModel() {
    private val singleFlight = SingleFlight()
    private val _form = MutableStateFlow<EventForm?>(null)
    val form = _form.asStateFlow()
    val today: LocalDate get() = repo.time.now().atZone(repo.time.zone()).toLocalDate()

    fun start(date: LocalDate?) {
        if (_form.value != null) return
        val now = repo.time.now().atZone(repo.time.zone()).toLocalDateTime()
        val draft = actions.newDraft(repo.namespace, date ?: today, now)
        _form.value = EventForm(
            id = draft.id, listId = INBOX_ID, date = date ?: today,
            time = draft.startLocal?.toLocalTime() ?: LocalTime.of(EventForm.DEFAULT_HOUR, 0),
        )
    }

    fun update(change: (EventForm) -> EventForm) { _form.value = _form.value?.let(change) }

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
        }
    }

    /** "更多设置": hand the content to the full editor through the quick-create draft (R33). */
    fun expand(onReady: (LocalDate) -> Unit) {
        val f = _form.value ?: return
        viewModelScope.launch {
            drafts.save(repo.namespace, DraftStore.FORM_QUICK_CREATE, f.toJson())
            _form.value = null
            onReady(f.date)
        }
    }

    fun discard() { _form.value = null }

    /** Works after the sheet closed: the undo goes through the singleton EventActions. */
    fun undo(u: com.yoyo.reminder.core.data.actions.Undo) = actions.undo(u)
}

/** Quick create (page 6): title + time + reminder in a bottom sheet; "更多设置" opens the full editor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickCreateSheet(date: LocalDate?, onDismiss: () -> Unit, vm: QuickCreateViewModel = hiltViewModel()) {
    LaunchedEffect(date) { vm.start(date) }
    val f by vm.form.collectAsStateWithLifecycle()
    val form = f ?: return
    val nav = LocalNavigator.current
    val text = dateText()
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
        if (form.title.isNotBlank()) confirmClose = true else { vm.discard(); onDismiss() }
    }

    YoyoSheet(onDismiss = ::close) {
        Text(stringResource(R.string.quick_title), style = YoyoTheme.type.subtitle, color = YoyoTheme.colors.textPrimary)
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
    if (pickTime) {
        val state = rememberTimePickerState(form.time.hour, form.time.minute, is24Hour = true)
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
