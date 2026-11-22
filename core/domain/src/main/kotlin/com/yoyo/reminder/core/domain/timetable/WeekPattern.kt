package com.yoyo.reminder.core.domain.timetable

/** An immutable, ordered set of teaching weeks stored as merged ranges (PRD 3.4). */
class WeekSet private constructor(val ranges: List<IntRange>) {
    operator fun contains(week: Int): Boolean = ranges.any { week in it }

    fun weeks(): List<Int> = ranges.flatMap { it.toList() }

    override fun equals(other: Any?): Boolean = other is WeekSet && other.ranges == ranges
    override fun hashCode(): Int = ranges.hashCode()
    override fun toString(): String = ranges.joinToString(",") { if (it.first == it.last) "${it.first}" else "${it.first}-${it.last}" }

    companion object {
        fun of(weeks: Collection<Int>): WeekSet {
            val sorted = weeks.toSortedSet().toList()
            val out = ArrayList<IntRange>()
            var start = -1
            var prev = -1
            for (w in sorted) {
                if (start == -1) { start = w; prev = w; continue }
                if (w == prev + 1) { prev = w; continue }
                out += start..prev
                start = w
                prev = w
            }
            if (start != -1) out += start..prev
            return WeekSet(out)
        }

        fun all(totalWeeks: Int): WeekSet = WeekSet(listOf(1..totalWeeks))
    }
}

/** [needsConfirmation] is true when parsing failed and the pattern fell back to every week (PRD 3.4). */
data class WeekParseResult(val weeks: WeekSet, val needsConfirmation: Boolean, val error: String? = null)

object WeekPatternParser {
    private enum class Parity { ALL, ODD, EVEN }

    private val fullWidthDigits = "０１２３４５６７８９"
    private val segmentPattern = Regex("^(\\d{1,2})(?:-(\\d{1,2}))?(单|双)?$")

    fun parse(raw: String, totalWeeks: Int): WeekParseResult {
        require(totalWeeks in 1..30) { "totalWeeks out of range" }
        val text = normalize(raw)
        if (text.isEmpty()) return fallback(totalWeeks, "empty pattern")
        // Bare parity: "单周" / "双周" means every odd / even week of the semester.
        if (text == "单" || text == "双") {
            return WeekParseResult(WeekSet.of(filter(1..totalWeeks, if (text == "单") Parity.ODD else Parity.EVEN)), false)
        }
        val weeks = mutableSetOf<Int>()
        for (segment in text.split(',').filter { it.isNotEmpty() }) {
            val m = segmentPattern.matchEntire(segment) ?: return fallback(totalWeeks, "cannot parse \"$segment\"")
            val from = m.groupValues[1].toInt()
            val to = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: from
            if (from < 1 || to > totalWeeks || from > to) return fallback(totalWeeks, "week range $from-$to out of 1-$totalWeeks")
            val parity = when (m.groupValues[3]) { "单" -> Parity.ODD; "双" -> Parity.EVEN; else -> Parity.ALL }
            weeks += filter(from..to, parity)
        }
        if (weeks.isEmpty()) return fallback(totalWeeks, "no weeks selected")
        return WeekParseResult(WeekSet.of(weeks), false)
    }

    /** Full-width digits, commas, brackets and dashes are normalised first (PRD 3.4). */
    fun normalize(raw: String): String {
        val sb = StringBuilder()
        for (c in raw) {
            val digit = fullWidthDigits.indexOf(c)
            sb.append(
                when {
                    digit >= 0 -> ('0' + digit)
                    c == '，' || c == '、' || c == '；' || c == ';' -> ','
                    c == '－' || c == '—' || c == '–' || c == '~' || c == '～' || c == '至' || c == '到' -> '-'
                    else -> c
                },
            )
        }
        return sb.toString()
            .replace(Regex("\\s+"), "")
            .replace("第", "")
            .replace("周", "")
            .replace("(", "").replace(")", "").replace("（", "").replace("）", "")
            .replace("[", "").replace("]", "")
    }

    private fun filter(range: IntRange, parity: Parity): List<Int> = range.filter {
        when (parity) {
            Parity.ALL -> true
            Parity.ODD -> it % 2 == 1
            Parity.EVEN -> it % 2 == 0
        }
    }

    private fun fallback(totalWeeks: Int, reason: String) = WeekParseResult(WeekSet.all(totalWeeks), true, reason)
}
