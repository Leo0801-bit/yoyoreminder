package com.yoyo.reminder.core.domain.timetable

import com.yoyo.reminder.core.domain.rule.TimeResolution
import com.yoyo.reminder.core.domain.scheduling.DedupeKey
import com.yoyo.reminder.core.domain.scheduling.TierSelector
import com.yoyo.reminder.core.domain.workday.DayKind
import com.yoyo.reminder.core.domain.workday.WorkdayEngine
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.CourseException
import com.yoyo.reminder.core.model.CourseExceptionType
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.Section
import com.yoyo.reminder.core.model.Semester
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.model.time.TimeConstants
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

enum class CourseStatus { SCHEDULED, CANCELLED_HOLIDAY, CANCELLED_BY_USER, MOVED_AWAY }

data class CourseOccurrence(
    val courseId: String,
    val slotId: String,
    val dateLocal: LocalDate,
    val startLocal: LocalDateTime,
    val endLocal: LocalDateTime,
    val sections: IntRange,
    val location: String,
    val weekNo: Int,
    val status: CourseStatus,
    /** False for the second half of a back-to-back block of the same course in the same room (PRD 8.3). */
    val remind: Boolean = true,
)

data class CourseSchedule(
    val occurrences: List<CourseOccurrence>,
    /** Shifted workdays where following another weekday is on but the user has not picked the weekday (PRD 8.3 v2.4). */
    val datesNeedingSelection: List<LocalDate>,
    /** Slots whose week pattern could not be parsed and fell back to every week; the import preview marks them. */
    val unconfirmedSlots: List<String>,
)

fun Semester.weekOf(date: LocalDate): Int? {
    val days = ChronoUnit.DAYS.between(firstMondayLocal, date)
    if (days < 0) return null
    val week = (days / TimeConstants.DAYS_PER_WEEK).toInt() + 1
    return week.takeIf { it <= totalWeeks }
}

/**
 * Course timetable scheduling of PRD 8.3 / 8.4 as revised in v2.4:
 * legal holidays cancel classes ("停课", not "错过"); a shifted workday has no classes by default and,
 * when the user opts in, follows the timetable of the weekday picked for that date; user exceptions
 * cancel or move single classes; only the next four weeks are expanded and nothing after the semester ends.
 */
