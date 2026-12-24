package com.yoyo.reminder.feature.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.actions.HolidayActions
import com.yoyo.reminder.core.data.actions.ImportActions
import com.yoyo.reminder.core.data.actions.Undo
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.agenda.AgendaEntry
import com.yoyo.reminder.core.data.agenda.EventOccurrence
import com.yoyo.reminder.core.data.ai.ImportConfigStore
import com.yoyo.reminder.core.data.alarm.LoggedDelivery
import com.yoyo.reminder.core.data.lunar.IcuLunarCalendar
import com.yoyo.reminder.core.data.lunar.LunarText
import com.yoyo.reminder.core.data.platform.ReminderEngine
import com.yoyo.reminder.core.data.prefs.PrefsStore
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.delivery.MissedDetector
import com.yoyo.reminder.core.domain.home.PlanItem
import com.yoyo.reminder.core.domain.home.TodayPlan
import com.yoyo.reminder.core.domain.workday.DayKind
import com.yoyo.reminder.core.model.SaveState
import com.yoyo.reminder.core.model.time.TimeConstants
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import javax.inject.Inject

/** Single UiState object of the home page (PRD 1.1). [plan] is null while loading (skeleton, 22.5). */
data class TodayUiState(
    val today: LocalDate,
    val hour: Int = 12,
    val lunar: String = "",
    val dayKind: DayKind = DayKind.WORKDAY,
    val holidayName: String? = null,
    val plan: TodayPlan? = null,
    val entries: Map<PlanItem, AgendaEntry> = emptyMap(),
    val week: List<Pair<LocalDate, List<AgendaEntry>>> = emptyList(),
    val missed24h: List<LoggedDelivery> = emptyList(),
    /** The part of [missed24h] not seen yet (补课列表 opened or banner closed): only these keep the home banner up. */
    val missedUnseen: List<LoggedDelivery> = emptyList(),
    val showOnboarding: Boolean = false,
    val saveState: SaveState = SaveState.SAVED,
    val holidayDataFresh: Boolean = true,
) {
    val loading: Boolean get() = plan == null
}

@HiltViewModel
class TodayViewModel @Inject constructor(
    private val repo: Repository,
    private val agenda: Agenda,
    private val prefs: PrefsStore,
    private val engine: ReminderEngine,
    private val events: EventActions,
    private val holidays: HolidayActions,
    private val imports: ImportActions,
    private val importConfig: ImportConfigStore,
) : ViewModel() {
    private val refresh = MutableStateFlow(0)

    val state: StateFlow<TodayUiState> = combine(repo.data, prefs.prefs, engine.state, repo.saveState, refresh) { data, p, alarms, save, _ ->
        val now = repo.time.now()
        val zone = repo.time.zone()
        val nowLocal = now.atZone(zone).toLocalDateTime()
        val today = nowLocal.toLocalDate()
        val base = TodayUiState(today = today, hour = nowLocal.hour, saveState = save)
        if (data == null) return@combine base
        val (plan, byPlan) = agenda.todayPlan(data, today, zone)
        val week = (1L..WEEK_DAYS).map { today.plusDays(it) }.map { d -> d to agenda.dayEntries(data, d, zone).sortedWith(compareBy({ !it.plan.allDay }, { it.plan.startLocal })) }
        val windowStart = now.minus(Duration.ofHours(TimeConstants.MAKEUP_WINDOW_HOURS))
        val missed = alarms.logs.filter { MissedDetector.isMissed(it.log, now) && it.log.scheduledAt.isAfter(windowStart) }
        val lunar = IcuLunarCalendar.fromSolar(today).let { LunarText.full(it.month, it.day, it.leap) }
        base.copy(
            lunar = lunar, dayKind = agenda.workdays.kindOf(today), holidayName = agenda.workdays.holidayOn(today)?.name,
            plan = plan, entries = byPlan, week = week, missed24h = missed, missedUnseen = missed.filter { it.log.dedupeKey !in p.seenMissedKeys },
            showOnboarding = data.isEmptyForOnboarding && !p.onboardingDismissed,
            holidayDataFresh = agenda.workdays.hasDataFor(today.year),
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), TodayUiState(repo.time.now().atZone(repo.time.zone()).toLocalDate()))

    fun toggleDone(o: EventOccurrence) = events.toggleDone(o)
    fun postpone(o: EventOccurrence, by: Duration) = events.postpone(o, by)
    fun skip(o: EventOccurrence) = events.skip(o)
    fun delete(o: EventOccurrence): Undo = events.delete(listOf(o.event.id))
    fun undo(u: Undo): Boolean = events.undo(u)
    fun muteHoliday(key: String) = holidays.setMuted(key, true)
    fun enableHolidays() = holidays.oneClickEnable()
    fun dismissOnboarding() = viewModelScope.launch { prefs.dismissOnboarding() }

    /** Closing the banner marks every missed reminder of the window as seen; a later miss brings it back. */
    fun dismissMissedBanner() = viewModelScope.launch { prefs.markMissedSeen(MissedWindow.keys(engine, repo)) }
    fun retrySave() = repo.retrySave()

    /** Pull to refresh (22.4): re-plan alarms and sync any configured `.ics` subscriptions (unless offline basic mode). */
    fun refresh() {
        engine.requestRebuild("pull to refresh")
        refresh.value++
        if (!prefs.current.localBasicMode) {
            viewModelScope.launch {
                val added = imports.syncAllSubscriptions(importConfig)
                if (added > 0) engine.requestRebuild("ics subscription pull refresh")
            }
        }
    }

    companion object {
        const val WEEK_DAYS = 7L
        private const val STOP_TIMEOUT_MS = 5_000L
    }
}

