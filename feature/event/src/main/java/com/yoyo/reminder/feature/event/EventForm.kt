package com.yoyo.reminder.feature.event

import com.yoyo.reminder.core.data.actions.ReminderDraft
import com.yoyo.reminder.core.domain.rule.Freq
import com.yoyo.reminder.core.domain.rule.RRuleParser
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.LeapPolicy
import com.yoyo.reminder.core.model.LunarAnchor
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class DateMode { TIMED, ALL_DAY, DATE_ONLY, NONE }

/** The repeat choices of R2.4, plus CUSTOM for an imported rule the presets cannot show (kept verbatim). */
enum class RepeatKind { NONE, DAILY, EVERY_N_DAYS, WORKDAYS, WEEKLY, MONTHLY_DAY, MONTHLY_LAST, LAST_WORKDAY, YEARLY, LUNAR, CUSTOM }

enum class EndKind { NEVER, COUNT, UNTIL }

/** Lunar date of a solar date, supplied by the ICU adapter (null on the JVM in tests). */
fun interface LunarOf {
    fun of(date: LocalDate): LunarAnchor?
}

/**
 * Everything the editor shows, as one immutable value: the single UiState of the edit page (PRD 1.1) and the
 * payload of its draft (R33).
 */
data class EventForm(
    val id: String,
    val title: String = "",
    val note: String = "",
    val listId: String,
    val mode: DateMode = DateMode.TIMED,
    val date: LocalDate,
    val time: LocalTime = LocalTime.of(DEFAULT_HOUR, 0),
    val endTime: LocalTime? = null,
    val repeat: RepeatKind = RepeatKind.NONE,
    val interval: Int = 2,
    val weekdays: Set<DayOfWeek> = emptySet(),
    val end: EndKind = EndKind.NEVER,
    val count: Int = DEFAULT_COUNT,
    val until: LocalDate = date.plusMonths(DEFAULT_UNTIL_MONTHS),
    val leapPolicy: LeapPolicy = LeapPolicy.SKIP,
    val customRrule: String? = null,
    val offsets: List<Long> = listOf(DEFAULT_OFFSET),
    val absolutes: List<LocalDateTime> = emptyList(),
    val alertMode: AlertMode = AlertMode.RING,
    val tagIds: Set<String> = emptySet(),
) {
    val reminderCount: Int get() = offsets.size + absolutes.size

    /** The RRULE text for RRULE-based choices, null otherwise. */
    fun rrule(): String? {
        val days = weekdays.ifEmpty { setOf(date.dayOfWeek) }.sorted().joinToString(",") { it.name.take(2) }
        val base = when (repeat) {
            RepeatKind.DAILY -> "FREQ=DAILY"
            RepeatKind.EVERY_N_DAYS -> "FREQ=DAILY;INTERVAL=${interval.coerceIn(2, MAX_INTERVAL)}"
            RepeatKind.WEEKLY -> "FREQ=WEEKLY;BYDAY=$days"
            RepeatKind.MONTHLY_DAY -> "FREQ=MONTHLY;BYMONTHDAY=${date.dayOfMonth}"
            RepeatKind.MONTHLY_LAST -> "FREQ=MONTHLY;BYMONTHDAY=-1"
            RepeatKind.YEARLY -> "FREQ=YEARLY"
            RepeatKind.CUSTOM -> return customRrule
            else -> return null
        }
        return when (end) {
            EndKind.NEVER -> base
            EndKind.COUNT -> "$base;COUNT=${count.coerceIn(1, MAX_COUNT)}"
            EndKind.UNTIL -> "$base;UNTIL=${UNTIL_FORMAT.format(until)}"
        }
    }

    fun ruleKind(): RuleKind = when (repeat) {
        RepeatKind.NONE -> RuleKind.NONE
        RepeatKind.WORKDAYS -> RuleKind.WORKDAYS_ONLY
        RepeatKind.LAST_WORKDAY -> RuleKind.LAST_WORKDAY_OF_MONTH
        RepeatKind.LUNAR -> RuleKind.LUNAR_YEARLY
        else -> RuleKind.RRULE
    }

    /** Applies the form onto [base] (keeps ids, timestamps and fields the form does not show). */
    fun toEvent(base: Event, lunar: LunarOf): Event {
        val dated = mode != DateMode.NONE
        val kind = if (dated) ruleKind() else RuleKind.NONE
        val anchor = if (kind == RuleKind.LUNAR_YEARLY) lunar.of(date)?.copy(leapPolicy = leapPolicy) else null
        val start = when (mode) {
            DateMode.TIMED -> date.atTime(time)
            DateMode.ALL_DAY -> date.atStartOfDay()
            DateMode.DATE_ONLY -> if (kind != RuleKind.NONE) date.atStartOfDay() else null
            DateMode.NONE -> null
        }
        return base.copy(
            title = title.trim(), note = note.trim(), listId = listId,
            startLocal = start,
            endLocal = if (mode == DateMode.TIMED) endTime?.let { e -> date.atTime(e).let { if (e.isBefore(time)) it.plusDays(1) else it } } else null,
            dueDateLocal = if (mode == DateMode.DATE_ONLY && kind == RuleKind.NONE) date else null,
            allDay = mode == DateMode.ALL_DAY || (mode == DateMode.DATE_ONLY && kind != RuleKind.NONE),
            ruleKind = kind, rrule = if (kind == RuleKind.RRULE) rrule() else null, lunarAnchor = anchor,
            exDatesLocal = if (kind == base.ruleKind) base.exDatesLocal else emptySet(),
        )
    }

    fun reminders(zone: ZoneId): List<ReminderDraft> = if (mode == DateMode.NONE) emptyList() else
        offsets.distinct().map { ReminderDraft(offsetMinutes = it, mode = alertMode) } +
            absolutes.distinct().map { ReminderDraft(absoluteAt = it.atZone(zone).toInstant(), mode = alertMode) }

    fun toJson(): String = JSONObject()
        .put("id", id).put("title", title).put("note", note).put("listId", listId).put("mode", mode.name).put("date", date.toString())
        .put("time", time.toString()).put("endTime", endTime?.toString()).put("repeat", repeat.name).put("interval", interval)
        .put("weekdays", JSONArray(weekdays.map { it.name })).put("end", end.name).put("count", count).put("until", until.toString())
        .put("leap", leapPolicy.name).put("custom", customRrule).put("offsets", JSONArray(offsets)).put("absolutes", JSONArray(absolutes.map { it.toString() }))
        .put("alert", alertMode.name).put("tags", JSONArray(tagIds.toList())).toString()

    companion object {
        const val DEFAULT_HOUR = 9
        const val DEFAULT_OFFSET = 10L
        const val DEFAULT_COUNT = 10
        const val DEFAULT_UNTIL_MONTHS = 3L
        const val MAX_INTERVAL = 365
        const val MAX_COUNT = 999
        private val UNTIL_FORMAT: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE

        fun fromJson(s: String): EventForm? = runCatching {
            val o = JSONObject(s)
            fun arr(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.get(it).toString() } }.orEmpty()
            EventForm(
                id = o.getString("id"), title = o.optString("title"), note = o.optString("note"), listId = o.getString("listId"),
                mode = DateMode.valueOf(o.getString("mode")), date = LocalDate.parse(o.getString("date")), time = LocalTime.parse(o.getString("time")),
                endTime = if (o.isNull("endTime")) null else LocalTime.parse(o.getString("endTime")),
                repeat = RepeatKind.valueOf(o.getString("repeat")), interval = o.optInt("interval", 2), weekdays = arr("weekdays").map(DayOfWeek::valueOf).toSet(),
                end = EndKind.valueOf(o.optString("end", EndKind.NEVER.name)), count = o.optInt("count", DEFAULT_COUNT), until = LocalDate.parse(o.getString("until")),
                leapPolicy = LeapPolicy.valueOf(o.optString("leap", LeapPolicy.SKIP.name)), customRrule = if (o.isNull("custom")) null else o.optString("custom"),
                offsets = arr("offsets").map { it.toLong() }, absolutes = arr("absolutes").map(LocalDateTime::parse),
                alertMode = AlertMode.valueOf(o.getString("alert")), tagIds = arr("tags").toSet(),
            )
        }.getOrNull()

        /** Reads an existing event back into the form; a rule the presets cannot represent stays CUSTOM, untouched. */
        fun from(e: Event, specs: List<ReminderSpec>, tagIds: Set<String>, zone: ZoneId, fallbackDate: LocalDate): EventForm {
            val mode = when {
                e.allDay -> DateMode.ALL_DAY
                e.startLocal != null -> DateMode.TIMED
                e.dueDateLocal != null -> DateMode.DATE_ONLY
                else -> DateMode.NONE
            }
            val date = e.startLocal?.toLocalDate() ?: e.dueDateLocal ?: fallbackDate
            var form = EventForm(
                id = e.id, title = e.title, note = e.note, listId = e.listId, mode = mode, date = date,
                time = e.startLocal?.toLocalTime()?.takeIf { !e.allDay } ?: LocalTime.of(DEFAULT_HOUR, 0),
                endTime = e.endLocal?.toLocalTime(),
                leapPolicy = e.lunarAnchor?.leapPolicy ?: LeapPolicy.SKIP,
                offsets = specs.mapNotNull { it.offsetMinutes }, absolutes = specs.mapNotNull { it.absoluteAt?.atZone(zone)?.toLocalDateTime() },
                alertMode = specs.firstOrNull()?.alertMode ?: AlertMode.RING, tagIds = tagIds,
            )
            form = when (e.ruleKind) {
                RuleKind.NONE -> form
                RuleKind.WORKDAYS_ONLY -> form.copy(repeat = RepeatKind.WORKDAYS)
                RuleKind.LAST_WORKDAY_OF_MONTH -> form.copy(repeat = RepeatKind.LAST_WORKDAY)
                RuleKind.LUNAR_YEARLY -> form.copy(repeat = RepeatKind.LUNAR)
                RuleKind.RRULE -> fromRrule(form, e.rrule.orEmpty())
            }
            return form
        }

        private fun fromRrule(form: EventForm, text: String): EventForm {
            val r = runCatching { RRuleParser.parse(text) }.getOrNull() ?: return form.copy(repeat = RepeatKind.CUSTOM, customRrule = text)
            val end = when {
                r.count != null -> EndKind.COUNT
                r.untilLocal != null || r.untilAt != null -> EndKind.UNTIL
                else -> EndKind.NEVER
            }
            val until = r.untilLocal?.toLocalDate() ?: form.until
            val endFields = form.copy(end = end, count = r.count ?: DEFAULT_COUNT, until = until)
            val simple = r.byMonth.isEmpty() && r.bySetPos.isEmpty() && r.byDay.none { it.ordinal != 0 }
            val kind = when {
                !simple -> null
                r.freq == Freq.DAILY && r.interval == 1 && r.byDay.isEmpty() -> RepeatKind.DAILY
                r.freq == Freq.DAILY && r.byDay.isEmpty() -> RepeatKind.EVERY_N_DAYS
                r.freq == Freq.WEEKLY && r.interval == 1 && r.byMonthDay.isEmpty() -> RepeatKind.WEEKLY
                r.freq == Freq.MONTHLY && r.interval == 1 && r.byMonthDay == listOf(-1) && r.byDay.isEmpty() -> RepeatKind.MONTHLY_LAST
                r.freq == Freq.MONTHLY && r.interval == 1 && r.byDay.isEmpty() && (r.byMonthDay.isEmpty() || r.byMonthDay == listOf(form.date.dayOfMonth)) -> RepeatKind.MONTHLY_DAY
                r.freq == Freq.YEARLY && r.interval == 1 && r.byDay.isEmpty() && r.byMonthDay.isEmpty() -> RepeatKind.YEARLY
                else -> null
            } ?: return form.copy(repeat = RepeatKind.CUSTOM, customRrule = text)
            return endFields.copy(repeat = kind, interval = r.interval, weekdays = r.byDay.map { it.day }.toSet())
        }
    }
}
