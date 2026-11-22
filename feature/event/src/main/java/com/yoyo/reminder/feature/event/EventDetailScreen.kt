package com.yoyo.reminder.feature.event

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.actions.Undo
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.agenda.EventOccurrence
import com.yoyo.reminder.core.data.alarm.LoggedDelivery
import com.yoyo.reminder.core.data.lunar.LunarText
import com.yoyo.reminder.core.data.platform.ReminderEngine
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.delivery.MissedDetector
import com.yoyo.reminder.core.model.AckType
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.model.Tag
import com.yoyo.reminder.core.ui.component.ButtonEmphasis
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.LocalAppScope
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoBadge
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoSkeletonList
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.component.undoBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.DateText
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject

data class DetailUiState(
    val loading: Boolean = true,
    val event: Event? = null,
    val deleted: Boolean = false,
    val occurrence: EventOccurrence? = null,
    val listName: String = "",
    val tags: List<Tag> = emptyList(),
    val specs: List<ReminderSpec> = emptyList(),
    val next: List<LocalDateTime> = emptyList(),
    val records: List<LoggedDelivery> = emptyList(),
    val today: LocalDate = LocalDate.MIN,
    val zone: ZoneId = ZoneId.of("UTC"),
)

@HiltViewModel
class EventDetailViewModel @Inject constructor(
    handle: SavedStateHandle,
    private val repo: Repository,
    private val agenda: Agenda,
    private val actions: EventActions,
    engine: ReminderEngine,
) : ViewModel() {
    val id: String = handle.get<String>("id").orEmpty()
    private val occ: LocalDateTime? = handle.get<String>("occ")?.takeIf { it.isNotBlank() }?.let(LocalDateTime::parse)

    val state: StateFlow<DetailUiState> = combine(repo.data, engine.state) { d, alarms ->
        if (d == null) return@combine DetailUiState()
        val zone = repo.time.zone()
        val now = repo.time.now().atZone(zone).toLocalDateTime()
        val e = d.events.firstOrNull { it.id == id }
        if (e == null || e.deleted) return@combine DetailUiState(loading = false, event = e, deleted = true)
        val occurrence = occ?.let { o -> agenda.eventOccurrences(d, o.toLocalDate().minusDays(1), o.toLocalDate().plusDays(DAYS_AROUND), zone, listOf(e)).firstOrNull { it.originalLocal == o } }
            ?: agenda.nextOccurrence(d, e, now, zone)
        val next = agenda.preview(e, now, zone, NEXT_COUNT).getOrDefault(emptyList())
        DetailUiState(
            loading = false, event = e, occurrence = occurrence, listName = d.listName(e.listId), tags = d.tagsOf(e.id), specs = d.specsOf(e.id), next = next,
            records = alarms.logs.filter { it.sourceType == SourceType.EVENT && it.sourceId == e.id }.sortedByDescending { it.log.scheduledAt }.take(MAX_RECORDS),
            today = now.toLocalDate(), zone = zone,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), DetailUiState())

    fun toggleDone(o: EventOccurrence) = actions.toggleDone(o)
    fun postpone(o: EventOccurrence) = actions.postpone(o, Duration.ofDays(1))
    fun skip(o: EventOccurrence) = actions.skip(o)
    fun endRepeat(e: Event, o: EventOccurrence): Undo? = actions.endRepeat(e, o.originalLocal)
    fun delete(e: Event): Undo = actions.delete(listOf(e.id))
    fun undo(u: Undo) = actions.undo(u)

    companion object {
        private const val DAYS_AROUND = 8L
        private const val NEXT_COUNT = 3
        private const val MAX_RECORDS = 20
        private const val STOP_MS = 5_000L
    }
}