/** Missed-reminder list (补课列表, R34): everything the DeliveryLog marks as missed, newest first, paged. */
@HiltViewModel
class MakeupViewModel @Inject constructor(
    private val repo: Repository,
    engine: ReminderEngine,
    private val events: EventActions,
    private val agenda: Agenda,
    prefs: PrefsStore,
) : ViewModel() {
    init {
        // Opening the list counts as having seen what was missed: the home banner folds away (R34).
        viewModelScope.launch { prefs.markMissedSeen(MissedWindow.keys(engine, repo)) }
    }

    val pageSize = PAGE
    val zone: java.time.ZoneId get() = repo.time.zone()
    val missed: StateFlow<List<LoggedDelivery>> = engine.state.combine(repo.data) { s, _ ->
        val now = repo.time.now()
        s.logs.filter { MissedDetector.isMissed(it.log, now) }.sortedByDescending { it.log.scheduledAt }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    /** "补做完成" marks just that occurrence done (R34); other sources only get acknowledged by opening. */
    fun complete(item: LoggedDelivery) {
        val d = repo.data.value ?: return
        val e = d.events.firstOrNull { it.id == item.sourceId } ?: return
        val occ = item.occurrenceLocal ?: return
        val o = agenda.eventOccurrences(d, occ.toLocalDate(), occ.toLocalDate(), repo.time.zone(), listOf(e)).firstOrNull { it.originalLocal == occ } ?: return
        if (!o.done) events.toggleDone(o)
    }

    companion object {
        private const val PAGE = 30
        private const val STOP_TIMEOUT_MS = 5_000L
    }
}

/** Missed reminders inside the home banner's window (the last 24 hours), by dedupe key. */
internal object MissedWindow {
    fun keys(engine: ReminderEngine, repo: Repository): Set<String> {
        val now = repo.time.now()
        val start = now.minus(Duration.ofHours(TimeConstants.MAKEUP_WINDOW_HOURS))
        return engine.state.value.logs.filter { MissedDetector.isMissed(it.log, now) && it.log.scheduledAt.isAfter(start) }.map { it.log.dedupeKey }.toSet()
    }
}
