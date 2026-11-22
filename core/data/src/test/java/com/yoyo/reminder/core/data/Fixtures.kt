package com.yoyo.reminder.core.data

import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.data.model.INBOX_ID
import com.yoyo.reminder.core.data.security.FieldCipher
import com.yoyo.reminder.core.domain.holiday.HolidayDefaults
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.EventList
import com.yoyo.reminder.core.model.ListType
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.Section
import com.yoyo.reminder.core.model.Semester
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.model.time.FixedTimeProvider
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Reversible stand-in for the Keystore cipher (Robolectric has no AndroidKeyStore). */
class FakeCipher : FieldCipher {
    override fun encrypt(namespace: String, plain: String) = if (plain.isEmpty()) "" else "enc[$namespace]:" + plain.reversed()
    override fun decrypt(namespace: String, stored: String) = if (stored.isEmpty()) "" else stored.removePrefix("enc[$namespace]:").reversed()
}

object Fixtures {
    val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    val today: LocalDate = LocalDate.of(2026, 11, 21) // a Saturday
    val now: Instant = today.atTime(8, 0).atZone(zone).toInstant()
    fun clock() = FixedTimeProvider(now, zone)

    /** A small but realistic dataset: lists, timed / date-only / repeating events and a current semester. */
    fun data(ns: String = "local"): AppData {
        val lists = listOf(
            EventList(INBOX_ID, ns, "收件箱", 1, ListType.INBOX, 0, now, now),
            EventList("list-life", ns, "生活", 2, ListType.NORMAL, 1, now, now),
        )
        fun ev(id: String, title: String) = Event(id, ns, title, listId = "list-life", createdAt = now, updatedAt = now)
        val events = listOf(
            ev("e1", "取快递").copy(startLocal = today.atTime(18, 0), note = "3 号柜"),
            ev("e2", "整理读书笔记").copy(dueDateLocal = today),
            ev("e3", "晨会").copy(startLocal = today.minusDays(14).atTime(9, 30), ruleKind = RuleKind.WORKDAYS_ONLY),
            ev("e4", "健身").copy(startLocal = today.minusDays(28).atTime(19, 30), ruleKind = RuleKind.RRULE, rrule = "FREQ=WEEKLY;BYDAY=TU,TH,SA"),
        )
        val specs = events.filter { it.startLocal != null }.map { ReminderSpec("s-${it.id}", ns, SourceType.EVENT, it.id, offsetMinutes = 10, createdAt = now, updatedAt = now) }
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(9)
        val sem = Semester("sem", ns, "本学期", monday, 20, true, now, now)
        val sections = (1..10).map { Section("sec$it", sem.id, it, LocalTime.of(7 + it, 0), LocalTime.of(7 + it, 45)) }
        val course = Course("c1", ns, sem.id, "高等数学", "王老师", "教一 201", 3, createdAt = now, updatedAt = now)
        val slots = listOf(CourseSlot("slot1", "c1", DayOfWeek.MONDAY, 1, 2, "1-18"), CourseSlot("slot2", "c1", DayOfWeek.FRIDAY, 3, 4, "1-16"))
        return AppData(ns, lists, events, specs, emptyList(), listOf(sem), sections, listOf(course), slots, emptyList(), HolidayDefaults.initial(), emptySet(), false)
    }
}
