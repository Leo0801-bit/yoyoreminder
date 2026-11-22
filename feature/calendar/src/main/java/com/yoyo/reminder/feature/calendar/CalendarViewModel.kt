package com.yoyo.reminder.feature.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.agenda.AgendaEntry
import com.yoyo.reminder.core.data.agenda.EventOccurrence
import com.yoyo.reminder.core.data.lunar.IcuLunarCalendar
import com.yoyo.reminder.core.data.lunar.LunarText
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.timetable.CourseStatus
import com.yoyo.reminder.core.domain.workday.DayKind
import com.yoyo.reminder.core.model.HolidayCategory
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

/** One cell of the month grid. [markers] are colours, at most three shown, the rest as "+N" (R35). */
data class DayCell(
    val date: LocalDate,
    val inMonth: Boolean,
    val kind: DayKind,
    val sub: String,
    val festival: Boolean,
    val markers: List<Int>,
    val movable: List<EventOccurrence>,
)

data class CalendarUiState(
    val month: YearMonth,
    val today: LocalDate,
    val lunarMonth: String = "",
    val cells: List<DayCell>? = null,
    val selected: LocalDate? = null,
    val dayEntries: List<AgendaEntry> = emptyList(),
) {
    val loading: Boolean get() = cells == null
}

@HiltViewModel
class CalendarViewModel @Inject constructor(
    private val repo: Repository,
    private val agenda: Agenda,
    private val events: EventActions,
) : ViewModel() {
    private val today: LocalDate get() = repo.time.now().atZone(repo.time.zone()).toLocalDate()
    private val month = MutableStateFlow(YearMonth.from(today))
    private val selected = MutableStateFlow<LocalDate?>(null)

    val state: StateFlow<CalendarUiState> = combine(repo.data, month, selected) { data, m, sel ->
        val t = today
        val base = CalendarUiState(m, t, selected = sel)
        if (data == null) return@combine base
        val zone = repo.time.zone()
        val first = m.atDay(1)
        val gridStart = first.minusDays((first.dayOfWeek.value - 1).toLong())
        val days = (0 until GRID_DAYS).map { gridStart.plusDays(it.toLong()) }
        val occ = agenda.eventOccurrences(data, days.first(), days.last(), zone).groupBy { it.startLocal.toLocalDate() }
        val classes = agenda.courseSchedule(data, days.first(), GRID_DAYS.toLong()).occurrences.filter { it.status == CourseStatus.SCHEDULED }.groupBy { it.dateLocal }
        val courseColor = data.courses.associate { it.id to it.color }
        val cells = days.map { d ->
            val festival = agenda.holidaysOn(d).firstOrNull { it.category != HolidayCategory.WORKDAY_SHIFT }
            val lunar = IcuLunarCalendar.fromSolar(d)
            val sub = festival?.name ?: if (lunar.day == 1) LunarText.month(lunar.month, lunar.leap) else LunarText.day(lunar.day)
            val dayEvents = occ[d].orEmpty()
            val markers = dayEvents.map { data.listColor(it.event.listId) } + classes[d].orEmpty().map { courseColor[it.courseId] ?: 0 }
            DayCell(d, YearMonth.from(d) == m, agenda.workdays.kindOf(d), sub, festival != null, markers, dayEvents.filter { !it.done })
        }
        val l = IcuLunarCalendar.fromSolar(m.atDay(MID_MONTH))
        base.copy(
            lunarMonth = LunarText.month(l.month, l.leap), cells = cells,
            dayEntries = sel?.let { d -> agenda.dayEntries(data, d, zone).sortedWith(compareBy({ !it.plan.allDay }, { it.plan.startLocal })) }.orEmpty(),
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), CalendarUiState(YearMonth.from(today), today))

    fun showMonth(m: YearMonth) { month.value = m }
    fun shift(months: Long) { month.value = month.value.plusMonths(months) }
    fun goToday() { month.value = YearMonth.from(today); selected.value = today }
    fun select(d: LocalDate?) { selected.value = d }

    /** Drop of a drag, or the non-gesture "改期" (R40): one-off events move, a series moves this occurrence only. */
    fun reschedule(o: EventOccurrence, to: LocalDate) = events.reschedule(o, to)

    companion object {
        const val GRID_DAYS = 42
        private const val MID_MONTH = 15
        private const val STOP_MS = 5_000L
    }
}
