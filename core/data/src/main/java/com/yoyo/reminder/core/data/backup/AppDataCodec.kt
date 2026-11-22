package com.yoyo.reminder.core.data.backup

import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.domain.backup.BackupRecord
import com.yoyo.reminder.core.domain.holiday.CategorySetting
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.CourseException
import com.yoyo.reminder.core.model.CourseExceptionType
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.EventList
import com.yoyo.reminder.core.model.EventStatus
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
import com.yoyo.reminder.core.model.EventTag
import com.yoyo.reminder.core.model.WallClockMode
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Table-wise JSON form of [AppData]. The same rows feed the local data file and the
 * `.yoyobackup` payload (BackupContent tables of PRD 30.4), so both stay in one format.
 */
object AppDataCodec {
    const val SCHEMA_VERSION = 1

    fun toTables(d: AppData): Map<String, List<BackupRecord>> = mapOf(
        "lists" to d.lists.map { BackupRecord(it.id, list(it).toString()) },
        "events" to d.events.map { BackupRecord(it.id, event(it).toString()) },
        "reminder_specs" to d.specs.map { BackupRecord(it.id, spec(it).toString()) },
        "overrides" to d.overrides.map { BackupRecord(it.id, override(it).toString()) },
        "semesters" to d.semesters.map { BackupRecord(it.id, semester(it).toString()) },
        "sections" to d.sections.map { BackupRecord(it.id, section(it).toString()) },
        "courses" to d.courses.map { BackupRecord(it.id, course(it).toString()) },
        "course_slots" to d.slots.map { BackupRecord(it.id, slot(it).toString()) },
        "course_exceptions" to d.courseExceptions.map { BackupRecord(it.id, exception(it).toString()) },
        "tags" to d.tags.map { BackupRecord(it.id, JSONObject().put("id", it.id).put("namespace", it.namespace).put("name", it.name).put("color", it.color).toString()) },
        "event_tags" to d.eventTags.map { BackupRecord("${it.eventId}|${it.tagId}", JSONObject().put("eventId", it.eventId).put("tagId", it.tagId).toString()) },
        "holiday_settings" to d.holidaySettings.values.map { BackupRecord(it.category.name, setting(it).toString()) },
        "preferences" to listOf(
            BackupRecord(
                "prefs",
                JSONObject().put("mutedHolidayKeys", JSONArray(d.mutedHolidayKeys.sorted())).put("followShiftedWorkdays", d.followShiftedWorkdays).toString(),
            ),
        ),
    )

    /** Rebuilds a snapshot; tables missing from [t] keep the values of [fallback]. */
    fun fromTables(t: Map<String, List<BackupRecord>>, fallback: AppData): AppData {
        fun <T> rows(name: String, f: (JSONObject) -> T): List<T>? = t[name]?.map { f(JSONObject(it.json)) }
        val prefs = t["preferences"]?.firstOrNull()?.let { JSONObject(it.json) }
        return AppData(
            namespace = fallback.namespace,
            lists = rows("lists", ::list) ?: fallback.lists,
            events = rows("events", ::event) ?: fallback.events,
            specs = rows("reminder_specs", ::spec) ?: fallback.specs,
            overrides = rows("overrides", ::override) ?: fallback.overrides,
            semesters = rows("semesters", ::semester) ?: fallback.semesters,
            sections = rows("sections", ::section) ?: fallback.sections,
            courses = rows("courses", ::course) ?: fallback.courses,
            slots = rows("course_slots", ::slot) ?: fallback.slots,
            courseExceptions = rows("course_exceptions", ::exception) ?: fallback.courseExceptions,
            holidaySettings = rows("holiday_settings", ::setting)?.associateBy { it.category } ?: fallback.holidaySettings,
            mutedHolidayKeys = prefs?.optJSONArray("mutedHolidayKeys")?.strings()?.toSet() ?: fallback.mutedHolidayKeys,
            followShiftedWorkdays = prefs?.optBoolean("followShiftedWorkdays", fallback.followShiftedWorkdays) ?: fallback.followShiftedWorkdays,
            tags = rows("tags") { Tag(it.getString("id"), it.getString("namespace"), it.getString("name"), it.getInt("color")) } ?: fallback.tags,
            eventTags = rows("event_tags") { EventTag(it.getString("eventId"), it.getString("tagId")) } ?: fallback.eventTags,
        )
    }

    fun encodeFile(d: AppData): String {
        val root = JSONObject().put("schema", SCHEMA_VERSION)
        val tables = JSONObject()
        toTables(d).forEach { (name, rows) -> tables.put(name, JSONArray(rows.map { JSONObject().put("id", it.id).put("json", it.json) })) }
        return root.put("tables", tables).toString()
    }

