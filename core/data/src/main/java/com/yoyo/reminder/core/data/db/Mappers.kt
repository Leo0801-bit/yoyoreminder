package com.yoyo.reminder.core.data.db

import com.yoyo.reminder.core.data.security.FieldCipher
import com.yoyo.reminder.core.domain.holiday.CategorySetting
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.CourseException
import com.yoyo.reminder.core.model.CourseExceptionType
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.EventList
import com.yoyo.reminder.core.model.EventStatus
import com.yoyo.reminder.core.model.EventTag
import com.yoyo.reminder.core.model.HolidayCategory
import com.yoyo.reminder.core.model.LeapPolicy
import com.yoyo.reminder.core.model.ListType
import com.yoyo.reminder.core.model.LunarAnchor
import com.yoyo.reminder.core.model.OccurrenceOverride
import com.yoyo.reminder.core.model.OverrideAction
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.Section
import com.yoyo.reminder.core.model.Semester
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.model.Tag
import com.yoyo.reminder.core.model.WallClockMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Model <-> table rows. The only place that knows column formats and which fields are encrypted. */
class Mappers(private val cipher: FieldCipher) {
    private fun ms(i: Instant) = i.toEpochMilli()
    private fun inst(l: Long) = Instant.ofEpochMilli(l)

    fun list(e: EventList) = ListEntity(e.namespace, e.id, e.name, e.color, e.type.name, e.sortOrder, ms(e.createdAt), ms(e.updatedAt), e.version, e.deleted)
    fun list(r: ListEntity) = EventList(r.id, r.namespace, r.name, r.color, ListType.valueOf(r.type), r.sortOrder, inst(r.createdAt), inst(r.updatedAt), r.version, r.deleted)

    fun event(e: Event) = EventEntity(
        e.namespace, e.id, cipher.encrypt(e.namespace, e.title), cipher.encrypt(e.namespace, e.note),
        e.startLocal?.toString(), e.endLocal?.toString(), e.dueDateLocal?.toString(), e.startAt?.let(::ms), e.endAt?.let(::ms),
        e.allDay, e.tzId, e.wallClockMode.name, e.ruleKind.name, e.rrule, e.exDatesLocal.sorted().joinToString(SEP),
        e.lunarAnchor?.month, e.lunarAnchor?.day, e.lunarAnchor?.isLeapMonth, e.lunarAnchor?.leapPolicy?.name,
        e.listId, e.priority, e.status.name, e.pinned, e.favorite, e.sourceType.name, ms(e.createdAt), ms(e.updatedAt), e.version, e.deleted,
    )

    fun event(r: EventEntity) = Event(
        id = r.id, namespace = r.namespace, title = cipher.decrypt(r.namespace, r.titleEnc), note = cipher.decrypt(r.namespace, r.noteEnc),
        startLocal = r.startLocal?.let(LocalDateTime::parse), endLocal = r.endLocal?.let(LocalDateTime::parse), dueDateLocal = r.dueDateLocal?.let(LocalDate::parse),
        startAt = r.startAt?.let(::inst), endAt = r.endAt?.let(::inst), allDay = r.allDay, tzId = r.tzId, wallClockMode = WallClockMode.valueOf(r.wallClockMode),
        ruleKind = RuleKind.valueOf(r.ruleKind), rrule = r.rrule,
        exDatesLocal = r.exDatesLocal.split(SEP).filter { it.isNotBlank() }.map(LocalDateTime::parse).toSet(),
        lunarAnchor = if (r.lunarMonth != null && r.lunarDay != null) {
            LunarAnchor(r.lunarMonth, r.lunarDay, r.lunarLeap ?: false, r.lunarPolicy?.let(LeapPolicy::valueOf) ?: LeapPolicy.SKIP)
        } else null,
        listId = r.listId, priority = r.priority, status = EventStatus.valueOf(r.status), pinned = r.pinned, favorite = r.favorite,
        sourceType = SourceType.valueOf(r.sourceType), createdAt = inst(r.createdAt), updatedAt = inst(r.updatedAt), version = r.version, deleted = r.deleted,
    )

    fun spec(s: ReminderSpec) = SpecEntity(
        s.namespace, s.id, s.sourceType.name, s.sourceId, s.offsetMinutes, s.absoluteAt?.let(::ms), s.alertMode.name, s.soundUri,
        ms(s.createdAt), ms(s.updatedAt), s.version, s.deleted,
    )

    fun spec(r: SpecEntity) = ReminderSpec(
        r.id, r.namespace, SourceType.valueOf(r.sourceType), r.sourceId, r.offsetMinutes, r.absoluteAt?.let(::inst), AlertMode.valueOf(r.alertMode),
        r.soundUri, inst(r.createdAt), inst(r.updatedAt), r.version, r.deleted,
    )

