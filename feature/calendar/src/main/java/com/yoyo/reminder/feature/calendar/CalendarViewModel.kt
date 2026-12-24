package com.yoyo.reminder.feature.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.agenda.AgendaEntry
import com.yoyo.reminder.core.data.agenda.EventOccurrence
import com.yoyo.reminder.core.data.lunar.IcuLunarCalendar
import com.yoyo.reminder.core.data.lunar.LunarText
import com.yoyo.reminder.core.data.prefs.PrefsStore
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.holiday.HolidayOccurrence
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
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs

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

/**
 * One festival in the "近期节日" list under the month: [legal] when it is (part of) a statutory day off, [lunar] the
 * lunar date of [date], [days] from today (0 = today).
 */
data class UpcomingHoliday(
    val name: String,
    val date: LocalDate,
    val category: HolidayCategory,
    val legal: Boolean,
    val lunar: String,
    val days: Long,
)

data class CalendarUiState(
    val month: YearMonth,
    val today: LocalDate,
    val lunarMonth: String = "",
    val cells: List<DayCell>? = null,
    val selected: LocalDate? = null,
    val dayEntries: List<AgendaEntry> = emptyList(),
    val upcoming: List<UpcomingHoliday> = emptyList(),
    val weekStart: DayOfWeek = DayOfWeek.MONDAY,
) {
    val loading: Boolean get() = cells == null
}

@HiltViewModel
class CalendarViewModel @Inject constructor(
    private val repo: Repository,
    private val agenda: Agenda,
    private val events: EventActions,
    private val prefs: PrefsStore,
) : ViewModel() {
    private val today: LocalDate get() = repo.time.now().atZone(repo.time.zone()).toLocalDate()
    private val month = MutableStateFlow(YearMonth.from(today))
    private val selected = MutableStateFlow<LocalDate?>(null)

    val state: StateFlow<CalendarUiState> = combine(repo.data, month, selected, prefs.prefs) { data, m, sel, p ->
        val t = today
        val locale = Locale.getDefault()
        val weekStart = p.effectiveWeekStart(locale)
        val chinaFeatures = p.effectiveChinaFeatures(locale)
        val base = CalendarUiState(m, t, selected = sel, weekStart = weekStart)
        if (data == null) return@combine base
        val zone = repo.time.zone()
        val first = m.atDay(1)
        val offset = (first.dayOfWeek.value - weekStart.value + 7) % 7
        val gridStart = first.minusDays(offset.toLong())
        val days = (0 until GRID_DAYS).map { gridStart.plusDays(it.toLong()) }
        val occ = agenda.eventOccurrences(data, days.first(), days.last(), zone).groupBy { it.startLocal.toLocalDate() }
        val classes = agenda.courseSchedule(data, days.first(), GRID_DAYS.toLong()).occurrences.filter { it.status == CourseStatus.SCHEDULED }.groupBy { it.dateLocal }
        val courseColor = data.courses.associate { it.id to it.color }
        val cells = days.map { d ->
            val festival = agenda.holidaysOn(d).firstOrNull {
                it.category != HolidayCategory.WORKDAY_SHIFT && (chinaFeatures || it.category == HolidayCategory.SOLAR)
            }
            val sub = if (chinaFeatures) {
                val lunar = IcuLunarCalendar.fromSolar(d)
                festival?.name ?: if (lunar.day == 1) LunarText.month(lunar.month, lunar.leap) else LunarText.day(lunar.day)
            } else {
                ""
            }
            val kind = if (chinaFeatures) {
                agenda.workdays.kindOf(d)
            } else {
                if (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) DayKind.WEEKEND else DayKind.WORKDAY
            }
            val dayEvents = occ[d].orEmpty()
            val markers = dayEvents.map { data.listColor(it.event.listId) } + classes[d].orEmpty().map { courseColor[it.courseId] ?: 0 }
            DayCell(d, YearMonth.from(d) == m, kind, sub, festival != null && chinaFeatures, markers, dayEvents.filter { !it.done })
        }
        val l = IcuLunarCalendar.fromSolar(m.atDay(MID_MONTH))
        val holidays = if (chinaFeatures) upcomingHolidays(agenda.holidaysOf(t.year) + agenda.holidaysOf(t.year + 1), t) else emptyList()
        base.copy(
            lunarMonth = if (chinaFeatures) LunarText.month(l.month, l.leap) else "", cells = cells,
            upcoming = holidays,
            dayEntries = sel?.let { d -> agenda.dayEntries(data, d, zone).sortedWith(compareBy({ !it.plan.allDay }, { it.plan.startLocal })) }.orEmpty(),
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), CalendarUiState(YearMonth.from(today), today))

    fun showMonth(m: YearMonth) { month.value = m }
    fun shift(months: Long) { month.value = month.value.plusMonths(months) }
    fun goToday() { month.value = YearMonth.from(today); selected.value = today }
    fun select(d: LocalDate?) { selected.value = d }

    /** A festival tapped in the list: its month comes into view and its day opens. */
    fun focus(d: LocalDate) {
        month.value = YearMonth.from(d)
        selected.value = d
    }

    /** Drop of a drag, or the non-gesture "改期" (R40): one-off events move, a series moves this occurrence only. */
    fun reschedule(o: EventOccurrence, to: LocalDate) = events.reschedule(o, to)

    companion object {
        const val GRID_DAYS = 42
        const val UPCOMING_COUNT = 5
        private const val MERGE_DAYS = 10L

        /**
         * The next [count] festivals from [today] (solar terms and shifted workdays left out). A legal holiday and the
         * festival it is named after (春节 period from 除夕, 春节 on 正月初一) are one entry: the festival's own date,
         * marked as a day off.
         */
        fun upcomingHolidays(items: List<HolidayOccurrence>, today: LocalDate, count: Int = UPCOMING_COUNT): List<UpcomingHoliday> {
            val picked = ArrayList<Pair<HolidayOccurrence, Boolean>>()
            items.asSequence()
                .filter { it.category != HolidayCategory.WORKDAY_SHIFT && it.category != HolidayCategory.SOLAR_TERM }
                .filter { !it.dateLocal.isBefore(today.minusDays(MERGE_DAYS)) }
                .sortedWith(compareBy({ it.dateLocal }, { it.category }))
                .forEach { h ->
                    val i = picked.indexOfFirst { (p, _) ->
                        p.name == h.name && abs(ChronoUnit.DAYS.between(p.dateLocal, h.dateLocal)) <= MERGE_DAYS
                    }
                    when {
                        i < 0 -> picked += h to (h.category == HolidayCategory.LEGAL)
                        // The festival's own date wins over the first day of the legal period.
                        h.category != HolidayCategory.LEGAL -> picked[i] = h to true
                        else -> picked[i] = picked[i].first to true
                    }
                }
            return picked.asSequence()
                .filter { (h, _) -> !h.dateLocal.isBefore(today) }
                .take(count)
                .map { (h, legal) ->
                    val l = IcuLunarCalendar.fromSolar(h.dateLocal)
                    val lunar = LunarText.full(l.month, l.day, l.leap)
                    UpcomingHoliday(h.name, h.dateLocal, h.category, legal, lunar, ChronoUnit.DAYS.between(today, h.dateLocal))
                }
                .toList()
        }
        private const val MID_MONTH = 15
        private const val STOP_MS = 5_000L
    }
}