/** Event detail (page 4); on wide screens it is shown in the right pane (R42) by the app shell. */
@Composable
fun EventDetailScreen(vm: EventDetailViewModel = hiltViewModel(), onClose: (() -> Unit)? = null) {
    val s by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val text = dateText()
    val snackbar = LocalSnackbar.current
    val appScope = LocalAppScope.current
    val close = onClose ?: nav::back
    val msgDeleted = stringResource(R.string.ev_deleted, "%s")
    val msgEnded = stringResource(R.string.det_end_repeat_done)
    val undoLabel = stringResource(com.yoyo.reminder.core.ui.R.string.ui_undo)
    val e = s.event
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.ev_detail), onBack = close) {
            if (e != null && !s.deleted) {
                IconButton(onClick = { nav.open(Routes.eventEdit(e.id, null, s.occurrence?.takeIf { e.ruleKind != RuleKind.NONE }?.originalLocal)) }) {
                    Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.det_edit))
                }
                IconButton(onClick = {
                    val u = vm.delete(e)
                    close()
                    appScope.launch { if (snackbar.undoBar(msgDeleted.replace("%s", e.title), undoLabel)) vm.undo(u) }
                }) { Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(com.yoyo.reminder.core.ui.R.string.ui_delete)) }
            }
        }
        when {
            s.loading -> YoyoSkeletonList(modifier = Modifier.padding(YoyoTheme.spacing.l))
            s.deleted || e == null -> YoyoEmptyState(stringResource(R.string.det_deleted)) {
                YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_back), close, variant = ButtonVariant.OUTLINED)
            }
            else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(YoyoTheme.spacing.l), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
                // Full title, no truncation on the detail page (R35).
                Text(e.title, style = YoyoTheme.type.title, color = YoyoTheme.colors.textPrimary)
                if (s.tags.isNotEmpty()) YoyoChipFlow { s.tags.forEach { YoyoBadge(it.name) } }
                YoyoCard {
                    YoyoListRow(stringResource(R.string.det_time), subtitle = timeText(e, s.occurrence, text, s.today))
                    YoyoDivider()
                    YoyoListRow(stringResource(R.string.det_repeat), subtitle = ruleText(e))
                    YoyoDivider()
                    YoyoListRow(stringResource(R.string.det_list), subtitle = s.listName)
                    YoyoDivider()
                    YoyoListRow(stringResource(R.string.det_reminders), subtitle = s.specs.joinToString("、") { sp ->
                        sp.offsetMinutes?.let(text::offset) ?: sp.absoluteAt?.atZone(s.zone)?.toLocalDateTime()?.let { "${text.md(it.toLocalDate())} ${text.time(it)}" }.orEmpty()
                    }.ifEmpty { "—" })
                    if (e.note.isNotBlank()) {
                        YoyoDivider()
                        YoyoListRow(stringResource(R.string.det_note), subtitle = e.note)
                    }
                }
                s.occurrence?.let { o ->
                    YoyoChipFlow {
                        YoyoButton(stringResource(if (o.done) R.string.det_uncomplete else R.string.det_complete), { vm.toggleDone(o) })
                        YoyoButton(stringResource(R.string.det_postpone), { vm.postpone(o) }, variant = ButtonVariant.OUTLINED)
                        if (e.ruleKind != RuleKind.NONE) YoyoButton(stringResource(R.string.det_skip), { vm.skip(o) }, variant = ButtonVariant.OUTLINED)
                        if (e.ruleKind == RuleKind.RRULE) YoyoButton(stringResource(R.string.det_end_repeat), {
                            val u = vm.endRepeat(e, o)
                            if (u != null) appScope.launch { if (snackbar.undoBar(msgEnded, undoLabel)) vm.undo(u) }
                        }, variant = ButtonVariant.TEXT, emphasis = ButtonEmphasis.DANGER)
                    }
                }
                if (s.next.isNotEmpty()) {
                    YoyoSectionHeader(stringResource(R.string.det_next))
                    YoyoCard {
                        s.next.forEach { t ->
                            val l = com.yoyo.reminder.core.data.lunar.IcuLunarCalendar.fromSolar(t.toLocalDate())
                            YoyoListRow(text.relativeDay(t.toLocalDate(), s.today), subtitle = (if (e.allDay || e.startLocal == null) "" else text.time(t) + " · ") + LunarText.full(l.month, l.day, l.leap))
                        }
                    }
                }
                YoyoSectionHeader(stringResource(R.string.det_records))
                YoyoCard {
                    if (s.records.isEmpty()) YoyoListRow(stringResource(R.string.det_records_empty), muted = true)
                    s.records.forEachIndexed { i, r -> if (i > 0) YoyoDivider(); RecordRow(r, text, s.zone) }
                }
                Spacer(Modifier.height(YoyoTheme.spacing.xxl))
            }
        }
    }
}