class CourseScheduler(
    private val semester: Semester,
    private val sections: List<Section>,
    private val workdays: WorkdayEngine,
    private val followOnShiftedWorkdays: Boolean = false,
) {
    private val sectionByIndex = sections.associateBy { it.index }

    fun schedule(
        courses: List<Course>,
        slots: List<CourseSlot>,
        exceptions: List<CourseException>,
        fromLocal: LocalDate,
        days: Long = TimeConstants.COURSE_WINDOW_WEEKS * TimeConstants.DAYS_PER_WEEK,
    ): CourseSchedule {
        val active = courses.filter { !it.deleted && it.semesterId == semester.id }.associateBy { it.id }
        val usable = slots.filter { it.courseId in active }
        val parsed = usable.associate { it.id to WeekPatternParser.parse(it.weekPattern, semester.totalWeeks) }
        val out = ArrayList<CourseOccurrence>()
        val needSelection = ArrayList<LocalDate>()

        for (offset in 0 until days) {
            val date = fromLocal.plusDays(offset)
            val week = semester.weekOf(date) ?: continue
            val kind = workdays.kindOf(date)
            val dayExceptions = exceptions.filter { it.dateLocal == date }
            val weekdaySlots: List<CourseSlot> = when {
                kind == DayKind.SHIFTED_WORKDAY && followOnShiftedWorkdays -> {
                    val follow = dayExceptions.firstOrNull { it.type == CourseExceptionType.WORKDAY_FOLLOW && it.targetWeekday != null }
                    if (follow == null) {
                        needSelection += date
                        emptyList()
                    } else {
                        usable.filter { it.weekday == follow.targetWeekday }
                    }
                }
                else -> usable.filter { it.weekday == date.dayOfWeek }
            }
            for (slot in weekdaySlots) {
                if (week !in parsed.getValue(slot.id).weeks) continue
                val course = active.getValue(slot.courseId)
                val cancelledByUser = dayExceptions.any { it.courseId == course.id && it.type == CourseExceptionType.CANCEL }
                val moved = dayExceptions.firstOrNull { it.courseId == course.id && it.type == CourseExceptionType.MOVE && it.newSlot != null }
                val status = when {
                    kind == DayKind.LEGAL_HOLIDAY -> CourseStatus.CANCELLED_HOLIDAY
                    cancelledByUser -> CourseStatus.CANCELLED_BY_USER
                    moved != null -> CourseStatus.MOVED_AWAY
                    else -> CourseStatus.SCHEDULED
                }
                out += listOfNotNull(occurrence(course, slot, date, week, status))
                if (moved != null && status == CourseStatus.MOVED_AWAY) {
                    val target = requireNotNull(moved.newSlot)
                    val newDate = date.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).with(TemporalAdjusters.nextOrSame(target.weekday))
                    out += listOfNotNull(occurrence(course, target.copy(id = slot.id + "-moved"), newDate, week, CourseStatus.SCHEDULED))
                }
            }
        }
        val unconfirmed = parsed.filterValues { it.needsConfirmation }.keys.toList()
        return CourseSchedule(markBackToBack(out), needSelection, unconfirmed)
    }

    /**
     * One class. A slot whose sections are not (all) configured in the semester — e.g. written by an older drag-to-move
     * that did not check the section count — must never break the whole schedule (it made the app crash on launch):
     * an end beyond the configured sections is clamped to the last one in range; a start that is not configured
     * drops this occurrence.
     */
    private fun occurrence(course: Course, slot: CourseSlot, date: LocalDate, week: Int, status: CourseStatus): CourseOccurrence? {
        val first = sectionByIndex[slot.startSection] ?: return null
        val endIndex = sectionByIndex.keys.filter { it in slot.startSection..slot.endSection }.maxOrNull() ?: slot.startSection
        val last = sectionByIndex.getValue(endIndex)
        val start = date.atTime(first.startLocal)
        val end = TimeResolution.endFor(start, last.endLocal)
        val location = slot.locationOverride ?: course.location
        return CourseOccurrence(course.id, slot.id, date, start, end, slot.startSection..endIndex, location, week, status)
    }

    /** Same course, same room, adjacent sections, at most a 20-minute break: remind once (PRD 8.3). */
    private fun markBackToBack(list: List<CourseOccurrence>): List<CourseOccurrence> {
        val sorted = list.sortedWith(compareBy({ it.startLocal }, { it.courseId }))
        val result = ArrayList<CourseOccurrence>(sorted.size)
        for (occ in sorted) {
            val prev = result.lastOrNull {
                it.status == CourseStatus.SCHEDULED && it.courseId == occ.courseId && it.dateLocal == occ.dateLocal
            }
            val backToBack = prev != null && occ.status == CourseStatus.SCHEDULED && prev.location == occ.location &&
                prev.sections.last + 1 == occ.sections.first &&
                Duration.between(prev.endLocal, occ.startLocal).minusMinutes(MAX_BREAK_MINUTES) <= Duration.ZERO
            result += if (backToBack) occ.copy(remind = false) else occ
        }
        return result
    }

    fun reminders(
        schedule: CourseSchedule,
        courses: List<Course>,
        namespace: String,
        now: Instant,
        zone: ZoneId,
        canScheduleExact: Boolean,
        sdkInt: Int,
    ): List<ReminderInstance> {
        val byId = courses.associateBy { it.id }
        val out = ArrayList<ReminderInstance>()
        for (occ in schedule.occurrences) {
            if (occ.status != CourseStatus.SCHEDULED || !occ.remind) continue
            val course = byId[occ.courseId] ?: continue
            val tier = TierSelector.select(course.alertMode, canScheduleExact, sdkInt)
            for ((i, lead) in course.leadMinutes.withIndex()) {
                val at = TimeResolution.resolve(occ.startLocal.minusMinutes(lead), zone).instant
                if (!at.isAfter(now)) continue
                val specId = "lead$i"
                val key = DedupeKey.of(SourceType.COURSE, course.id, specId, occ.startLocal)
                out += ReminderInstance(key, namespace, specId, SourceType.COURSE, course.id, key, occ.startLocal, at, course.alertMode, tier)
            }
        }
        return out.sortedBy { it.scheduledAt }
    }

    companion object {
        const val MAX_BREAK_MINUTES = 20L

        /** The start section closest to [start] at which a class of [length] sections still ends within [sectionCount]. */
        fun fitStart(start: Int, length: Int, sectionCount: Int): Int = start.coerceIn(1, (sectionCount - length + 1).coerceAtLeast(1))
        private val HHMM = DateTimeFormatter.ofPattern("HH:mm")

        /** "课程名 · 节次 · 教室 · 开始时间" (PRD 8.3). */
        fun reminderText(course: Course, occ: CourseOccurrence): String {
            val sections = if (occ.sections.first == occ.sections.last) "第${occ.sections.first}节" else "第${occ.sections.first}-${occ.sections.last}节"
            return listOf(course.name, sections, occ.location, HHMM.format(occ.startLocal)).filter { it.isNotBlank() }.joinToString(" · ")
        }

        /** Two slots clash when they share a weekday, at least one week and at least one section (R28.4). */
        fun conflicts(slots: List<CourseSlot>, totalWeeks: Int): List<Pair<CourseSlot, CourseSlot>> {
            val weeks = slots.associate { it.id to WeekPatternParser.parse(it.weekPattern, totalWeeks).weeks.weeks().toSet() }
            val out = ArrayList<Pair<CourseSlot, CourseSlot>>()
            for (i in slots.indices) for (j in i + 1 until slots.size) {
                val a = slots[i]
                val b = slots[j]
                if (a.weekday != b.weekday) continue
                if (a.endSection < b.startSection || b.endSection < a.startSection) continue
                if (weeks.getValue(a.id).intersect(weeks.getValue(b.id)).isEmpty()) continue
                out += a to b
            }
            return out
        }
    }
}