    fun override(o: OccurrenceOverride) = OverrideEntity(
        o.namespace, o.id, o.eventId, o.occurrenceLocal.toString(), o.action.name, o.newStartLocal?.toString(), ms(o.createdAt), ms(o.updatedAt), o.version, o.deleted,
    )

    fun override(r: OverrideEntity) = OccurrenceOverride(
        r.id, r.namespace, r.eventId, LocalDateTime.parse(r.occurrenceLocal), OverrideAction.valueOf(r.action), r.newStartLocal?.let(LocalDateTime::parse),
        inst(r.createdAt), inst(r.updatedAt), r.version, r.deleted,
    )

    fun semester(s: Semester) = SemesterEntity(s.namespace, s.id, s.name, s.firstMondayLocal.toString(), s.totalWeeks, s.active, ms(s.createdAt), ms(s.updatedAt), s.version, s.deleted)
    fun semester(r: SemesterEntity) = Semester(r.id, r.namespace, r.name, LocalDate.parse(r.firstMondayLocal), r.totalWeeks, r.active, inst(r.createdAt), inst(r.updatedAt), r.version, r.deleted)

    fun section(ns: String, s: Section) = SectionEntity(ns, s.id, s.semesterId, s.index, s.startLocal.toString(), s.endLocal.toString())
    fun section(r: SectionEntity) = Section(r.id, r.semesterId, r.idx, LocalTime.parse(r.startLocal), LocalTime.parse(r.endLocal))

    fun course(c: Course) = CourseEntity(
        c.namespace, c.id, c.semesterId, c.name, c.teacher, c.location, c.color, c.leadMinutes.joinToString(SEP), c.alertMode.name,
        ms(c.createdAt), ms(c.updatedAt), c.version, c.deleted,
    )

    fun course(r: CourseEntity) = Course(
        r.id, r.namespace, r.semesterId, r.name, r.teacher, r.location, r.color, r.leadMinutes.split(SEP).filter { it.isNotBlank() }.map { it.toLong() },
        AlertMode.valueOf(r.alertMode), inst(r.createdAt), inst(r.updatedAt), r.version, r.deleted,
    )

    fun slot(ns: String, s: CourseSlot) = SlotEntity(ns, s.id, s.courseId, s.weekday.name, s.startSection, s.endSection, s.weekPattern, s.locationOverride)
    fun slot(r: SlotEntity) = CourseSlot(r.id, r.courseId, DayOfWeek.valueOf(r.weekday), r.startSection, r.endSection, r.weekPattern, r.locationOverride)

    fun courseException(ns: String, e: CourseException) = CourseExceptionEntity(
        ns, e.id, e.courseId, e.dateLocal.toString(), e.type.name, e.targetWeekday?.name,
        e.newSlot?.let {
            org.json.JSONObject().put("id", it.id).put("courseId", it.courseId).put("weekday", it.weekday.name).put("start", it.startSection)
                .put("end", it.endSection).put("weeks", it.weekPattern).put("location", it.locationOverride).toString()
        },
    )

    fun courseException(r: CourseExceptionEntity) = CourseException(
        r.id, r.courseId, LocalDate.parse(r.dateLocal), CourseExceptionType.valueOf(r.type), r.targetWeekday?.let(DayOfWeek::valueOf),
        r.newSlot?.let { org.json.JSONObject(it) }?.let { o ->
            CourseSlot(
                o.getString("id"), o.getString("courseId"), DayOfWeek.valueOf(o.getString("weekday")), o.getInt("start"), o.getInt("end"),
                o.getString("weeks"), if (o.isNull("location")) null else o.optString("location"),
            )
        },
    )

    fun holiday(ns: String, s: CategorySetting) = HolidaySettingEntity(ns, s.category.name, s.enabled, s.leadDays.joinToString(SEP), s.fireTimeLocal.toString(), s.alertMode.name)
    fun holiday(r: HolidaySettingEntity) = CategorySetting(
        HolidayCategory.valueOf(r.category), r.enabled, r.leadDays.split(SEP).filter { it.isNotBlank() }.map { it.toInt() }, LocalTime.parse(r.fireTimeLocal), AlertMode.valueOf(r.alertMode),
    )

    fun tag(t: Tag) = TagEntity(t.namespace, t.id, t.name, t.color)
    fun tag(r: TagEntity) = Tag(r.id, r.namespace, r.name, r.color)
    fun eventTag(ns: String, l: EventTag) = EventTagEntity(ns, l.eventId, l.tagId)
    fun eventTag(r: EventTagEntity) = EventTag(r.eventId, r.tagId)

    companion object {
        private const val SEP = ","
    }
}
