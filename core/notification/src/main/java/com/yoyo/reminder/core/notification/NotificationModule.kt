package com.yoyo.reminder.core.notification

import android.content.Context
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.alarm.AlarmStore
import com.yoyo.reminder.core.data.di.AppScope
import com.yoyo.reminder.core.data.diag.ActivityLog
import com.yoyo.reminder.core.data.prefs.PrefsStore
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.data.platform.ReminderEngine
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NotificationModule {
    @Provides @Singleton fun notifier(@ApplicationContext ctx: Context) = ReminderNotifier(ctx)

    @Provides @Singleton fun mirror(@ApplicationContext ctx: Context) = DirectBootMirror(ctx)

    @Provides @Singleton
    fun scheduler(
        @ApplicationContext ctx: Context, repo: Repository, agenda: Agenda, store: AlarmStore, notifier: ReminderNotifier,
        prefs: PrefsStore, log: ActivityLog, mirror: DirectBootMirror, @AppScope scope: CoroutineScope,
    ) = ReminderScheduler(ctx, repo, agenda, store, notifier, prefs, log, mirror, scope)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class EngineModule {
    @Binds abstract fun engine(s: ReminderScheduler): ReminderEngine
}
