package com.yoyo.reminder.core.domain.rule

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class Freq { DAILY, WEEKLY, MONTHLY, YEARLY }

/** A BYDAY entry: [ordinal] 0 means "every such weekday", otherwise the nth (negative counts from the end). */
data class WeekdayNum(val ordinal: Int, val day: DayOfWeek)

/** The restricted RRULE subset of PRD 3.1. EXDATE lives on the event, not in the rule. */
data class RRule(
    val freq: Freq,
    val interval: Int = 1,
    val byDay: List<WeekdayNum> = emptyList(),
    val byMonthDay: List<Int> = emptyList(),
    val byMonth: List<Int> = emptyList(),
    val bySetPos: List<Int> = emptyList(),
    val count: Int? = null,
    /** UNTIL given as a UTC instant ("...Z"). */
    val untilAt: Instant? = null,
    /** UNTIL given as a floating date-time or a date (treated as end of that day). */
    val untilLocal: LocalDateTime? = null,
    val wkst: DayOfWeek = DayOfWeek.MONDAY,
) {
    fun untilIn(zone: ZoneId): LocalDateTime? = untilAt?.atZone(zone)?.toLocalDateTime() ?: untilLocal
}

/** Thrown for anything outside the supported subset; never silently ignored (PRD 3.1 step 1, R28.1). */
class RuleRejectedException(val field: String, message: String) : IllegalArgumentException(message)

object RRuleParser {
    private val supported = setOf("FREQ", "INTERVAL", "BYDAY", "BYMONTHDAY", "BYMONTH", "BYSETPOS", "COUNT", "UNTIL", "WKST")
    private val days = mapOf(
        "MO" to DayOfWeek.MONDAY, "TU" to DayOfWeek.TUESDAY, "WE" to DayOfWeek.WEDNESDAY, "TH" to DayOfWeek.THURSDAY,
        "FR" to DayOfWeek.FRIDAY, "SA" to DayOfWeek.SATURDAY, "SU" to DayOfWeek.SUNDAY,
    )
    private val byDayPattern = Regex("^([+-]?\\d{1,2})?(MO|TU|WE|TH|FR|SA|SU)$")

    fun parse(text: String): RRule {
        val body = text.trim().removePrefix("RRULE:")
        require(body.isNotEmpty()) { "empty rule" }
        val parts = body.split(';').filter { it.isNotBlank() }.associate { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) throw RuleRejectedException(part, "malformed part: $part")
            part.substring(0, idx).uppercase() to part.substring(idx + 1)
        }
        parts.keys.firstOrNull { it !in supported }?.let { throw RuleRejectedException(it, "unsupported field: $it") }

        val freqText = parts["FREQ"] ?: throw RuleRejectedException("FREQ", "FREQ is required")
        val freq = Freq.entries.firstOrNull { it.name == freqText.uppercase() }
            ?: throw RuleRejectedException("FREQ", "unsupported FREQ: $freqText")
        val interval = parts["INTERVAL"]?.let { intIn(it, "INTERVAL", 1..10_000) } ?: 1
        val byDay = parts["BYDAY"]?.split(',')?.map { parseByDay(it, freq) } ?: emptyList()
        val byMonthDay = parts["BYMONTHDAY"]?.split(',')?.map { v ->
            intIn(v, "BYMONTHDAY", -31..31).also { if (it == 0) throw RuleRejectedException("BYMONTHDAY", "0 is invalid") }
        } ?: emptyList()
        val byMonth = parts["BYMONTH"]?.split(',')?.map { intIn(it, "BYMONTH", 1..12) } ?: emptyList()
        val bySetPos = parts["BYSETPOS"]?.split(',')?.map { v ->
            intIn(v, "BYSETPOS", -366..366).also { if (it == 0) throw RuleRejectedException("BYSETPOS", "0 is invalid") }
        } ?: emptyList()
        val count = parts["COUNT"]?.let { intIn(it, "COUNT", 1..100_000) }
        val wkst = parts["WKST"]?.let { days[it.uppercase()] ?: throw RuleRejectedException("WKST", "bad WKST: $it") }
            ?: DayOfWeek.MONDAY

