package com.yoyo.reminder.core.data.actions

import com.yoyo.reminder.core.data.diag.ActivityLog
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.holiday.CategorySetting
import com.yoyo.reminder.core.domain.holiday.HolidayDefaults
import com.yoyo.reminder.core.domain.importing.CourseRows
import com.yoyo.reminder.core.domain.lists.ListDeletion
import com.yoyo.reminder.core.domain.lists.ListOps
import com.yoyo.reminder.core.domain.timetable.CourseScheduler
import com.yoyo.reminder.core.domain.validation.FieldLimits
import com.yoyo.reminder.core.domain.validation.LimitedField
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.CourseException
import com.yoyo.reminder.core.model.CourseExceptionType
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.model.EventList
import com.yoyo.reminder.core.model.HolidayCategory
import com.yoyo.reminder.core.model.ListType
import com.yoyo.reminder.core.model.Section
import com.yoyo.reminder.core.model.Semester
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.UUID

private fun newId(prefix: String) = "$prefix-${UUID.randomUUID()}"

/** Custom lists (R29.2 / A14): the inbox is built in; deleting a list moves its events to the inbox, 5 s undo. */
class ListActions(private val repo: Repository) {
    fun add(name: String, color: Int): Boolean {
        val n = name.trim()
        if (n.isEmpty() || FieldLimits.length(n) > MAX_LIST_NAME) return false
        val now = repo.time.now()
        repo.update { d -> d.copy(lists = d.lists + EventList(newId("list"), d.namespace, n, color, ListType.NORMAL, d.lists.size, now, now)) }
        return true
    }

    fun rename(id: String, name: String, color: Int) {
        val now = repo.time.now()
        repo.update { d -> d.copy(lists = d.lists.map { if (it.id == id) it.copy(name = name.trim(), color = color, updatedAt = now, version = it.version + 1) else it }) }
    }

    fun delete(id: String): ListDeletion? {
        val d = repo.data.value ?: return null
        val list = d.lists.firstOrNull { it.id == id && it.type == ListType.NORMAL && !it.deleted } ?: return null
        val inbox = d.lists.first { it.type == ListType.INBOX }
        val (deletion, events) = ListOps.delete(list, inbox, d.events.filter { !it.deleted }, repo.time.now())
        repo.update { cur ->
            val byId = events.associateBy { it.id }
            cur.copy(lists = cur.lists.map { if (it.id == id) deletion.deletedList else it }, events = cur.events.map { byId[it.id] ?: it })
        }
        return deletion
    }

    fun undoDelete(deletion: ListDeletion): Boolean {
        val d = repo.data.value ?: return false
        val (list, events) = ListOps.undo(deletion, d.events, repo.time.now()) ?: return false
        repo.update { cur ->
            val byId = events.associateBy { it.id }
            cur.copy(lists = cur.lists.map { if (it.id == list.id) list else it }, events = cur.events.map { byId[it.id] ?: it })
        }
        return true
    }

    companion object {
        const val MAX_LIST_NAME = 30
    }
}

/** Semesters, sections, courses and per-date exceptions (R20, pages 9–11). */
class CourseActions(private val repo: Repository, private val log: ActivityLog) {
    private val time get() = repo.time

    data class CourseInput(
        val name: String,
        val teacher: String,
        val location: String,
        val color: Int,
        val weekday: DayOfWeek,
        val startSection: Int,
        val endSection: Int,
        val weeks: String,
        val leadMinutes: List<Long> = listOf(DEFAULT_LEAD_MINUTES),
        val alertMode: AlertMode = AlertMode.RING,
    ) {
        val valid: Boolean
            get() = FieldLimits.check(LimitedField.COURSE_NAME, name).ok && FieldLimits.check(LimitedField.TEACHER, teacher).ok &&
                FieldLimits.check(LimitedField.LOCATION, location).ok && startSection <= endSection && leadMinutes.size <= 2
    }

