package com.yoyo.reminder.core.domain.validation

/** Field limits of PRD 29.3, counted in Unicode code points (an emoji counts as one). */
enum class LimitedField(val min: Int, val max: Int) {
    EVENT_TITLE(1, 200),
    EVENT_NOTE(0, 5000),
    COURSE_NAME(1, 100),
    TEACHER(0, 100),
    LOCATION(0, 100),
}

data class FieldCheck(val field: LimitedField, val length: Int, val ok: Boolean, val remaining: Int)

object FieldLimits {
    fun length(value: String): Int = value.codePointCount(0, value.length)

    /** Over-long input is blocked, never silently truncated (PRD 29.3). */
    fun check(field: LimitedField, value: String): FieldCheck {
        val n = length(value.trim())
        return FieldCheck(field, n, n in field.min..field.max, field.max - n)
    }
}
