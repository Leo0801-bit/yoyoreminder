package com.yoyo.reminder.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.UserManager
import com.yoyo.reminder.core.data.di.AppScope
import com.yoyo.reminder.core.data.diag.CrashRecorder
import com.yoyo.reminder.core.data.prefs.PrefsStore
import com.yoyo.reminder.core.notification.ReminderScheduler
import com.yoyo.reminder.widget.YoyoWidget
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Startup order of PRD R23.1: privacy consent → initialisation → business. Everything is injected lazily: before
 * the first unlock after a reboot (direct boot) the credential-protected database must not be touched, and before
 * consent nothing is initialised; R23.2: the first frame never waits for a full rebuild.
 */
@HiltAndroidApp
class YoyoApp : Application() {
    @Inject lateinit var scheduler: Lazy<ReminderScheduler>
    @Inject lateinit var prefs: Lazy<PrefsStore>
    @Inject @field:AppScope lateinit var scope: CoroutineScope

    private val started = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        // Local-only crash and ANR records (R39); installed before anything else can fail. Nothing is uploaded.
        CrashRecorder.install(this)
        val um = getSystemService(UserManager::class.java)
        if (um.isUserUnlocked) {
            startIfConsented()
        } else {
            registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    unregisterReceiver(this)
                    startIfConsented()
                }
            }, IntentFilter(Intent.ACTION_USER_UNLOCKED))
        }
    }

    private fun startIfConsented() {
        val p = prefs.get().current
        if (p.privacyAcceptedVersion == PrefsStore.PRIVACY_POLICY_VERSION || p.localBasicMode) startServices()
    }

    /** Called once consent exists (here at launch, or from the privacy page). */
    fun startServices() {
        if (!started.compareAndSet(false, true)) return
        val s = scheduler.get()
        s.notifier.ensureChannels()
        s.start()
        YoyoWidget.observe(this, scope)
        // USER_PRESENT cannot be declared in the manifest since Android 8; listen while the process lives (R3.3).
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = s.onUserPresent()
        }, IntentFilter(Intent.ACTION_USER_PRESENT))
    }
}