    /** Period-free ("按具体时间排课") course input supporting exact clock times and multiple weekdays (e.g. MWF / TuTh). */
    data class TimeCourseInput(
        val name: String,
        val teacher: String,
        val location: String,
        val color: Int,
        val weekdays: Set<DayOfWeek>,
        val startTime: LocalTime,
        val endTime: LocalTime,
        val weeks: String,
        val leadMinutes: List<Long> = listOf(DEFAULT_LEAD_MINUTES),
        val alertMode: AlertMode = AlertMode.RING,
    ) {
        val valid: Boolean
            get() = FieldLimits.check(LimitedField.COURSE_NAME, name).ok && FieldLimits.check(LimitedField.TEACHER, teacher).ok &&
                FieldLimits.check(LimitedField.LOCATION, location).ok && weekdays.isNotEmpty() && endTime.isAfter(startTime) && leadMinutes.size <= 2
    }

    /** Creates a semester starting on the Monday of [startDate]'s week and makes it current; others are archived. */
    fun createSemester(name: String, startDate: LocalDate, totalWeeks: Int, sections: List<Pair<LocalTime, LocalTime>> = DEFAULT_SECTIONS): String {
        val now = time.now()
        val sem = Semester(newId("sem"), repo.namespace, name.trim(), startDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), totalWeeks, true, now, now)
        repo.update { d ->
            d.copy(
                semesters = d.semesters.map { if (it.active) it.copy(active = false, updatedAt = now, version = it.version + 1) else it } + sem,
                sections = d.sections + sections.mapIndexed { i, (s, e) -> Section(newId("sec"), sem.id, i + 1, s, e) },
            )
        }
        log.log(repo.namespace, "semester created weeks=$totalWeeks")
        return sem.id
    }

    fun updateSemester(id: String, name: String, startDate: LocalDate, totalWeeks: Int) {
        val now = time.now()
        repo.update { d ->
            d.copy(semesters = d.semesters.map {
                if (it.id == id) it.copy(name = name.trim(), firstMondayLocal = startDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), totalWeeks = totalWeeks, updatedAt = now, version = it.version + 1) else it
            })
        }
    }

    /** Switching makes one semester current and archives the rest (page 11). */
    fun switchTo(id: String) {
        val now = time.now()
        repo.update { d -> d.copy(semesters = d.semesters.map { s -> if (s.active != (s.id == id)) s.copy(active = s.id == id, updatedAt = now, version = s.version + 1) else s }) }
    }

    fun archive(id: String) {
        val now = time.now()
        repo.update { d -> d.copy(semesters = d.semesters.map { if (it.id == id) it.copy(active = false, updatedAt = now, version = it.version + 1) else it }) }
    }

    /** "复制上学期": a new current semester with the same sections and courses; the source stays untouched. */
    fun copySemester(sourceId: String, name: String, startDate: LocalDate, totalWeeks: Int): String? {
        val d = repo.data.value ?: return null
        val src = d.semesters.firstOrNull { it.id == sourceId } ?: return null
        val sections = d.sections.filter { it.semesterId == src.id }.sortedBy { it.index }.map { it.startLocal to it.endLocal }
        val newId = createSemester(name, startDate, totalWeeks, sections.ifEmpty { DEFAULT_SECTIONS })
        val now = time.now()
        repo.update { cur ->
            val courses = cur.courses.filter { !it.deleted && it.semesterId == src.id }
            val idMap = courses.associate { it.id to newId("course") }
            val newCourses = courses.map { it.copy(id = idMap.getValue(it.id), semesterId = newId, createdAt = now, updatedAt = now, version = 1) }
            val newSlots = cur.slots.filter { it.courseId in idMap }.map { it.copy(id = newId("slot"), courseId = idMap.getValue(it.courseId)) }
            cur.copy(courses = cur.courses + newCourses, slots = cur.slots + newSlots)
        }
        return newId
    }

    fun setSections(semesterId: String, times: List<Pair<LocalTime, LocalTime>>) = repo.update { d ->
        d.copy(sections = d.sections.filterNot { it.semesterId == semesterId } + times.mapIndexed { i, (s, e) -> Section(newId("sec"), semesterId, i + 1, s, e) })
    }

    /** Slots of the edit that clash with existing ones (R28.4); the caller must confirm before saving. */
    fun conflictsFor(input: CourseInput, editingSlotId: String?): List<CourseSlot> {
        val d = repo.data.value ?: return emptyList()
        val semester = d.semester ?: return emptyList()
        val probe = CourseSlot(PROBE_ID, PROBE_ID, input.weekday, input.startSection, input.endSection, input.weeks.ifBlank { "1-${semester.totalWeeks}" })
        val others = d.semesterSlots.filterNot { it.id == editingSlotId }
        return CourseScheduler.conflicts(others + probe, semester.totalWeeks).mapNotNull { (a, b) -> if (a.id == PROBE_ID) b else if (b.id == PROBE_ID) a else null }
    }

    /** Creates or edits a course slot. A course is shared by every slot with the same name in the semester. */
    fun save(input: CourseInput, editingSlotId: String?): Boolean {
        val d = repo.data.value ?: return false
        val semester = d.semester ?: return false
        if (!input.valid) return false
        // The slot must lie within the semester's configured sections (an out-of-range slot cannot be scheduled).
        if (input.startSection < 1 || input.endSection > d.semesterSections.size) return false
        val now = time.now()
        repo.update { cur ->
            val oldSlot = editingSlotId?.let { sid -> cur.slots.firstOrNull { it.id == sid } }
            val sameName = cur.courses.firstOrNull { !it.deleted && it.semesterId == semester.id && it.name == input.name.trim() }
            val course = (sameName ?: oldSlot?.let { s -> cur.courses.firstOrNull { it.id == s.courseId } })?.copy(
                name = input.name.trim(), teacher = input.teacher.trim(), location = input.location.trim(), color = input.color,
                leadMinutes = input.leadMinutes, alertMode = input.alertMode, updatedAt = now,
            ) ?: Course(newId("course"), cur.namespace, semester.id, input.name.trim(), input.teacher.trim(), input.location.trim(), input.color, input.leadMinutes, input.alertMode, now, now)
            val slot = CourseSlot(oldSlot?.id ?: newId("slot"), course.id, input.weekday, input.startSection, input.endSection, input.weeks.ifBlank { "1-${semester.totalWeeks}" })
            val slots = cur.slots.filterNot { it.id == slot.id } + slot
            val used = slots.map { it.courseId }.toSet()
            cur.copy(
                courses = cur.courses.filterNot { it.id == course.id } + course,
                slots = slots,
            ).let { c -> c.copy(courses = c.courses.map { if (it.semesterId == semester.id && it.id !in used && !it.deleted) it.copy(deleted = true, updatedAt = now) else it }) }
        }
        log.log(repo.namespace, "course slot saved")
        return true
    }

    /** Checks conflicts for a time-based course across all selected [TimeCourseInput.weekdays]. */
    fun conflictsForTime(input: TimeCourseInput, editingSlotId: String?): List<CourseSlot> {
        val d = repo.data.value ?: return emptyList()
        val semester = d.semester ?: return emptyList()
        val (_, range) = resolveTimeRange(d.sections, semester.id, input.startTime, input.endTime)
        val pattern = input.weeks.ifBlank { "1-${semester.totalWeeks}" }
        val probes = input.weekdays.sortedBy { it.value }.map { dow ->
            CourseSlot("$PROBE_ID-${dow.value}", PROBE_ID, dow, range.first, range.second, pattern)
        }
        val probeIds = probes.map { it.id }.toSet()
        val others = d.semesterSlots.filterNot { it.id == editingSlotId }
        return CourseScheduler.conflicts(others + probes, semester.totalWeeks)
            .mapNotNull { (a, b) ->
                when {
                    a.id in probeIds && b.id !in probeIds -> b
                    b.id in probeIds && a.id !in probeIds -> a
                    else -> null
                }
            }
            .distinctBy { it.id }
    }

    /**
     * Saves a course by exact start/end clock times and one or more weekdays (MWF, TuTh, etc.),
     * reusing matching section blocks or appending a new time block automatically.
     */
    fun saveByTime(
        input: TimeCourseInput,
        editingSlotId: String? = null,
        fallbackSemesterName: String = "",
    ): Boolean {
        if (repo.data.value == null || !input.valid) return false
        val now = time.now()
        val today = now.atZone(time.zone()).toLocalDate()
        repo.update { cur0 ->
            val (cur, semester) =
                cur0.semester?.let { cur0 to it }
                    ?: run {
                        val sem = Semester(
                            newId("sem"), cur0.namespace, fallbackSemesterName.ifBlank { "${today.year}" },
                            today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), DEFAULT_WEEKS, true, now, now,
                        )
                        cur0.copy(semesters = cur0.semesters + sem) to sem
                    }
            val (nextSections, range) = resolveTimeRange(cur.sections, semester.id, input.startTime, input.endTime)
            val oldSlot = editingSlotId?.let { sid -> cur.slots.firstOrNull { it.id == sid } }
            val sameName = cur.courses.firstOrNull { !it.deleted && it.semesterId == semester.id && it.name == input.name.trim() }
            val course = (sameName ?: oldSlot?.let { s -> cur.courses.firstOrNull { it.id == s.courseId } })?.copy(
                name = input.name.trim(), teacher = input.teacher.trim(), location = input.location.trim(), color = input.color,
                leadMinutes = input.leadMinutes, alertMode = input.alertMode, updatedAt = now,
            ) ?: Course(newId("course"), cur.namespace, semester.id, input.name.trim(), input.teacher.trim(), input.location.trim(), input.color, input.leadMinutes, input.alertMode, now, now)
            val pattern = input.weeks.ifBlank { "1-${semester.totalWeeks}" }
            val baseSlots = cur.slots.filterNot { it.id == oldSlot?.id }
            val sortedDays = input.weekdays.sortedBy { it.value }
            val addedSlots = sortedDays.mapIndexedNotNull { idx, dow ->
                val duplicate = baseSlots.any {
                    it.courseId == course.id && it.weekday == dow && it.startSection == range.first && it.endSection == range.second && it.weekPattern == pattern
                }
                if (duplicate) null
                else {
                    val slotId = if (idx == 0 && sortedDays.size == 1 && oldSlot != null) oldSlot.id else newId("slot")
                    CourseSlot(slotId, course.id, dow, range.first, range.second, pattern)
                }
            }
            val slots = baseSlots + addedSlots
            val used = slots.map { it.courseId }.toSet()
            cur.copy(
                sections = nextSections,
                courses = cur.courses.filterNot { it.id == course.id } + course,
                slots = slots,
            ).let { c -> c.copy(courses = c.courses.map { if (it.semesterId == semester.id && it.id !in used && !it.deleted) it.copy(deleted = true, updatedAt = now) else it }) }
        }
        log.log(repo.namespace, "course time-slots saved days=${input.weekdays.size}")
        return true
    }

    private fun resolveTimeRange(
        sections: List<Section>,
        semesterId: String,
        start: LocalTime,
        end: LocalTime,
    ): Pair<List<Section>, Pair<Int, Int>> {
        val own = sections.filter { it.semesterId == semesterId }.sortedBy { it.index }
        own.firstOrNull { it.startLocal == start && it.endLocal == end }?.let {
            return sections to (it.index to it.index)
        }
        val startSec = own.firstOrNull { it.startLocal == start }
        val endSec = own.firstOrNull { it.endLocal == end }
        if (startSec != null && endSec != null && startSec.index <= endSec.index) {
            return sections to (startSec.index to endSec.index)
        }
        if (own.size < CourseRows.MAX_SECTION) {
            val nextIndex = own.size + 1
            val added = Section(newId("sec"), semesterId, nextIndex, start, end)
            return (sections + added) to (nextIndex to nextIndex)
        }
        val sIdx = own.minByOrNull { kotlin.math.abs(it.startLocal.toSecondOfDay() - start.toSecondOfDay()) }?.index ?: 1
        val eIdx = own.filter { it.index >= sIdx }
            .minByOrNull { kotlin.math.abs(it.endLocal.toSecondOfDay() - end.toSecondOfDay()) }?.index ?: sIdx
        return sections to (sIdx to eIdx)
    }

    fun deleteSlot(slotId: String) {
        val now = time.now()
        repo.update { d ->
            val slots = d.slots.filterNot { it.id == slotId }
            val used = slots.map { it.courseId }.toSet()
            d.copy(slots = slots, courses = d.courses.map { if (it.id !in used && !it.deleted) it.copy(deleted = true, updatedAt = now) else it })
        }
    }

    fun toggleCancel(courseId: String, date: LocalDate) = repo.update { d ->
        val existing = d.courseExceptions.firstOrNull { it.courseId == courseId && it.dateLocal == date && it.type == CourseExceptionType.CANCEL }
        d.copy(courseExceptions = if (existing != null) d.courseExceptions - existing else d.courseExceptions + CourseException(newId("cex"), courseId, date, CourseExceptionType.CANCEL))
    }

    /** One-off move of a class to another weekday/section in the same week (调课, MOVE exception). */
    fun moveOnce(courseId: String, date: LocalDate, toWeekday: DayOfWeek, startSection: Int, endSection: Int) {
        val sectionCount = repo.data.value?.semesterSections?.size ?: return
        // Never store a move outside the semester's configured sections (an out-of-range slot cannot be scheduled).
        if (startSection < 1 || endSection > sectionCount || startSection > endSection) return
        moveOnceChecked(courseId, date, toWeekday, startSection, endSection)
    }

    private fun moveOnceChecked(
        courseId: String,
        date: LocalDate,
        toWeekday: DayOfWeek,
        startSection: Int,
        endSection: Int,
    ) = repo.update { d ->
        val rest = d.courseExceptions.filterNot { it.courseId == courseId && it.dateLocal == date && it.type == CourseExceptionType.MOVE }
        val slot = CourseSlot(newId("slot"), courseId, toWeekday, startSection, endSection, "1-30")
        d.copy(courseExceptions = rest + CourseException(newId("cex"), courseId, date, CourseExceptionType.MOVE, newSlot = slot))
    }

    fun setFollowShiftedWorkdays(on: Boolean) = repo.update { it.copy(followShiftedWorkdays = on) }

    /**
     * W9-01d: recolour courses — only their existing `color` column (no schema change). Used for one course's colour
     * and for applying a whole colour scheme to the current semester.
     */
    fun setColors(colors: Map<String, Int>) {
        if (colors.isEmpty()) return
        val now = time.now()
        repo.update { d ->
            d.copy(
                courses = d.courses.map { c ->
                    colors[c.id]?.takeIf { it != c.color }?.let { c.copy(color = it, updatedAt = now) } ?: c
                },
            )
        }
        log.log(repo.namespace, "course colours set")
    }

    /** W9-01d: the current semester's courses, in a stable order (created, then name), take the scheme's colours in turn. */
    fun applyScheme(colors: List<Int>) {
        val d = repo.data.value ?: return
        if (colors.isEmpty()) return
        val ordered = d.semesterCourses.sortedWith(compareBy({ it.createdAt }, { it.name }))
        setColors(ordered.mapIndexed { i, c -> c.id to colors[i % colors.size] }.toMap())
    }

    fun setShiftedWorkdayFollows(date: LocalDate, weekday: DayOfWeek) = repo.update { d ->
        val rest = d.courseExceptions.filterNot { it.dateLocal == date && it.type == CourseExceptionType.WORKDAY_FOLLOW }
        d.copy(courseExceptions = rest + CourseException(newId("cex"), null, date, CourseExceptionType.WORKDAY_FOLLOW, targetWeekday = weekday))
    }

    companion object {
        const val DEFAULT_LEAD_MINUTES = 15L
        const val DEFAULT_WEEKS = 20
        private const val PROBE_ID = "probe"

        /** A common university timetable, offered as an editable template when a semester is created. */
        val DEFAULT_SECTIONS: List<Pair<LocalTime, LocalTime>> = listOf(
            "08:00" to "08:45", "08:55" to "09:40", "10:00" to "10:45", "10:55" to "11:40", "14:00" to "14:45", "14:55" to "15:40",
            "16:00" to "16:45", "16:55" to "17:40", "19:00" to "19:45", "19:55" to "20:40",
        ).map { (s, e) -> LocalTime.parse(s) to LocalTime.parse(e) }
    }
}

/** Holiday centre writes (R19, pages 7–8). Items the user switched off stay off across re-imports. */
class HolidayActions(private val repo: Repository) {
    fun setCategory(setting: CategorySetting) = repo.update { d -> d.copy(holidaySettings = d.holidaySettings + (setting.category to setting)) }

    fun setEnabled(category: HolidayCategory, enabled: Boolean) = repo.update { d ->
        val s = d.holidaySettings[category] ?: return@update d
        d.copy(holidaySettings = d.holidaySettings + (category to s.copy(enabled = enabled)))
    }

    fun oneClickEnable() = repo.update { d -> d.copy(holidaySettings = HolidayDefaults.oneClickEnable(d.holidaySettings)) }

    fun setMuted(key: String, muted: Boolean) = repo.update { d -> d.copy(mutedHolidayKeys = if (muted) d.mutedHolidayKeys + key else d.mutedHolidayKeys - key) }

    /** Batch "关节日" (page 24). */
    fun muteAll(keys: Collection<String>) = repo.update { d -> d.copy(mutedHolidayKeys = d.mutedHolidayKeys + keys) }
}
