package com.yoyo.reminder.feature.event

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.EditScope
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.actions.Undo
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.draft.DraftStore
import com.yoyo.reminder.core.data.lunar.IcuLunarCalendar
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.data.model.INBOX_ID
import com.yoyo.reminder.core.data.prefs.PrefsStore
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.lunar.LunarDate
import com.yoyo.reminder.core.domain.lunar.LunarYearlyRule
import com.yoyo.reminder.core.domain.reminder.MAX_REMINDERS_PER_EVENT
import com.yoyo.reminder.core.domain.sync.SingleFlight
import com.yoyo.reminder.core.domain.validation.FieldLimits
import com.yoyo.reminder.core.domain.validation.LimitedField
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.LunarAnchor
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.Tag
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import javax.inject.Inject

val IcuLunarOf = LunarOf { d -> IcuLunarCalendar.fromSolar(d).let { LunarAnchor(it.month, it.day, it.leap) } }

data class EditUiState(
    val loading: Boolean = true,
    val isNew: Boolean = true,
    val form: EventForm? = null,
    val original: Event? = null,
    /** Set when the editor was opened on one occurrence of a series; saving then asks for the scope (R2.5). */
    val occurrence: LocalDateTime? = null,
    val lists: List<com.yoyo.reminder.core.model.EventList> = emptyList(),
    val tags: List<Tag> = emptyList(),
    val preview: Result<List<LocalDateTime>>? = null,
    val skippedLunarYears: List<Int> = emptyList(),
    val draftRestored: Boolean = false,
    val saving: Boolean = false,
    val allDayAnchor: java.time.LocalTime = java.time.LocalTime.of(9, 0),
    val today: LocalDate = LocalDate.MIN,
) {
    val titleCheck get() = FieldLimits.check(LimitedField.EVENT_TITLE, form?.title.orEmpty())
    val noteCheck get() = FieldLimits.check(LimitedField.EVENT_NOTE, form?.note.orEmpty())
    val canSave: Boolean get() = form != null && titleCheck.ok && noteCheck.ok && preview?.isFailure != true && !saving
    val asksScope: Boolean get() = occurrence != null && original != null && original.ruleKind != RuleKind.NONE
}

sealed interface EditEvent {
    data class Saved(val title: String, val isNew: Boolean, val undo: Undo, val needsExactAlarm: Boolean, val asksNotifications: Boolean) : EditEvent
    data object SaveFailed : EditEvent
    data class Deleted(val title: String, val undo: Undo) : EditEvent
}

