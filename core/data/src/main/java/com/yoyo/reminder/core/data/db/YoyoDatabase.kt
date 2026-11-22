package com.yoyo.reminder.core.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

/**
 * The app database. Version history and hand-written migrations live in [Migrations]; destructive migration is
 * never enabled (PRD 1.2, R27.1). Schemas are exported to core/data/schemas and checked by MigrationTest.
 */
@Database(
    version = YoyoDatabase.VERSION,
    exportSchema = true,
    entities = [
        ListEntity::class, EventEntity::class, SpecEntity::class, OverrideEntity::class, SemesterEntity::class, SectionEntity::class,
        CourseEntity::class, SlotEntity::class, CourseExceptionEntity::class, HolidaySettingEntity::class, HolidayMuteEntity::class,
        TagEntity::class, EventTagEntity::class, MetaEntity::class, DraftEntity::class, ImportLedgerEntity::class,
        InstanceEntity::class, DeliveryLogEntity::class, DiagLogEntity::class, RequestCodeEntity::class,
    ],
)
abstract class YoyoDatabase : RoomDatabase() {
    abstract fun lists(): ListDao
    abstract fun events(): EventDao
    abstract fun specs(): SpecDao
    abstract fun overrides(): OverrideDao
    abstract fun semesters(): SemesterDao
    abstract fun sections(): SectionDao
    abstract fun courses(): CourseDao
    abstract fun slots(): SlotDao
    abstract fun courseExceptions(): CourseExceptionDao
    abstract fun holidays(): HolidayDao
    abstract fun tags(): TagDao
    abstract fun meta(): MetaDao
    abstract fun drafts(): DraftDao
    abstract fun importLedger(): ImportLedgerDao
    abstract fun alarms(): AlarmDao
    abstract fun diag(): DiagDao

    companion object {
        const val VERSION = 1
        const val NAME = "yoyo.db"
    }
}

/** Hand-written migrations in version order. Each new entry needs a test in MigrationTest (PRD 1.5). */
object Migrations {
    val ALL: Array<Migration> = emptyArray()
}
