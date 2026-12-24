package com.yoyo.reminder.core.data.di

import android.content.Context
import androidx.room.Room
import com.yoyo.reminder.core.data.R
import com.yoyo.reminder.core.data.actions.BackupActions
import com.yoyo.reminder.core.data.actions.CourseActions
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.actions.HolidayActions
import com.yoyo.reminder.core.data.actions.ImportActions
import com.yoyo.reminder.core.data.actions.ListActions
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.ai.AiClient
import com.yoyo.reminder.core.data.ai.ImportConfigStore
import com.yoyo.reminder.core.data.ai.ScheduleAgentRunner
import com.yoyo.reminder.core.data.ai.SchoolTimesFinder
import com.yoyo.reminder.core.data.alarm.AlarmStore
import com.yoyo.reminder.core.data.auth.CredentialStore
import com.yoyo.reminder.core.data.db.Mappers
import com.yoyo.reminder.core.data.db.Migrations
import com.yoyo.reminder.core.data.db.YoyoDatabase
import com.yoyo.reminder.core.data.diag.ActivityLog
import com.yoyo.reminder.core.data.draft.DraftStore
import com.yoyo.reminder.core.data.legacy.LegacyImporter
import com.yoyo.reminder.core.data.lunar.IcuLunarCalendar
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.data.prefs.PrefsStore
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.data.security.FieldCipher
import com.yoyo.reminder.core.data.security.KeystoreFieldCipher
import com.yoyo.reminder.core.model.time.SystemTimeProvider
import com.yoyo.reminder.core.model.time.TimeProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier @Retention(AnnotationRetention.BINARY) annotation class AppScope
@Qualifier @Retention(AnnotationRetention.BINARY) annotation class IoDispatcher

/** Singletons of the data layer (PRD 1.1: Hilt only, no hand-written service locator). */
@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides @Singleton fun time(): TimeProvider = SystemTimeProvider

    @Provides @Singleton @AppScope fun scope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides @IoDispatcher fun io(): CoroutineDispatcher = Dispatchers.IO

    @Provides @Singleton
    fun database(@ApplicationContext ctx: Context): YoyoDatabase =
        Room.databaseBuilder(ctx, YoyoDatabase::class.java, YoyoDatabase.NAME)
            .addMigrations(*Migrations.ALL)
            .build()

    @Provides @Singleton fun cipher(): FieldCipher = KeystoreFieldCipher()

    @Provides @Singleton fun mappers(cipher: FieldCipher) = Mappers(cipher)

    @Provides @Singleton fun prefs(@ApplicationContext ctx: Context, @AppScope scope: CoroutineScope) = PrefsStore(ctx, scope)

    @Provides @Singleton fun legacy(@ApplicationContext ctx: Context) = LegacyImporter(ctx.filesDir)

    @Provides @Singleton fun alarmStore(db: YoyoDatabase, cipher: FieldCipher) = AlarmStore(db, cipher)

    @Provides @Singleton
    fun repository(
        @ApplicationContext ctx: Context, db: YoyoDatabase, map: Mappers, time: TimeProvider, @AppScope scope: CoroutineScope,
        @IoDispatcher io: CoroutineDispatcher, prefs: PrefsStore, legacy: LegacyImporter, alarms: AlarmStore,
    ): Repository {
        val inbox = ctx.getString(R.string.data_inbox_name)
        return Repository(
            db, map, time, scope, io,
            namespaceProvider = { prefs.current.namespace },
            initialData = { ns -> AppData.empty(ns, time.now(), inbox).let { empty -> legacy.readData(ns, empty) ?: empty } },
            onInitialDataCommitted = {
                if (legacy.hasLegacyData()) {
                    val ns = prefs.current.namespace
                    val logs = legacy.readDeliveryLogs(ns)
                    if (logs.isNotEmpty()) alarms.update(ns) { it.copy(logs = logs) }
                    legacy.retire()
                }
            },
        )
    }

    @Provides @Singleton fun agenda(): Agenda = Agenda(IcuLunarCalendar)

    @Provides @Singleton fun activityLog(db: YoyoDatabase, time: TimeProvider, @AppScope scope: CoroutineScope, @IoDispatcher io: CoroutineDispatcher) = ActivityLog(db, time, scope, io)

    @Provides @Singleton fun drafts(db: YoyoDatabase, cipher: FieldCipher, time: TimeProvider, @IoDispatcher io: CoroutineDispatcher) = DraftStore(db, cipher, time, io)

    @Provides @Singleton fun eventActions(repo: Repository, log: ActivityLog) = EventActions(repo, log)
    @Provides @Singleton fun listActions(repo: Repository) = ListActions(repo)
    @Provides @Singleton fun courseActions(repo: Repository, log: ActivityLog) = CourseActions(repo, log)
    @Provides @Singleton fun holidayActions(repo: Repository) = HolidayActions(repo)
    @Provides @Singleton fun importActions(repo: Repository, db: YoyoDatabase, log: ActivityLog, @IoDispatcher io: CoroutineDispatcher) = ImportActions(repo, db, log, io)
    @Provides @Singleton fun backupActions(repo: Repository, log: ActivityLog) = BackupActions(repo, log)

    @Provides @Singleton
    fun importConfig(
        @ApplicationContext ctx: Context,
        cipher: FieldCipher,
        credentials: CredentialStore,
    ) = ImportConfigStore(ctx, cipher, credentials)

    @Provides @Singleton
    fun aiClient(
        @IoDispatcher io: CoroutineDispatcher,
    ) = AiClient(io)

    @Provides @Singleton
    fun schoolTimes(
        ai: AiClient,
        @IoDispatcher io: CoroutineDispatcher,
    ) = SchoolTimesFinder(ai, io)

    @Provides @Singleton
    fun scheduleAgent(
        ai: AiClient,
        config: ImportConfigStore,
        repo: Repository,
        agenda: Agenda,
        events: EventActions,
        courses: CourseActions,
        @IoDispatcher io: CoroutineDispatcher,
    ) = ScheduleAgentRunner(ai, config, repo, agenda, events, courses, io)
}