@OptIn(FlowPreview::class)
@HiltViewModel
class EventEditViewModel @Inject constructor(
    handle: SavedStateHandle,
    private val repo: Repository,
    private val agenda: Agenda,
    private val actions: EventActions,
    private val drafts: DraftStore,
    private val prefs: PrefsStore,
) : ViewModel() {
    private val id: String? = handle.get<String>("id")?.takeIf { it.isNotBlank() }
    private val date: LocalDate? = handle.get<String>("date")?.takeIf { it.isNotBlank() }?.let(LocalDate::parse)
    private val occ: LocalDateTime? = handle.get<String>("occ")?.takeIf { it.isNotBlank() }?.let(LocalDateTime::parse)
    private val singleFlight = SingleFlight()
    private var initial: EventForm? = null

    private val _state = MutableStateFlow(EditUiState())
    val state: StateFlow<EditUiState> = _state.asStateFlow()
    private val _events = Channel<EditEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val today get() = repo.time.now().atZone(repo.time.zone()).toLocalDate()
    private val zone get() = repo.time.zone()

    init {
        viewModelScope.launch {
            val d = repo.await()
            val existing = id?.let { i -> d.events.firstOrNull { it.id == i && !it.deleted } }
            val base = existing?.let { e ->
                EventForm.from(e, d.specsOf(e.id), d.eventTags.filter { it.eventId == e.id }.map { it.tagId }.toSet(), zone, today)
                    .let { f -> if (occ != null && e.ruleKind != RuleKind.NONE) f.copy(date = occ.toLocalDate(), time = if (f.mode == DateMode.TIMED) occ.toLocalTime() else f.time) else f }
            } ?: newForm(d)
            initial = base
            val form = drafts.load(d.namespace, DraftStore.FORM_EVENT_EDIT)?.let(EventForm::fromJson)?.takeIf { it.id == base.id && it != base }
            val quick = if (existing == null) drafts.load(d.namespace, DraftStore.FORM_QUICK_CREATE)?.let(EventForm::fromJson) else null
            if (quick != null) drafts.clear(d.namespace, DraftStore.FORM_QUICK_CREATE)
            val start = form ?: quick?.copy(id = base.id) ?: base
            _state.value = EditUiState(
                loading = false, isNew = existing == null, form = start, original = existing, occurrence = occ.takeIf { existing != null },
                lists = d.visibleLists, tags = d.tags, draftRestored = form != null, allDayAnchor = prefs.current.allDayAnchor, today = today,
            )
            refreshPreview()
            // R33: a draft within 300 ms of every change.
            _state.drop(1).debounce(DraftStore.DEBOUNCE_MS).collect { s ->
                val f = s.form ?: return@collect
                if (f != initial) drafts.save(d.namespace, DraftStore.FORM_EVENT_EDIT, f.toJson())
            }
        }
    }

    private fun newForm(d: AppData): EventForm {
        val draft = actions.newDraft(d.namespace, date ?: today, repo.time.now().atZone(zone).toLocalDateTime())
        return EventForm(
            id = draft.id, listId = INBOX_ID, date = date ?: today,
            time = draft.startLocal?.toLocalTime() ?: java.time.LocalTime.of(EventForm.DEFAULT_HOUR, 0),
        )
    }

    val isDirty: Boolean get() = _state.value.form != initial

    fun update(change: (EventForm) -> EventForm) {
        val f = _state.value.form ?: return
        _state.value = _state.value.copy(form = change(f))
        refreshPreview()
    }

    fun toggleOffset(minutes: Long) = update { f ->
        if (minutes in f.offsets) f.copy(offsets = f.offsets - minutes)
        else if (f.reminderCount < MAX_REMINDERS_PER_EVENT) f.copy(offsets = (f.offsets + minutes).sorted()) else f
    }

    fun addAbsolute(at: LocalDateTime) = update { f -> if (f.reminderCount < MAX_REMINDERS_PER_EVENT) f.copy(absolutes = f.absolutes + at) else f }
    fun removeAbsolute(at: LocalDateTime) = update { f -> f.copy(absolutes = f.absolutes - at) }

    fun createTag(name: String, color: Int) {
        if (name.isBlank()) return
        val tag = actions.createTag(name, color)
        _state.value = _state.value.copy(tags = _state.value.tags + tag)
        update { it.copy(tagIds = it.tagIds + tag.id) }
    }

    private fun refreshPreview() {
        val s = _state.value
        val f = s.form ?: return
        if (f.mode == DateMode.NONE) {
            _state.value = s.copy(preview = null, skippedLunarYears = emptyList())
            return
        }
        val base = s.original ?: actions.newDraft(repo.namespace, f.date, repo.time.now().atZone(zone).toLocalDateTime()).copy(id = f.id)
        val event = f.toEvent(base, IcuLunarOf)
        val preview = agenda.preview(event, today.atStartOfDay(), zone)
        val skipped = event.lunarAnchor?.takeIf { it.isLeapMonth }?.let { a ->
            LunarYearlyRule(IcuLunarCalendar).occurrences(today.year, LUNAR_PREVIEW_YEARS, LunarDate(a.month, a.day, true), a.leapPolicy).second
        }.orEmpty()
        _state.value = _state.value.copy(preview = preview, skippedLunarYears = skipped)
    }

    /** Saves with single-flight protection (R38: repeated taps never create duplicates). */
    fun save(scope: EditScope = EditScope.WHOLE_SERIES) {
        val s = _state.value
        val f = s.form ?: return
        if (!s.canSave || !singleFlight.tryBegin(f.id)) return
        _state.value = s.copy(saving = true)
        viewModelScope.launch {
            try {
                val d = repo.await()
                val base = s.original ?: actions.newDraft(d.namespace, f.date, repo.time.now().atZone(zone).toLocalDateTime()).copy(id = f.id)
                val event = f.toEvent(base, IcuLunarOf)
                val reminders = f.reminders(zone)
                val undo = if (s.asksScope) actions.saveOccurrence(s.original!!, s.occurrence!!, event, reminders, scope, f.tagIds) else actions.save(event, reminders, f.tagIds)
                drafts.clear(d.namespace, DraftStore.FORM_EVENT_EDIT)
                initial = f
                val timed = f.mode != DateMode.NONE && reminders.isNotEmpty()
                _events.send(EditEvent.Saved(event.title, s.isNew, undo, needsExactAlarm = timed && f.alertMode == AlertMode.ALARM, asksNotifications = timed))
            } catch (e: IllegalArgumentException) {
                _events.send(EditEvent.SaveFailed)
            } finally {
                singleFlight.end(f.id)
                _state.value = _state.value.copy(saving = false)
            }
        }
    }

    fun delete() {
        val e = _state.value.original ?: return
        val undo = actions.delete(listOf(e.id))
        viewModelScope.launch {
            drafts.clear(repo.namespace, DraftStore.FORM_EVENT_EDIT)
            _events.send(EditEvent.Deleted(e.title, undo))
        }
    }

    fun undo(u: Undo): Boolean = actions.undo(u)

    /** Leaving with changes keeps the draft (it is already saved); leaving without changes drops any stale draft. */
    fun leave() {
        if (!isDirty) viewModelScope.launch { drafts.clear(repo.namespace, DraftStore.FORM_EVENT_EDIT) }
    }

    companion object {
        private const val LUNAR_PREVIEW_YEARS = 10
    }
}