        var untilAt: Instant? = null
        var untilLocal: LocalDateTime? = null
        parts["UNTIL"]?.let { raw ->
            when {
                raw.matches(Regex("^\\d{8}T\\d{6}Z$")) ->
                    untilAt = LocalDateTime.parse(raw.dropLast(1), BASIC).atZone(ZoneId.of("UTC")).toInstant()
                raw.matches(Regex("^\\d{8}T\\d{6}$")) -> untilLocal = LocalDateTime.parse(raw, BASIC)
                raw.matches(Regex("^\\d{8}$")) ->
                    untilLocal = LocalDate.parse(raw, DateTimeFormatter.BASIC_ISO_DATE).atTime(23, 59, 59)
                else -> throw RuleRejectedException("UNTIL", "bad UNTIL: $raw")
            }
        }

        if (count != null && (untilAt != null || untilLocal != null)) {
            throw RuleRejectedException("COUNT", "COUNT and UNTIL must not both be present")
        }
        if (freq == Freq.WEEKLY && byMonthDay.isNotEmpty()) {
            throw RuleRejectedException("BYMONTHDAY", "BYMONTHDAY is not allowed with FREQ=WEEKLY")
        }
        if (bySetPos.isNotEmpty() && byDay.isEmpty() && byMonthDay.isEmpty() && byMonth.isEmpty()) {
            throw RuleRejectedException("BYSETPOS", "BYSETPOS needs another BYxxx part")
        }
        return RRule(freq, interval, byDay, byMonthDay, byMonth, bySetPos, count, untilAt, untilLocal, wkst)
    }

    /** Serialises back to text (used for ruleHash in import idempotency). */
    fun format(rule: RRule): String = buildList {
        add("FREQ=${rule.freq}")
        if (rule.interval != 1) add("INTERVAL=${rule.interval}")
        if (rule.byDay.isNotEmpty()) {
            add("BYDAY=" + rule.byDay.joinToString(",") { (if (it.ordinal != 0) it.ordinal.toString() else "") + it.day.name.take(2) })
        }
        if (rule.byMonthDay.isNotEmpty()) add("BYMONTHDAY=" + rule.byMonthDay.joinToString(","))
        if (rule.byMonth.isNotEmpty()) add("BYMONTH=" + rule.byMonth.joinToString(","))
        if (rule.bySetPos.isNotEmpty()) add("BYSETPOS=" + rule.bySetPos.joinToString(","))
        rule.count?.let { add("COUNT=$it") }
        rule.untilAt?.let { add("UNTIL=" + BASIC.format(it.atZone(ZoneId.of("UTC")).toLocalDateTime()) + "Z") }
        rule.untilLocal?.let { add("UNTIL=" + BASIC.format(it)) }
        if (rule.wkst != DayOfWeek.MONDAY) add("WKST=" + rule.wkst.name.take(2))
    }.joinToString(";")

    private val BASIC: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    private fun parseByDay(token: String, freq: Freq): WeekdayNum {
        val m = byDayPattern.matchEntire(token.trim().uppercase())
            ?: throw RuleRejectedException("BYDAY", "bad BYDAY: $token")
        val ordinal = m.groupValues[1].takeIf { it.isNotEmpty() }?.toInt() ?: 0
        if (ordinal != 0) {
            if (freq != Freq.MONTHLY && freq != Freq.YEARLY) {
                throw RuleRejectedException("BYDAY", "ordinal BYDAY only with MONTHLY or YEARLY")
            }
            if (ordinal !in -53..53) throw RuleRejectedException("BYDAY", "ordinal out of range: $ordinal")
        }
        return WeekdayNum(ordinal, days.getValue(m.groupValues[2]))
    }

    private fun intIn(text: String, field: String, range: IntRange): Int {
        val v = text.trim().toIntOrNull() ?: throw RuleRejectedException(field, "not a number: $text")
        if (v !in range) throw RuleRejectedException(field, "$field out of range: $v")
        return v
    }
}
