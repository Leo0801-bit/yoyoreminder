package com.yoyo.reminder.core.model

import com.yoyo.reminder.core.model.time.FixedTimeProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.lang.reflect.Modifier
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class ModelTest {
    private val t0 = Instant.parse("2026-11-30T00:00:00Z")

    private val entityClasses = listOf(
        EventList::class.java, Event::class.java, OccurrenceOverride::class.java, ReminderSpec::class.java,
        ReminderInstance::class.java, DeliveryLog::class.java, Semester::class.java, Section::class.java,
        Course::class.java, CourseSlot::class.java, CourseException::class.java, HolidayRule::class.java,
        OutboxEntry::class.java, Draft::class.java,
    )

    /** PRD 1.6: *At for instants, *Local for wall-clock values, *Minutes / *Days for offsets. */
    @Test
    fun timeFieldsFollowNamingConvention() {
        val violations = mutableListOf<String>()
        for (cls in entityClasses) {
            for (f in cls.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }) {
                val name = f.name
                val type = f.type
                when {
                    type == Instant::class.java && !name.endsWith("At") -> violations += "${cls.simpleName}.$name"
                    type in setOf(LocalDate::class.java, LocalDateTime::class.java, LocalTime::class.java) &&
                        !name.endsWith("Local") -> violations += "${cls.simpleName}.$name"
                    Set::class.java.isAssignableFrom(type) && f.genericType.typeName.contains("java.time.Local") &&
                        !name.contains("Local") -> violations += "${cls.simpleName}.$name"
                    (name.startsWith("offset") || name.startsWith("lead")) &&
                        !(name.endsWith("Minutes") || name.endsWith("Days")) -> violations += "${cls.simpleName}.$name"
                }
            }
        }
        assertTrue("naming violations: $violations", violations.isEmpty())
    }

    @Test
    fun syncableEntitiesCarryNamespaceAndVersion() {
        val list = EventList("l1", "guest", "收件箱", 0, ListType.INBOX, 0, t0, t0)
        assertEquals("guest", list.namespace)
        assertEquals(1L, list.version)
        assertEquals(false, list.deleted)
    }

    @Test
    fun reminderSpecNeedsExactlyOneOfOffsetOrAbsolute() {
        ReminderSpec("s1", "guest", SourceType.EVENT, "e1", offsetMinutes = 15, createdAt = t0, updatedAt = t0)
        ReminderSpec("s2", "guest", SourceType.EVENT, "e1", absoluteAt = t0, createdAt = t0, updatedAt = t0)
        expectFailure { ReminderSpec("s3", "guest", SourceType.EVENT, "e1", createdAt = t0, updatedAt = t0) }
        expectFailure {
            ReminderSpec("s4", "guest", SourceType.EVENT, "e1", offsetMinutes = 5, absoluteAt = t0, createdAt = t0, updatedAt = t0)
        }
    }

    @Test
    fun semesterMustStartOnMonday() {
        Semester("sem", "guest", "2026 秋", LocalDate.of(2026, 9, 7), 18, true, t0, t0)
        expectFailure { Semester("sem", "guest", "x", LocalDate.of(2026, 9, 8), 18, true, t0, t0) }
    }

    @Test
    fun courseAllowsAtMostTwoLeadTimes() {
        Course("c", "guest", "sem", "高数", leadMinutes = listOf(15, 5), createdAt = t0, updatedAt = t0)
        expectFailure { Course("c", "guest", "sem", "高数", leadMinutes = listOf(30, 15, 5), createdAt = t0, updatedAt = t0) }
    }

    @Test
    fun sectionAndSlotInvariants() {
        Section("s1", "sem", 1, LocalTime.of(8, 0), LocalTime.of(8, 45))
        expectFailure { Section("s13", "sem", 13, LocalTime.of(8, 0), LocalTime.of(8, 45)) }
        expectFailure { CourseSlot("x", "c", DayOfWeek.MONDAY, 3, 2, "1-16") }
    }

    @Test
    fun fixedTimeProviderIsDeterministic() {
        val clock = FixedTimeProvider(t0, ZoneId.of("Asia/Shanghai"))
        assertEquals(t0, clock.now())
        clock.advanceSeconds(90)
        assertEquals(t0.plusSeconds(90), clock.now())
        clock.moveTo(ZoneId.of("Asia/Tokyo"))
        assertEquals(ZoneId.of("Asia/Tokyo"), clock.zone())
    }

    private fun expectFailure(block: () -> Unit) {
        try {
            block()
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
