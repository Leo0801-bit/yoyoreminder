package com.yoyo.reminder.core.data.model

import com.yoyo.reminder.core.domain.holiday.CategorySetting
import com.yoyo.reminder.core.domain.holiday.HolidayDefaults
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.CourseException
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.EventList
import com.yoyo.reminder.core.model.EventTag
import com.yoyo.reminder.core.model.HolidayCategory
import com.yoyo.reminder.core.model.ListType
import com.yoyo.reminder.core.model.OccurrenceOverride
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.Section
import com.yoyo.reminder.core.model.Semester
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.model.Tag
import java.time.Instant

/** Guest namespace (R37). Account namespaces arrive with login, which waits for the API contract (R41). */
const val GUEST_NAMESPACE = "local"
const val INBOX_ID = "list-inbox"
const val DEFAULT_LIST_COLOR = 0xFF2E7D6B.toInt()

/**
 * One namespace's data as the UI sees it. Immutable; the repository swaps whole snapshots and persists the
 * difference transactionally. The home plan, calendar, search and widget all read this same snapshot, so an
 * edit shows up everywhere at once (R43).
 */
data class AppData(
    val namespace: String,
    val lists: List<EventList>,
    val events: List<Event>,
    val specs: List<ReminderSpec>,
    val overrides: List<OccurrenceOverride>,
    val semesters: List<Semester>,
    val sections: List<Section>,
    val courses: List<Course>,
    val slots: List<CourseSlot>,
    val courseExceptions: List<CourseException>,
    val holidaySettings: Map<HolidayCategory, CategorySetting>,
    val mutedHolidayKeys: Set<String>,
    val followShiftedWorkdays: Boolean,
    val tags: List<Tag> = emptyList(),
    val eventTags: List<EventTag> = emptyList(),
) {
    val activeEvents: List<Event> get() = events.filter { !it.deleted }
    val visibleLists: List<EventList> get() = lists.filter { !it.deleted }.sortedBy { it.sortOrder }

    /** The current semester; others are archived (page 11). */
    val semester: Semester? get() = semesters.firstOrNull { it.active && !it.deleted }
    val semesterSections: List<Section> get() = semester?.let { s -> sections.filter { it.semesterId == s.id }.sortedBy { it.index } } ?: emptyList()
    val semesterCourses: List<Course> get() = semester?.let { s -> courses.filter { !it.deleted && it.semesterId == s.id } } ?: emptyList()
    val semesterSlots: List<CourseSlot> get() = semesterCourses.map { it.id }.toSet().let { ids -> slots.filter { it.courseId in ids } }

    fun specsOf(eventId: String): List<ReminderSpec> = specs.filter { !it.deleted && it.sourceType == SourceType.EVENT && it.sourceId == eventId }
    fun list(id: String): EventList? = lists.firstOrNull { it.id == id && !it.deleted }
    fun listName(id: String): String = list(id)?.name ?: lists.firstOrNull { it.type == ListType.INBOX }?.name.orEmpty()
    fun listColor(id: String): Int = list(id)?.color ?: DEFAULT_LIST_COLOR
    fun tagsOf(eventId: String): List<Tag> = eventTags.filter { it.eventId == eventId }.mapNotNull { l -> tags.firstOrNull { it.id == l.tagId } }

    val isEmptyForOnboarding: Boolean
        get() = activeEvents.isEmpty() && semesterCourses.isEmpty() && holidaySettings.values.none { it.enabled }

    companion object {
        /** A fresh install: only the built-in inbox and the default (all off) holiday policy (R35). */
        fun empty(namespace: String, now: Instant, inboxName: String): AppData = AppData(
            namespace = namespace,
            lists = listOf(EventList(INBOX_ID, namespace, inboxName, DEFAULT_LIST_COLOR, ListType.INBOX, 0, now, now)),
            events = emptyList(), specs = emptyList(), overrides = emptyList(),
            semesters = emptyList(), sections = emptyList(), courses = emptyList(), slots = emptyList(), courseExceptions = emptyList(),
            holidaySettings = HolidayDefaults.initial(), mutedHolidayKeys = emptySet(), followShiftedWorkdays = false,
        )
    }
}
