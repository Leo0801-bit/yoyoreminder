package com.yoyo.reminder.feature.event

import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.LeapPolicy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Drafts (R33) must restore every field after process death; org.json needs the Android runtime, hence Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventFormDraftTest {
    @Test
    fun everyFieldSurvivesTheDraftRoundTrip() {
        val f = EventForm(
            id = "e1", title = "复习 \"线代\"", note = "第 3 章\n习题", listId = "l2", mode = DateMode.TIMED, date = LocalDate.of(2026, 12, 1),
            time = LocalTime.of(20, 30), endTime = LocalTime.of(22, 0), repeat = RepeatKind.WEEKLY, interval = 2,
            weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), end = EndKind.COUNT, count = 8, until = LocalDate.of(2027, 1, 31),
            leapPolicy = LeapPolicy.FALLBACK_TO_NORMAL, customRrule = null, offsets = listOf(0, 30), absolutes = listOf(LocalDateTime.of(2026, 11, 30, 21, 0)),
            alertMode = AlertMode.ALARM, tagIds = setOf("t1", "t2"),
        )
        assertEquals(f, EventForm.fromJson(f.toJson()))
    }
}
