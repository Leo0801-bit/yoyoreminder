package com.yoyo.reminder.feature.timetable

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.CourseActions
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.data.platform.ReminderEngine
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.timetable.CourseOccurrence
import com.yoyo.reminder.core.domain.timetable.CourseSchedule
import com.yoyo.reminder.core.domain.timetable.CourseScheduler
import com.yoyo.reminder.core.domain.timetable.weekOf
import com.yoyo.reminder.core.domain.workday.DayKind
import com.yoyo.reminder.core.model.CourseSlot
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject

/** A course occurrence placed in its day column; overlapping ones share the column side by side (R35). */
data class Placed(val occ: CourseOccurrence, val lane: Int, val lanes: Int)

data class TimetableUiState(
    val loading: Boolean = true,
    val data: AppData? = null,
    val monday: LocalDate = LocalDate.MIN,
    val today: LocalDate = LocalDate.MIN,
    val week: Int? = null,
    val schedule: CourseSchedule? = null,
    val placed: Map<LocalDate, List<Placed>> = emptyMap(),
    val dayKinds: Map<LocalDate, DayKind> = emptyMap(),
    val conflicts: List<Pair<CourseSlot, CourseSlot>> = emptyList(),
)

@HiltViewModel
class TimetableViewModel @Inject constructor(
    private val repo: Repository,
    private val agenda: Agenda,
    private val courses: CourseActions,
    private val engine: ReminderEngine,
) : ViewModel() {
    private val today get() = repo.time.now().atZone(repo.time.zone()).toLocalDate()
    private val monday = MutableStateFlow(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))
    private val tick = MutableStateFlow(0)

    val state: StateFlow<TimetableUiState> = combine(repo.data, monday, tick) { d, mon, _ ->
        if (d == null) TimetableUiState(monday = mon, today = today) else build(d, mon)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), TimetableUiState())

    /** Monday of the week that contains today: page 0 of the week pager is counted from it. */
    val thisMonday: LocalDate get() = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** Monday of the week shown now (kept when the page is recreated). */
    val shownMonday: LocalDate get() = monday.value

    /** The week pager settled on another week: header, conflicts and day choices follow it. */
    fun setMonday(mon: LocalDate) {
        monday.value = mon
    }

    /** A neighbouring week for the pager, computed off the main thread so swiping never waits on it. */
    suspend fun weekState(d: AppData, mon: LocalDate): TimetableUiState = withContext(Dispatchers.Default) { build(d, mon) }

    private fun build(d: AppData, mon: LocalDate): TimetableUiState {
        val semester = d.semester
        val schedule = agenda.courseSchedule(d, mon, DAYS_PER_WEEK.toLong())
        val placed = schedule.occurrences.groupBy { it.dateLocal }.mapValues { (_, list) -> lanes(list) }
        return TimetableUiState(
            loading = false, data = d, monday = mon, today = today, week = semester?.weekOf(mon),
            schedule = schedule, placed = placed,
            dayKinds = (0 until DAYS_PER_WEEK).associate { mon.plusDays(it.toLong()).let { day -> day to agenda.workdays.kindOf(day) } },
            conflicts = semester?.let { CourseScheduler.conflicts(d.semesterSlots, it.totalWeeks) }.orEmpty(),
        )
    }

    /** Greedy lane assignment so clashing classes are drawn next to each other instead of on top. */
    private fun lanes(list: List<CourseOccurrence>): List<Placed> {
        val sorted = list.sortedWith(compareBy({ it.sections.first }, { it.courseId }))
        val laneEnds = mutableListOf<Int>()
        val assigned = sorted.map { o ->
            val lane = laneEnds.indexOfFirst { it < o.sections.first }.let { if (it == -1) { laneEnds += o.sections.last; laneEnds.size - 1 } else { laneEnds[it] = o.sections.last; it } }
            o to lane
        }
        return assigned.map { (o, lane) ->
            val overlapping = assigned.filter { (other, _) -> other.sections.first <= o.sections.last && o.sections.first <= other.sections.last }
            Placed(o, lane, overlapping.maxOf { it.second } + 1)
        }
    }

    fun toggleCancel(courseId: String, date: LocalDate) = courses.toggleCancel(courseId, date)
    fun setFollow(on: Boolean) = courses.setFollowShiftedWorkdays(on)

    /** W9-01d: one tap applies a whole colour scheme to the current semester's courses (stored, persisted). */
    fun applyScheme(colors: List<Int>) = courses.applyScheme(colors)
    fun follow(date: LocalDate, weekday: DayOfWeek) = courses.setShiftedWorkdayFollows(date, weekday)
    fun moveOnce(o: CourseOccurrence, weekday: DayOfWeek, start: Int) {
        val length = o.sections.last - o.sections.first + 1
        val fitted = CourseScheduler.fitStart(start, length, repo.data.value?.semesterSections?.size ?: return)
        courses.moveOnce(o.courseId, o.dateLocal, weekday, fitted, fitted + length - 1)
    }

    /** "修改课表": the slot itself moves permanently, keeping its length. */
    fun moveForever(o: CourseOccurrence, weekday: DayOfWeek, start: Int) {
        val d = repo.data.value ?: return
        val slot = d.slots.firstOrNull { it.id == o.slotId } ?: return
        val course = d.courses.firstOrNull { it.id == slot.courseId } ?: return
        // A dropped class snaps to where it fits within the semester's sections, keeping its length.
        val fitted = CourseScheduler.fitStart(start, slot.endSection - slot.startSection + 1, d.semesterSections.size)
        courses.save(
            CourseActions.CourseInput(
                course.name, course.teacher, course.location, course.color, weekday, fitted, fitted + (slot.endSection - slot.startSection),
                slot.weekPattern, course.leadMinutes, course.alertMode,
            ),
            slot.id,
        )
    }

    fun refresh() {
        engine.requestRebuild("timetable refresh")
        tick.value++
    }

    companion object {
        const val DAYS_PER_WEEK = 7
        private const val STOP_MS = 5_000L
    }
}
