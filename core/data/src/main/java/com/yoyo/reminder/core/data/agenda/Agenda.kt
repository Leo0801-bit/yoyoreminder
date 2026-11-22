package com.yoyo.reminder.core.data.agenda

import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.domain.holiday.BuiltInHolidays
import com.yoyo.reminder.core.domain.holiday.HolidayCalendarSource
import com.yoyo.reminder.core.domain.holiday.HolidayOccurrence
import com.yoyo.reminder.core.domain.holiday.HolidayPackage
import com.yoyo.reminder.core.domain.holiday.HolidayReminderPlanner
import com.yoyo.reminder.core.domain.holiday.SolarTerms
import com.yoyo.reminder.core.domain.home.PlanItem
import com.yoyo.reminder.core.domain.home.TodayPlan
import com.yoyo.reminder.core.domain.home.TodayPlanBuilder
import com.yoyo.reminder.core.domain.lunar.LunarCalendarPort
import com.yoyo.reminder.core.domain.reminder.PlanContext
import com.yoyo.reminder.core.domain.reminder.ReminderPlanner
import com.yoyo.reminder.core.domain.timetable.CourseOccurrence
import com.yoyo.reminder.core.domain.timetable.CourseSchedule
import com.yoyo.reminder.core.domain.timetable.CourseScheduler
import com.yoyo.reminder.core.domain.timetable.CourseStatus
import com.yoyo.reminder.core.domain.workday.WorkdayEngine
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.EventStatus
import com.yoyo.reminder.core.model.OverrideAction
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.model.time.TimeConstants
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** One dated occurrence of an event after overrides: [originalLocal] identifies it, [startLocal] is where it is now. */
data class EventOccurrence(val event: Event, val originalLocal: LocalDateTime, val startLocal: LocalDateTime, val done: Boolean)

/** A row of a day view, whatever its source; [plan] is the domain's read-only home item (R43). */
data class AgendaEntry(
    val plan: PlanItem,
    val color: Int,
    val listName: String = "",
    val note: String = "",
    val done: Boolean = false,
    val event: EventOccurrence? = null,
    val course: CourseOccurrence? = null,
    val courseName: String = "",
    val holiday: HolidayOccurrence? = null,
)

/**
 * Read-side facade wiring the pure domain (reminder planner, workday engine, holiday package, course scheduler,
 * home aggregation) to a data snapshot. Everything here is computed, nothing is stored.
 */