    fun decodeFile(text: String): Map<String, List<BackupRecord>> {
        val tables = JSONObject(text).getJSONObject("tables")
        return tables.keys().asSequence().associateWith { name ->
            val arr = tables.getJSONArray(name)
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> BackupRecord(o.getString("id"), o.getString("json")) } }
        }
    }

    // ---- entity codecs ------------------------------------------------------------------

    private fun JSONObject.syncFields(id: String, ns: String, c: Instant, u: Instant, v: Long, del: Boolean) =
        put("id", id).put("namespace", ns).put("createdAt", c.toString()).put("updatedAt", u.toString()).put("version", v).put("deleted", del)

    private fun JSONObject.str(k: String): String? = if (isNull(k) || !has(k)) null else getString(k)
    private fun JSONObject.instant(k: String): Instant = Instant.parse(getString(k))
    private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

    private fun list(e: EventList) = JSONObject().syncFields(e.id, e.namespace, e.createdAt, e.updatedAt, e.version, e.deleted)
        .put("name", e.name).put("color", e.color).put("type", e.type.name).put("sortOrder", e.sortOrder)

    private fun list(o: JSONObject) = EventList(
        o.getString("id"), o.getString("namespace"), o.getString("name"), o.getInt("color"), ListType.valueOf(o.getString("type")),
        o.getInt("sortOrder"), o.instant("createdAt"), o.instant("updatedAt"), o.getLong("version"), o.getBoolean("deleted"),
    )

    private fun event(e: Event) = JSONObject().syncFields(e.id, e.namespace, e.createdAt, e.updatedAt, e.version, e.deleted)
        .put("title", e.title).put("note", e.note)
        .put("startLocal", e.startLocal?.toString()).put("endLocal", e.endLocal?.toString()).put("dueDateLocal", e.dueDateLocal?.toString())
        .put("startAt", e.startAt?.toString()).put("endAt", e.endAt?.toString()).put("allDay", e.allDay).put("tzId", e.tzId)
        .put("wallClockMode", e.wallClockMode.name).put("ruleKind", e.ruleKind.name).put("rrule", e.rrule)
        .put("exDatesLocal", JSONArray(e.exDatesLocal.map { it.toString() }))
        .put("lunarAnchor", e.lunarAnchor?.let { JSONObject().put("month", it.month).put("day", it.day).put("leap", it.isLeapMonth).put("policy", it.leapPolicy.name) })
        .put("listId", e.listId).put("priority", e.priority).put("status", e.status.name).put("pinned", e.pinned).put("favorite", e.favorite)
        .put("sourceType", e.sourceType.name)

    private fun event(o: JSONObject) = Event(
        id = o.getString("id"), namespace = o.getString("namespace"), title = o.getString("title"), note = o.optString("note"),
        startLocal = o.str("startLocal")?.let(LocalDateTime::parse), endLocal = o.str("endLocal")?.let(LocalDateTime::parse),
        dueDateLocal = o.str("dueDateLocal")?.let(LocalDate::parse), startAt = o.str("startAt")?.let(Instant::parse),
        endAt = o.str("endAt")?.let(Instant::parse), allDay = o.optBoolean("allDay"), tzId = o.str("tzId"),
        wallClockMode = WallClockMode.valueOf(o.getString("wallClockMode")), ruleKind = RuleKind.valueOf(o.getString("ruleKind")),
        rrule = o.str("rrule"), exDatesLocal = o.optJSONArray("exDatesLocal")?.strings()?.map(LocalDateTime::parse)?.toSet() ?: emptySet(),
        lunarAnchor = o.optJSONObject("lunarAnchor")?.let {
            LunarAnchor(it.getInt("month"), it.getInt("day"), it.optBoolean("leap"), LeapPolicy.valueOf(it.optString("policy", LeapPolicy.SKIP.name)))
        },
        listId = o.getString("listId"), priority = o.optInt("priority"), status = EventStatus.valueOf(o.getString("status")),
        pinned = o.optBoolean("pinned"), favorite = o.optBoolean("favorite"), sourceType = SourceType.valueOf(o.getString("sourceType")),
        createdAt = o.instant("createdAt"), updatedAt = o.instant("updatedAt"), version = o.getLong("version"), deleted = o.getBoolean("deleted"),
    )

    private fun spec(s: ReminderSpec) = JSONObject().syncFields(s.id, s.namespace, s.createdAt, s.updatedAt, s.version, s.deleted)
        .put("sourceType", s.sourceType.name).put("sourceId", s.sourceId).put("offsetMinutes", s.offsetMinutes)
        .put("absoluteAt", s.absoluteAt?.toString()).put("alertMode", s.alertMode.name).put("soundUri", s.soundUri)

    private fun spec(o: JSONObject) = ReminderSpec(
        o.getString("id"), o.getString("namespace"), SourceType.valueOf(o.getString("sourceType")), o.getString("sourceId"),
        if (o.has("offsetMinutes") && !o.isNull("offsetMinutes")) o.getLong("offsetMinutes") else null,
        o.str("absoluteAt")?.let(Instant::parse), AlertMode.valueOf(o.getString("alertMode")), o.str("soundUri"),
        o.instant("createdAt"), o.instant("updatedAt"), o.getLong("version"), o.getBoolean("deleted"),
    )

    private fun override(v: OccurrenceOverride) = JSONObject().syncFields(v.id, v.namespace, v.createdAt, v.updatedAt, v.version, v.deleted)
        .put("eventId", v.eventId).put("occurrenceLocal", v.occurrenceLocal.toString()).put("action", v.action.name)
        .put("newStartLocal", v.newStartLocal?.toString())

    private fun override(o: JSONObject) = OccurrenceOverride(
        o.getString("id"), o.getString("namespace"), o.getString("eventId"), LocalDateTime.parse(o.getString("occurrenceLocal")),
        OverrideAction.valueOf(o.getString("action")), o.str("newStartLocal")?.let(LocalDateTime::parse),
        o.instant("createdAt"), o.instant("updatedAt"), o.getLong("version"), o.getBoolean("deleted"),
    )

    private fun semester(s: Semester) = JSONObject().syncFields(s.id, s.namespace, s.createdAt, s.updatedAt, s.version, s.deleted)
        .put("name", s.name).put("firstMondayLocal", s.firstMondayLocal.toString()).put("totalWeeks", s.totalWeeks).put("active", s.active)

    private fun semester(o: JSONObject) = Semester(
        o.getString("id"), o.getString("namespace"), o.getString("name"), LocalDate.parse(o.getString("firstMondayLocal")),
        o.getInt("totalWeeks"), o.getBoolean("active"), o.instant("createdAt"), o.instant("updatedAt"), o.getLong("version"), o.getBoolean("deleted"),
    )

    private fun section(s: Section) = JSONObject().put("id", s.id).put("semesterId", s.semesterId).put("index", s.index)
        .put("startLocal", s.startLocal.toString()).put("endLocal", s.endLocal.toString())

    private fun section(o: JSONObject) = Section(
        o.getString("id"), o.getString("semesterId"), o.getInt("index"), LocalTime.parse(o.getString("startLocal")), LocalTime.parse(o.getString("endLocal")),
    )

    private fun course(c: Course) = JSONObject().syncFields(c.id, c.namespace, c.createdAt, c.updatedAt, c.version, c.deleted)
        .put("semesterId", c.semesterId).put("name", c.name).put("teacher", c.teacher).put("location", c.location).put("color", c.color)
        .put("leadMinutes", JSONArray(c.leadMinutes)).put("alertMode", c.alertMode.name)

    private fun course(o: JSONObject) = Course(
        o.getString("id"), o.getString("namespace"), o.getString("semesterId"), o.getString("name"), o.optString("teacher"),
        o.optString("location"), o.optInt("color"),
        o.optJSONArray("leadMinutes")?.let { a -> (0 until a.length()).map { a.getLong(it) } } ?: listOf(15),
        AlertMode.valueOf(o.getString("alertMode")), o.instant("createdAt"), o.instant("updatedAt"), o.getLong("version"), o.getBoolean("deleted"),
    )

    private fun slot(s: CourseSlot) = JSONObject().put("id", s.id).put("courseId", s.courseId).put("weekday", s.weekday.name)
        .put("startSection", s.startSection).put("endSection", s.endSection).put("weekPattern", s.weekPattern).put("locationOverride", s.locationOverride)

    private fun slot(o: JSONObject) = CourseSlot(
        o.getString("id"), o.getString("courseId"), DayOfWeek.valueOf(o.getString("weekday")), o.getInt("startSection"),
        o.getInt("endSection"), o.getString("weekPattern"), o.str("locationOverride"),
    )

    private fun exception(e: CourseException) = JSONObject().put("id", e.id).put("courseId", e.courseId).put("dateLocal", e.dateLocal.toString())
        .put("type", e.type.name).put("targetWeekday", e.targetWeekday?.name).put("newSlot", e.newSlot?.let(::slot))

    private fun exception(o: JSONObject) = CourseException(
        o.getString("id"), o.str("courseId"), LocalDate.parse(o.getString("dateLocal")), CourseExceptionType.valueOf(o.getString("type")),
        o.str("targetWeekday")?.let(DayOfWeek::valueOf), o.optJSONObject("newSlot")?.let(::slot),
    )

    private fun setting(s: CategorySetting) = JSONObject().put("category", s.category.name).put("enabled", s.enabled)
        .put("leadDays", JSONArray(s.leadDays)).put("fireTimeLocal", s.fireTimeLocal.toString()).put("alertMode", s.alertMode.name)

    private fun setting(o: JSONObject) = CategorySetting(
        HolidayCategory.valueOf(o.getString("category")), o.getBoolean("enabled"),
        o.getJSONArray("leadDays").let { a -> (0 until a.length()).map { a.getInt(it) } },
        LocalTime.parse(o.getString("fireTimeLocal")), AlertMode.valueOf(o.getString("alertMode")),
    )
}
