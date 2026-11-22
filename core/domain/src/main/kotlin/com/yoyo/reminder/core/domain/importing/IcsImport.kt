package com.yoyo.reminder.core.domain.importing

import com.yoyo.reminder.core.domain.rule.RRuleParser
import com.yoyo.reminder.core.domain.rule.RuleRejectedException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class IcsEvent(
    val uid: String,
    val summary: String,
    val description: String,
    val location: String,
    val startLocal: LocalDateTime,
    val endLocal: LocalDateTime?,
    /** Null for floating times; UTC for "Z" times; the TZID zone otherwise. */
    val zone: ZoneId?,
    val allDay: Boolean,
    val rrule: String?,
    val exDatesLocal: Set<LocalDateTime>,
) {
    val startAt: Instant? get() = zone?.let { startLocal.atZone(it).toInstant() }
}

data class IcsError(val uid: String?, val line: Int, val reason: String)

data class IcsImportResult(
    val events: List<IcsEvent>,
    val errors: List<IcsError>,
    /** Properties and components that were ignored, with counts, shown in the preview (T19). */
    val ignored: Map<String, Int>,
)

/**
 * ics import of PRD 8.1 / R28.1 as revised by T19: only unsupported RRULE parts are errors, and they
 * reject that one event, not the whole file. Other unknown properties (VALARM, ATTENDEE, X-*) are
 * ignored and summarised. TZID must resolve to a zone (IANA name, or a VTIMEZONE with a fixed offset).
 */
object IcsImporter {
    private val known = setOf(
        "BEGIN", "END", "UID", "SUMMARY", "DESCRIPTION", "LOCATION", "DTSTART", "DTEND", "RRULE", "EXDATE",
        "TZID", "TZOFFSETTO", "TZOFFSETFROM", "DTSTAMP", "VERSION", "PRODID", "CALSCALE", "METHOD",
    )
    private val basic = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val basicDate = DateTimeFormatter.BASIC_ISO_DATE

    private data class Line(val number: Int, val name: String, val params: Map<String, String>, val value: String)

    fun import(text: String): IcsImportResult {
        val lines = unfold(text)
        val ignored = LinkedHashMap<String, Int>()
        fun ignore(what: String) { ignored[what] = (ignored[what] ?: 0) + 1 }

        val customZones = HashMap<String, ZoneId>()
        val events = ArrayList<IcsEvent>()
        val errors = ArrayList<IcsError>()
        val stack = ArrayDeque<String>()
        var current = ArrayList<Line>()
        var tzName: String? = null

        for (l in lines) {
            when (l.name) {
                "BEGIN" -> {
                    val comp = l.value.uppercase()
                    if (comp !in setOf("VCALENDAR", "VEVENT", "VTIMEZONE", "STANDARD", "DAYLIGHT")) ignore(comp)
                    if (comp == "VEVENT") current = ArrayList()
                    stack.addLast(comp)
                }
                "END" -> {
                    val comp = stack.removeLastOrNull()
                    if (comp == "VEVENT") toEvent(current, customZones).fold({ events += it }, { errors += it })
                    if (comp == "VTIMEZONE") tzName = null
                }
                else -> {
                    val inside = stack.lastOrNull()
                    val skipping = stack.any { it !in setOf("VCALENDAR", "VEVENT", "VTIMEZONE", "STANDARD", "DAYLIGHT") }
                    when {
                        skipping -> Unit
                        inside == "VTIMEZONE" && l.name == "TZID" -> tzName = l.value
                        inside == "STANDARD" && l.name == "TZOFFSETTO" && tzName != null && stack.none { it == "DAYLIGHT" } ->
                            customZones.putIfAbsent(tzName!!, ZoneOffset.of(l.value.let { it.substring(0, 3) + ":" + it.substring(3, 5) }))
                        inside == "DAYLIGHT" -> tzName?.let { customZones.remove(it); tzName = null } // DST rules: only IANA names are trusted
                        inside == "VEVENT" -> {
                            current += l
                            if (l.name !in known) ignore(l.name)
                        }
                        l.name !in known -> ignore(l.name)
                    }
                }
            }
        }
        return IcsImportResult(events, errors, ignored)
    }