@Composable
private fun RecordRow(r: LoggedDelivery, text: DateText, zone: ZoneId) {
    val l = r.log
    val at = l.scheduledAt.atZone(zone).toLocalDateTime()
    val status = stringResource(
        when {
            l.ackType == AckType.COMPLETED -> R.string.det_status_completed
            l.ackType == AckType.SNOOZED -> R.string.det_status_snoozed
            l.ackType == AckType.OPENED -> R.string.det_status_opened
            l.ackType == AckType.DISMISSED -> R.string.det_status_dismissed
            l.firedAt == null -> R.string.det_status_not_fired
            MissedDetector.isMissed(l, l.scheduledAt.plus(Duration.ofDays(1))) -> R.string.det_status_missed
            else -> R.string.det_status_delivered
        },
    )
    val late = l.firedAt?.let { Duration.between(l.scheduledAt, it).seconds }
    YoyoListRow(
        stringResource(R.string.det_record_line, "${text.md(at.toLocalDate())} ${text.time(at)}", status),
        subtitle = late?.let { stringResource(R.string.det_late, it.toInt()) },
    )
}

@Composable
private fun timeText(e: Event, o: EventOccurrence?, text: DateText, today: LocalDate): String {
    val start = o?.startLocal ?: e.startLocal ?: e.dueDateLocal?.atStartOfDay() ?: return stringResource(R.string.det_no_time)
    val day = text.relativeDay(start.toLocalDate(), today)
    return if (e.allDay || e.startLocal == null) stringResource(R.string.det_all_day, day)
    else "$day ${text.time(start)}" + (e.endLocal?.let { " – ${text.time(it)}" } ?: "")
}

@Composable
fun ruleText(e: Event): String = when (e.ruleKind) {
    RuleKind.NONE -> stringResource(R.string.rep_none)
    RuleKind.WORKDAYS_ONLY -> stringResource(R.string.rep_workdays)
    RuleKind.LAST_WORKDAY_OF_MONTH -> stringResource(R.string.rep_last_workday)
    RuleKind.LUNAR_YEARLY -> stringResource(R.string.rep_lunar) + (e.lunarAnchor?.let { " " + LunarText.full(it.month, it.day, it.isLeapMonth) } ?: "")
    RuleKind.RRULE -> {
        val f = EventForm.from(e, emptyList(), emptySet(), ZoneId.of("UTC"), LocalDate.MIN)
        val base = stringResource(
            when (f.repeat) {
                RepeatKind.DAILY -> R.string.rep_daily
                RepeatKind.EVERY_N_DAYS -> R.string.rep_every_n_days
                RepeatKind.WEEKLY -> R.string.rep_weekly
                RepeatKind.MONTHLY_DAY -> R.string.rep_monthly_day
                RepeatKind.MONTHLY_LAST -> R.string.rep_monthly_last
                RepeatKind.YEARLY -> R.string.rep_yearly
                else -> R.string.rep_custom
            },
        )
        val text = dateText()
        when (f.repeat) {
            RepeatKind.EVERY_N_DAYS -> base.replace("N", f.interval.toString())
            RepeatKind.WEEKLY -> base + " " + f.weekdays.sorted().joinToString("、") { text.weekdayShort(it) }
            RepeatKind.MONTHLY_DAY -> base.replace("N", (e.startLocal?.dayOfMonth ?: 1).toString())
            else -> base
        }
    }
}
