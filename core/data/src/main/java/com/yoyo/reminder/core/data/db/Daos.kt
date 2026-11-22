package com.yoyo.reminder.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/*
 * DAOs. Reads of whole namespaces happen on the repository's IO dispatcher (never the main thread; Room enforces
 * it). Writes go through YoyoDatabase.writeTransaction so each user action is one transaction (R27.2, R38).
 */

@Dao
interface ListDao {
    @Query("SELECT * FROM lists WHERE namespace = :ns") fun all(ns: String): List<ListEntity>
    @Upsert fun upsert(rows: List<ListEntity>)
    @Query("DELETE FROM lists WHERE namespace = :ns AND id IN (:ids)") fun delete(ns: String, ids: List<String>)
}

@Dao
interface EventDao {
    @Query("SELECT * FROM events WHERE namespace = :ns") fun all(ns: String): List<EventEntity>
    @Upsert fun upsert(rows: List<EventEntity>)
    @Query("DELETE FROM events WHERE namespace = :ns AND id IN (:ids)") fun delete(ns: String, ids: List<String>)
    /** Observed by the widget so it refreshes on data changes only, never by polling (R36). */
    @Query("SELECT COUNT(*) || ':' || COALESCE(MAX(updatedAt), 0) FROM events WHERE namespace = :ns") fun changes(ns: String): Flow<String>
}

@Dao
interface SpecDao {
    @Query("SELECT * FROM reminder_specs WHERE namespace = :ns") fun all(ns: String): List<SpecEntity>
    @Upsert fun upsert(rows: List<SpecEntity>)
    @Query("DELETE FROM reminder_specs WHERE namespace = :ns AND id IN (:ids)") fun delete(ns: String, ids: List<String>)
}

@Dao
interface OverrideDao {
    @Query("SELECT * FROM occurrence_overrides WHERE namespace = :ns") fun all(ns: String): List<OverrideEntity>
    @Upsert fun upsert(rows: List<OverrideEntity>)
    @Query("DELETE FROM occurrence_overrides WHERE namespace = :ns AND id IN (:ids)") fun delete(ns: String, ids: List<String>)
}

@Dao
interface SemesterDao {
    @Query("SELECT * FROM semesters WHERE namespace = :ns") fun all(ns: String): List<SemesterEntity>
    @Upsert fun upsert(rows: List<SemesterEntity>)
    @Query("DELETE FROM semesters WHERE namespace = :ns AND id IN (:ids)") fun delete(ns: String, ids: List<String>)
}

@Dao
interface SectionDao {
    @Query("SELECT * FROM sections WHERE namespace = :ns") fun all(ns: String): List<SectionEntity>
    @Upsert fun upsert(rows: List<SectionEntity>)
    @Query("DELETE FROM sections WHERE namespace = :ns AND id IN (:ids)") fun delete(ns: String, ids: List<String>)
}

@Dao
interface CourseDao {
    @Query("SELECT * FROM courses WHERE namespace = :ns") fun all(ns: String): List<CourseEntity>
    @Upsert fun upsert(rows: List<CourseEntity>)
    @Query("DELETE FROM courses WHERE namespace = :ns AND id IN (:ids)") fun delete(ns: String, ids: List<String>)
}

@Dao
interface SlotDao {
    @Query("SELECT * FROM course_slots WHERE namespace = :ns") fun all(ns: String): List<SlotEntity>
    @Upsert fun upsert(rows: List<SlotEntity>)
    @Query("DELETE FROM course_slots WHERE namespace = :ns AND id IN (:ids)") fun delete(ns: String, ids: List<String>)
}

@Dao
interface CourseExceptionDao {
    @Query("SELECT * FROM course_exceptions WHERE namespace = :ns") fun all(ns: String): List<CourseExceptionEntity>
    @Upsert fun upsert(rows: List<CourseExceptionEntity>)
    @Query("DELETE FROM course_exceptions WHERE namespace = :ns AND id IN (:ids)") fun delete(ns: String, ids: List<String>)
}