class Agenda(
    private val lunar: LunarCalendarPort?,
    val holidays: HolidayPackage = BuiltInHolidays.load(),
) {
    val workdays = WorkdayEngine(holidays)
    private val planner = ReminderPlanner(workdays, lunar)
    private val holidaySource = HolidayCalendarSource(holidays, lunar, SolarTerms::datesOf)
    private val holidayCache = HashMap<Int, List<HolidayOccurrence>>()

    fun holidaysOf(year: Int): List<HolidayOccurrence> = synchronized(holidayCache) {
        holidayCache.getOrPut(year) { holidaySource.itemsOf(year).occurrences }
    }

    fun holidaysOn(date: LocalDate): List<HolidayOccurrence> = holidaysOf(date.year).filter { it.dateLocal == date }

    /** Whether solar-term dates exist for [year] (computed for 1900–2100, see [SolarTerms]); outside it nothing is guessed. */
    fun solarTermsAvailable(year: Int): Boolean = SolarTerms.supports(year)

    /** Occurrences whose (possibly postponed) start lies in [from, to]; skipped ones are dropped. */
    fun eventOccurrences(data: AppData, from: LocalDate, to: LocalDate, zone: ZoneId, events: List<Event> = data.activeEvents): List<EventOccurrence> {
        val out = ArrayList<EventOccurrence>()
        val queryFrom = from.minusDays(POSTPONE_LOOKBACK_DAYS).atStartOfDay()
        val queryTo = to.atTime(LocalTime.MAX)
        val overridesByEvent = data.overrides.filter { !it.deleted }.groupBy { it.eventId }
        for (e in events) {
            if (e.deleted || e.status == EventStatus.ARCHIVED) continue
            val overrides = overridesByEvent[e.id].orEmpty().associateBy { it.occurrenceLocal }
            val occ = try {
                planner.occurrencesOf(e, zone, queryFrom, queryTo)
            } catch (ex: IllegalArgumentException) {
                emptyList()
            }
            for (o in occ) {
                val ov = overrides[o]
                if (ov?.action == OverrideAction.SKIP) continue
                val start = if (ov?.action == OverrideAction.POSTPONE || ov?.action == OverrideAction.MODIFY) ov.newStartLocal ?: o else o
                val d = start.toLocalDate()
                if (d.isBefore(from) || d.isAfter(to)) continue
                val done = ov?.action == OverrideAction.COMPLETE || (e.ruleKind == RuleKind.NONE && e.status == EventStatus.COMPLETED)
                out += EventOccurrence(e, o, start, done)
            }
        }
        return out.sortedBy { it.startLocal }
    }

    fun courseSchedule(data: AppData, from: LocalDate, days: Long): CourseSchedule {
        val semester = data.semester ?: return CourseSchedule(emptyList(), emptyList(), emptyList())
        if (data.semesterSections.isEmpty()) return CourseSchedule(emptyList(), emptyList(), emptyList())
        return CourseScheduler(semester, data.semesterSections, workdays, data.followShiftedWorkdays)
            .schedule(data.semesterCourses, data.semesterSlots, data.courseExceptions, from, days)
    }

    fun dayEntries(data: AppData, date: LocalDate, zone: ZoneId): List<AgendaEntry> {
        val entries = ArrayList<AgendaEntry>()
        for (o in eventOccurrences(data, date, date, zone)) {
            val e = o.event
            val dateOnly = e.startLocal == null && e.dueDateLocal != null
            val plan = PlanItem(SourceType.EVENT, "${e.id}@${o.originalLocal}", e.title, if (e.allDay || dateOnly) date.atStartOfDay() else o.startLocal, e.allDay, dateOnly)
            entries += AgendaEntry(plan, data.listColor(e.listId), data.listName(e.listId), e.note, o.done, event = o)
        }
        val courses = data.courses.associateBy { it.id }
        for (c in courseSchedule(data, date, 1).occurrences) {
            val course = courses[c.courseId] ?: continue
            val plan = PlanItem(SourceType.COURSE, "${c.courseId}@${c.slotId}", course.name, c.startLocal, cancelled = c.status != CourseStatus.SCHEDULED)
            entries += AgendaEntry(plan, course.color, course = c, courseName = course.name)
        }
        for (h in holidaysOn(date)) {
            entries += AgendaEntry(PlanItem(SourceType.HOLIDAY, h.key, h.name, date.atStartOfDay(), allDay = true), HOLIDAY_COLOR, holiday = h)
        }
        return entries
    }

    /** Today's plan grouped and ordered by the domain's [TodayPlanBuilder] (PRD 30.2). */
    fun todayPlan(data: AppData, date: LocalDate, zone: ZoneId): Pair<TodayPlan, Map<PlanItem, AgendaEntry>> {
        val entries = dayEntries(data, date, zone)
        return TodayPlanBuilder.build(date, entries.map { it.plan }) to entries.associateBy { it.plan }
    }

    /** Future reminder instances of events, courses and holidays, as the scheduler registers them. */
    fun planReminders(
        data: AppData,
        now: Instant,
        zone: ZoneId,
        canExact: Boolean,
        sdkInt: Int,
        horizonDays: Long = 7,
        allDayAnchor: LocalTime = LocalTime.of(TimeConstants.ALL_DAY_DEFAULT_HOUR, 0),
    ): List<ReminderInstance> {
        val ctx = PlanContext(now, zone, canExact, sdkInt, horizonDays, allDayAnchor)
        val out = ArrayList<ReminderInstance>()
        for (e in data.activeEvents) {
            try {
                out += planner.plan(e, data.specsOf(e.id), data.overrides, ctx).instances
            } catch (ex: IllegalArgumentException) {
                // A malformed imported rule must not break the whole plan; the editor shows the error.
            }
        }
        val today = now.atZone(zone).toLocalDate()
        val semester = data.semester
        if (semester != null && data.semesterSections.isNotEmpty()) {
            val scheduler = CourseScheduler(semester, data.semesterSections, workdays, data.followShiftedWorkdays)
            val schedule = scheduler.schedule(data.semesterCourses, data.semesterSlots, data.courseExceptions, today, horizonDays)
            out += scheduler.reminders(schedule, data.semesterCourses, data.namespace, now, zone, canExact, sdkInt)
        }
        val items = holidaysOf(today.year) + holidaysOf(today.year + 1)
        out += HolidayReminderPlanner.plan(items, data.namespace, data.holidaySettings, data.mutedHolidayKeys, now, zone, canExact, sdkInt, horizonDays)
        val end = now.plusSeconds(horizonDays * TimeConstants.HOURS_PER_DAY * TimeConstants.MINUTES_PER_HOUR * TimeConstants.SECONDS_PER_MINUTE)
        return out.filter { it.scheduledAt.isBefore(end) }.sortedBy { it.scheduledAt }
    }

    /** Next not-done occurrence at or after [now], looking up to a year ahead. */
    fun nextOccurrence(data: AppData, event: Event, now: LocalDateTime, zone: ZoneId): EventOccurrence? =
        eventOccurrences(data, now.toLocalDate(), now.toLocalDate().plusDays(NEXT_LOOKAHEAD_DAYS), zone, listOf(event))
            .firstOrNull { !it.done && (it.startLocal >= now || event.allDay || (event.dueDateLocal != null && it.startLocal.toLocalDate() >= now.toLocalDate())) }

    /** Preview of the next [n] starts of an edited (unsaved) event (R34: three future dates). */
    fun preview(event: Event, from: LocalDateTime, zone: ZoneId, n: Int = 3): Result<List<LocalDateTime>> = runCatching {
        planner.occurrencesOf(event, zone, from, from.plusYears(PREVIEW_YEARS)).take(n)
    }

    companion object {
        const val POSTPONE_LOOKBACK_DAYS = 7L
        const val NEXT_LOOKAHEAD_DAYS = 400L
        const val PREVIEW_YEARS = 3L
        val HOLIDAY_COLOR = 0xFFC2415C.toInt()
    }
}
