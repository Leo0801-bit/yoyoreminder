package com.yoyo.reminder.core.data.db

import androidx.room.Entity
import androidx.room.Index

/*
 * Room tables (PRD R27). Every table carries the account namespace (R37); primary keys include it so two
 * accounts never collide. Instants are epoch milliseconds, wall-clock values ISO-8601 text, enums their name.
 * Titles and notes are stored encrypted (R31.6, see FieldCipher); "enc" columns hold ciphertext.
 */

@Entity(tableName = "lists", primaryKeys = ["namespace", "id"])
data class ListEntity(
    val namespace: String, val id: String, val name: String, val color: Int, val type: String, val sortOrder: Int,
    val createdAt: Long, val updatedAt: Long, val version: Long, val deleted: Boolean,
)

@Entity(tableName = "events", primaryKeys = ["namespace", "id"], indices = [Index("namespace", "listId")])
data class EventEntity(
    val namespace: String, val id: String,
    val titleEnc: String, val noteEnc: String,
    val startLocal: String?, val endLocal: String?, val dueDateLocal: String?,
    val startAt: Long?, val endAt: Long?, val allDay: Boolean, val tzId: String?, val wallClockMode: String,
    val ruleKind: String, val rrule: String?, val exDatesLocal: String,
    val lunarMonth: Int?, val lunarDay: Int?, val lunarLeap: Boolean?, val lunarPolicy: String?,
    val listId: String, val priority: Int, val status: String, val pinned: Boolean, val favorite: Boolean, val sourceType: String,
    val createdAt: Long, val updatedAt: Long, val version: Long, val deleted: Boolean,
)

@Entity(tableName = "reminder_specs", primaryKeys = ["namespace", "id"], indices = [Index("namespace", "sourceId")])
data class SpecEntity(
    val namespace: String, val id: String, val sourceType: String, val sourceId: String, val offsetMinutes: Long?, val absoluteAt: Long?,
    val alertMode: String, val soundUri: String?, val createdAt: Long, val updatedAt: Long, val version: Long, val deleted: Boolean,
)

@Entity(tableName = "occurrence_overrides", primaryKeys = ["namespace", "id"], indices = [Index("namespace", "eventId")])
data class OverrideEntity(
    val namespace: String, val id: String, val eventId: String, val occurrenceLocal: String, val action: String, val newStartLocal: String?,
    val createdAt: Long, val updatedAt: Long, val version: Long, val deleted: Boolean,
)

@Entity(tableName = "semesters", primaryKeys = ["namespace", "id"])
data class SemesterEntity(
    val namespace: String, val id: String, val name: String, val firstMondayLocal: String, val totalWeeks: Int, val active: Boolean,
    val createdAt: Long, val updatedAt: Long, val version: Long, val deleted: Boolean,
)

@Entity(tableName = "sections", primaryKeys = ["namespace", "id"], indices = [Index("namespace", "semesterId")])
data class SectionEntity(val namespace: String, val id: String, val semesterId: String, val idx: Int, val startLocal: String, val endLocal: String)

@Entity(tableName = "courses", primaryKeys = ["namespace", "id"], indices = [Index("namespace", "semesterId")])
data class CourseEntity(
    val namespace: String, val id: String, val semesterId: String, val name: String, val teacher: String, val location: String, val color: Int,
    val leadMinutes: String, val alertMode: String, val createdAt: Long, val updatedAt: Long, val version: Long, val deleted: Boolean,
)

@Entity(tableName = "course_slots", primaryKeys = ["namespace", "id"], indices = [Index("namespace", "courseId")])
data class SlotEntity(
    val namespace: String, val id: String, val courseId: String, val weekday: String, val startSection: Int, val endSection: Int,
    val weekPattern: String, val locationOverride: String?,
)

@Entity(tableName = "course_exceptions", primaryKeys = ["namespace", "id"])
data class CourseExceptionEntity(
    val namespace: String, val id: String, val courseId: String?, val dateLocal: String, val type: String, val targetWeekday: String?,
    /** For MOVE: the replacement slot, as weekday|start|end|pattern|location. */
    val newSlot: String?,
)