@Dao
interface HolidayDao {
    @Query("SELECT * FROM holiday_settings WHERE namespace = :ns") fun settings(ns: String): List<HolidaySettingEntity>
    @Upsert fun upsertSettings(rows: List<HolidaySettingEntity>)
    @Query("SELECT * FROM holiday_mutes WHERE namespace = :ns") fun mutes(ns: String): List<HolidayMuteEntity>
    @Upsert fun upsertMutes(rows: List<HolidayMuteEntity>)
    @Query("DELETE FROM holiday_mutes WHERE namespace = :ns AND `key` IN (:keys)") fun deleteMutes(ns: String, keys: List<String>)
}

@Dao
interface TagDao {
    @Query("SELECT * FROM tags WHERE namespace = :ns") fun all(ns: String): List<TagEntity>
    @Upsert fun upsert(rows: List<TagEntity>)
    @Query("DELETE FROM tags WHERE namespace = :ns AND id IN (:ids)") fun delete(ns: String, ids: List<String>)
    @Query("SELECT * FROM event_tags WHERE namespace = :ns") fun links(ns: String): List<EventTagEntity>
    @Upsert fun upsertLinks(rows: List<EventTagEntity>)
    @Query("DELETE FROM event_tags WHERE namespace = :ns AND eventId = :eventId AND tagId = :tagId") fun deleteLink(ns: String, eventId: String, tagId: String)
}

@Dao
interface MetaDao {
    @Query("SELECT * FROM meta WHERE namespace = :ns") fun all(ns: String): List<MetaEntity>
    @Upsert fun upsert(rows: List<MetaEntity>)
}

@Dao
interface DraftDao {
    @Query("SELECT * FROM drafts WHERE namespace = :ns AND formType = :form") fun get(ns: String, form: String): DraftEntity?
    @Upsert fun upsert(row: DraftEntity)
    @Query("DELETE FROM drafts WHERE namespace = :ns AND formType = :form") fun delete(ns: String, form: String)
}

@Dao
interface ImportLedgerDao {
    @Query("SELECT * FROM import_ledger WHERE namespace = :ns") fun all(ns: String): List<ImportLedgerEntity>
    /** IGNORE: a row already in the ledger is the idempotent "already imported" case (R28.3). */
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun insert(rows: List<ImportLedgerEntity>): List<Long>
}

@Dao
interface AlarmDao {
    @Query("SELECT * FROM reminder_instances WHERE namespace = :ns") fun instances(ns: String): List<InstanceEntity>
    @Query("DELETE FROM reminder_instances WHERE namespace = :ns") fun clearInstances(ns: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun insertInstances(rows: List<InstanceEntity>)
    @Query("SELECT * FROM delivery_logs WHERE namespace = :ns ORDER BY scheduledAt") fun logs(ns: String): List<DeliveryLogEntity>
    @Upsert fun upsertLogs(rows: List<DeliveryLogEntity>)
    @Query("DELETE FROM delivery_logs WHERE namespace = :ns AND scheduledAt < :before") fun purgeLogs(ns: String, before: Long)
    @Query("SELECT * FROM request_codes WHERE namespace = :ns") fun codes(ns: String): List<RequestCodeEntity>
    @Query("DELETE FROM request_codes WHERE namespace = :ns") fun clearCodes(ns: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun insertCodes(rows: List<RequestCodeEntity>)
    @Query("SELECT COALESCE(MAX(code), 0) FROM request_codes") fun maxCode(): Int
}

@Dao
interface DiagDao {
    @Insert fun insert(row: DiagLogEntity)
    @Query("SELECT * FROM diag_logs WHERE namespace = :ns AND at >= :from ORDER BY at") fun since(ns: String, from: Long): List<DiagLogEntity>
    @Query("DELETE FROM diag_logs WHERE at < :before") fun purge(before: Long)
}