    private fun <A, B> Pair<A?, B?>.fold(ok: (A) -> Unit, err: (B) -> Unit) {
        first?.let(ok)
        second?.let(err)
    }

    private fun toEvent(lines: List<Line>, zones: Map<String, ZoneId>): Pair<IcsEvent?, IcsError?> {
        fun prop(name: String) = lines.firstOrNull { it.name == name }
        val uid = prop("UID")?.value ?: "line-${lines.firstOrNull()?.number ?: 0}"
        val line = lines.firstOrNull()?.number ?: 0
        val start = prop("DTSTART") ?: return null to IcsError(uid, line, "缺少 DTSTART")
        return try {
            val (startLocal, zone, allDay) = parseDateTime(start, zones)
            val end = prop("DTEND")?.let { parseDateTime(it, zones).first }
            val rrule = prop("RRULE")?.value?.also { RRuleParser.parse(it) }
            val exDates = lines.filter { it.name == "EXDATE" }.flatMap { l ->
                l.value.split(',').map { v -> parseDateTime(l.copy(value = v), zones).let { (dt, z, _) -> convert(dt, z, zone) } }
            }.toSet()
            IcsEvent(uid, prop("SUMMARY")?.value.orEmpty().unescape(), prop("DESCRIPTION")?.value.orEmpty().unescape(),
                prop("LOCATION")?.value.orEmpty().unescape(), startLocal, end, zone, allDay, rrule, exDates) to null
        } catch (e: RuleRejectedException) {
            null to IcsError(uid, line, "不支持的重复规则字段：${e.field}")
        } catch (e: IllegalArgumentException) {
            null to IcsError(uid, line, e.message ?: "无法解析")
        } catch (e: java.time.DateTimeException) {
            null to IcsError(uid, line, "时间无法解析：${e.message}")
        }
    }

    /** EXDATE values are compared in the event's own wall-clock time. */
    private fun convert(dt: LocalDateTime, from: ZoneId?, to: ZoneId?): LocalDateTime =
        if (from == null || to == null || from == to) dt else dt.atZone(from).withZoneSameInstant(to).toLocalDateTime()

    private fun parseDateTime(l: Line, zones: Map<String, ZoneId>): Triple<LocalDateTime, ZoneId?, Boolean> {
        val v = l.value.trim()
        if (l.params["VALUE"] == "DATE" || v.matches(Regex("^\\d{8}$"))) {
            return Triple(LocalDate.parse(v, basicDate).atStartOfDay(), null, true)
        }
        if (v.endsWith("Z")) return Triple(LocalDateTime.parse(v.dropLast(1), basic), ZoneOffset.UTC, false)
        val tz = l.params["TZID"]?.let { id ->
            zones[id] ?: runCatching { ZoneId.of(id) }.getOrNull() ?: throw IllegalArgumentException("未知时区 TZID=$id")
        }
        return Triple(LocalDateTime.parse(v, basic), tz, false)
    }

    private fun String.unescape() = replace("\\n", "\n").replace("\\N", "\n").replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\")

    private fun unfold(text: String): List<Line> {
        val physical = text.replace("\r\n", "\n").split('\n')
        val logical = ArrayList<Pair<Int, StringBuilder>>()
        for ((i, raw) in physical.withIndex()) {
            if ((raw.startsWith(" ") || raw.startsWith("\t")) && logical.isNotEmpty()) logical.last().second.append(raw.substring(1))
            else if (raw.isNotBlank()) logical += (i + 1) to StringBuilder(raw)
        }
        return logical.mapNotNull { (n, sb) ->
            val s = sb.toString()
            val colon = s.indexOf(':').takeIf { it > 0 } ?: return@mapNotNull null
            val head = s.substring(0, colon).split(';')
            val params = head.drop(1).mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].uppercase() to it[1].trim('"') } }.toMap()
            Line(n, head[0].uppercase(), params, s.substring(colon + 1))
        }
    }
}
