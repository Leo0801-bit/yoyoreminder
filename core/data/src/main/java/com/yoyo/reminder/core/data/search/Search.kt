package com.yoyo.reminder.core.data.search

import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.EventStatus

/** Global search over the current namespace (page 23): titles, notes, tags, lists, courses, teachers, rooms. */
object Search {
    sealed interface Hit {
        data class EventHit(val event: Event, val matchedIn: Field) : Hit
        data class CourseHit(val course: Course, val matchedIn: Field) : Hit
    }

    enum class Field { TITLE, NOTE, TAG, LIST, COURSE, TEACHER, LOCATION }

    data class Filters(val listId: String? = null, val tagId: String? = null, val includeCompleted: Boolean = true, val includeCourses: Boolean = true)

    fun query(data: AppData, text: String, filters: Filters = Filters()): List<Hit> {
        val q = text.trim()
        if (q.isEmpty() && filters.listId == null && filters.tagId == null) return emptyList()
        fun has(s: String) = q.isEmpty() || s.contains(q, ignoreCase = true)
        val events = data.activeEvents.asSequence()
            .filter { filters.listId == null || it.listId == filters.listId }
            .filter { filters.tagId == null || data.eventTags.any { l -> l.eventId == it.id && l.tagId == filters.tagId } }
            .filter { filters.includeCompleted || it.status != EventStatus.COMPLETED }
            .mapNotNull { e ->
                when {
                    has(e.title) -> Hit.EventHit(e, Field.TITLE)
                    q.isNotEmpty() && has(e.note) -> Hit.EventHit(e, Field.NOTE)
                    q.isNotEmpty() && data.tagsOf(e.id).any { has(it.name) } -> Hit.EventHit(e, Field.TAG)
                    q.isNotEmpty() && has(data.listName(e.listId)) -> Hit.EventHit(e, Field.LIST)
                    else -> null
                }
            }
        val courses = if (!filters.includeCourses || filters.listId != null || filters.tagId != null || q.isEmpty()) emptySequence() else
            data.semesterCourses.asSequence().mapNotNull { c ->
                when {
                    has(c.name) -> Hit.CourseHit(c, Field.COURSE)
                    has(c.teacher) -> Hit.CourseHit(c, Field.TEACHER)
                    has(c.location) -> Hit.CourseHit(c, Field.LOCATION)
                    else -> null
                }
            }
        return (events + courses).toList()
    }
}
