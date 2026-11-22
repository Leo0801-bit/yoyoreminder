package com.yoyo.reminder.core.domain.importing

import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class IcsExportResult(val text: String, val exported: Int, val skippedUnsupportedRule: List<String>, val skippedUndated: Int)

/**
 * ICS export for calendar interoperability (PRD R27.5, 30.4). Not a full backup: alert modes, lists, courses and
 * holiday choices are app-specific and not kept. Rules standard RRULE cannot express (workdays only, last workday
 * of the month, lunar yearly) are reported instead of being approximated. Undated inbox tasks have no DTSTART
 * and are skipped. Wall-clock events are written as floating local times (RFC 5545 form 1).
 */
object IcsExporter {
    private val local = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val date = DateTimeFormatter.BASIC_ISO_DATE
    private const val MAX_LINE_OCTETS = 75

    fun export(events: List<Event>, specs: List<ReminderSpec>, now: Instant, productId: String = "-//Yoyo//Reminder//ZH"): IcsExportResult {
        val lines = mutableListOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:$productId", "CALSCALE:GREGORIAN")
        val unsupported = mutableListOf<String>()
        var undated = 0
        var exported = 0
        val stamp = local.format(LocalDateTime.ofInstant(now, ZoneOffset.UTC)) + "Z"
        for (e in events.filter { !it.deleted }) {
            if (e.ruleKind != RuleKind.NONE && e.ruleKind != RuleKind.RRULE) { unsupported += e.title; continue }
            val start = e.startLocal ?: e.dueDateLocal?.atStartOfDay()
            if (start == null) { undated++; continue }
            val allDay = e.allDay || e.startLocal == null
            lines += "BEGIN:VEVENT"
            lines += "UID:${e.id}@yoyo"
            lines += "DTSTAMP:$stamp"
            lines += "SUMMARY:${escape(e.title)}"
            if (e.note.isNotBlank()) lines += "DESCRIPTION:${escape(e.note)}"
            if (allDay) {
                lines += "DTSTART;VALUE=DATE:${date.format(start.toLocalDate())}"
                lines += "DTEND;VALUE=DATE:${date.format(start.toLocalDate().plusDays(1))}"
            } else {
                lines += "DTSTART:${local.format(start)}"
                e.endLocal?.let { lines += "DTEND:${local.format(it)}" }
            }
            val rule = e.rrule
            if (e.ruleKind == RuleKind.RRULE && rule != null) lines += "RRULE:${rule.removePrefix("RRULE:")}"
            if (e.exDatesLocal.isNotEmpty()) {
                lines += if (allDay) "EXDATE;VALUE=DATE:" + e.exDatesLocal.sorted().joinToString(",") { date.format(it.toLocalDate()) }
                else "EXDATE:" + e.exDatesLocal.sorted().joinToString(",") { local.format(it) }
            }
            for (s in specs.filter { !it.deleted && it.sourceId == e.id }) {
                val offset = s.offsetMinutes ?: continue
                lines += listOf("BEGIN:VALARM", "ACTION:DISPLAY", "DESCRIPTION:${escape(e.title)}", "TRIGGER:-PT${offset}M", "END:VALARM")
            }
            lines += "END:VEVENT"
            exported++
        }
        lines += "END:VCALENDAR"
        return IcsExportResult(lines.joinToString("\r\n") { fold(it) } + "\r\n", exported, unsupported, undated)
    }

    /** RFC 5545 3.3.11 text escaping. */
    fun escape(s: String): String = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\\n").replace("\n", "\\n")

    /** RFC 5545 3.1 line folding at 75 octets, never splitting a UTF-8 character. */
    fun fold(line: String): String {
        val out = StringBuilder()
        var octets = 0
        var i = 0
        while (i < line.length) {
            val cp = line.codePointAt(i)
            val chars = Character.charCount(cp)
            val size = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            if (octets + size > MAX_LINE_OCTETS) {
                out.append("\r\n ")
                octets = 1
            }
            out.appendCodePoint(cp)
            octets += size
            i += chars
        }
        return out.toString()
    }
}