@Entity(tableName = "holiday_settings", primaryKeys = ["namespace", "category"])
data class HolidaySettingEntity(val namespace: String, val category: String, val enabled: Boolean, val leadDays: String, val fireTimeLocal: String, val alertMode: String)

@Entity(tableName = "holiday_mutes", primaryKeys = ["namespace", "key"])
data class HolidayMuteEntity(val namespace: String, val key: String)

@Entity(tableName = "tags", primaryKeys = ["namespace", "id"])
data class TagEntity(val namespace: String, val id: String, val name: String, val color: Int)

@Entity(tableName = "event_tags", primaryKeys = ["namespace", "eventId", "tagId"])
data class EventTagEntity(val namespace: String, val eventId: String, val tagId: String)

/** Small per-namespace settings that belong to the data (not to the device): follow-shifted-workday etc. */
@Entity(tableName = "meta", primaryKeys = ["namespace", "key"])
data class MetaEntity(val namespace: String, val key: String, val value: String)

/** Unsaved form content (R33): saved within 300 ms of every change, restored after process death. */
@Entity(tableName = "drafts", primaryKeys = ["namespace", "formType"])
data class DraftEntity(val namespace: String, val formType: String, val payloadEnc: String, val updatedAt: Long)

/** Import idempotency (R27.3): the same source row is never imported twice. */
@Entity(
    tableName = "import_ledger",
    primaryKeys = ["namespace", "sourceType", "sourceId", "ruleHash"],
)
data class ImportLedgerEntity(val namespace: String, val sourceType: String, val sourceId: String, val ruleHash: String, val importedAt: Long)

/**
 * Reminder instances (R27.8): a rebuildable cache, separate from events. [state] is REGISTERED (an AlarmManager
 * slot member), ONE_OFF (snooze / test, outside the plan) or SHOWING (fired, notification on screen).
 */
@Entity(
    tableName = "reminder_instances",
    primaryKeys = ["namespace", "dedupeKey", "state"],
    indices = [Index("namespace", "scheduledAt")],
)
data class InstanceEntity(
    val namespace: String, val dedupeKey: String, val state: String, val requestCode: Int?, val slotTriggerAt: Long?, val slotTier: String?,
    val specId: String, val sourceType: String, val sourceId: String, val occurrenceLocal: String, val scheduledAt: Long,
    val alertMode: String, val scheduleTier: String, val snoozeCount: Int, val titleEnc: String, val bodyEnc: String,
)

/** DeliveryLog (C19): history of instances that came due; kept 90 days, never backed up or synced. */
@Entity(tableName = "delivery_logs", primaryKeys = ["namespace", "dedupeKey"], indices = [Index("namespace", "scheduledAt")])
data class DeliveryLogEntity(
    val namespace: String, val dedupeKey: String, val alertMode: String, val scheduleTier: String, val scheduledAt: Long,
    val firedAt: Long?, val postedAt: Long?, val ackAt: Long?, val ackType: String?, val snoozeCount: Int, val failReason: String?, val cancelledByUserAt: Long?,
    /** Title at firing time, encrypted, so the self-check list can name what was missed. */
    val titleEnc: String?,
    /** Where the reminder came from, so the make-up list can open or complete it. */
    val sourceType: String?,
    val sourceId: String?,
    val occurrenceLocal: String?,
)

/** Diagnostic log lines per namespace, 7 days (R39). Messages are redacted again on export. */
@Entity(tableName = "diag_logs", indices = [Index("namespace", "at")])
data class DiagLogEntity(@androidx.room.PrimaryKey(autoGenerate = true) val rowId: Long = 0, val namespace: String, val at: Long, val message: String)

/** Request-code allocation state (R26.8), per namespace. */
@Entity(tableName = "request_codes", primaryKeys = ["namespace", "dedupeKey"])
data class RequestCodeEntity(val namespace: String, val dedupeKey: String, val code: Int)
