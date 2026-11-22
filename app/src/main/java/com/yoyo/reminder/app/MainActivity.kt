package com.yoyo.reminder.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.yoyo.reminder.core.data.prefs.PrefsStore
import com.yoyo.reminder.core.data.prefs.ThemePref
import com.yoyo.reminder.core.notification.ReminderNotifier
import com.yoyo.reminder.core.notification.ReminderScheduler
import com.yoyo.reminder.core.ui.theme.ThemeMode
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject

/** Single activity (PRD 1.1). Deep links arrive here and are handed to the navigation shell. */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var prefs: Lazy<PrefsStore>
    @Inject lateinit var scheduler: Lazy<ReminderScheduler>

    private val links = MutableStateFlow<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        acknowledge(intent)
        links.value = intent?.takeIf { it.action == Intent.ACTION_VIEW }
        setContent {
            val p by prefs.get().prefs.collectAsStateWithLifecycle()
            val mode = when (p.theme) { ThemePref.SYSTEM -> ThemeMode.SYSTEM; ThemePref.LIGHT -> ThemeMode.LIGHT; ThemePref.DARK -> ThemeMode.DARK }
            YoyoTheme(mode, p.reduceMotion) {
                AppShell(
                    consented = p.privacyAcceptedVersion == PrefsStore.PRIVACY_POLICY_VERSION || p.localBasicMode,
                    appScope = lifecycleScope,
                    links = links,
                    onConsented = { (application as YoyoApp).startServices() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        acknowledge(intent)
        if (intent.action == Intent.ACTION_VIEW) links.value = intent
    }

    override fun onResume() {
        super.onResume()
        if (isConsented()) scheduler.get().onAppResumed()
    }

    private fun isConsented(): Boolean = prefs.get().current.let { it.privacyAcceptedVersion == PrefsStore.PRIVACY_POLICY_VERSION || it.localBasicMode }

    /** Opening a reminder from its notification counts as acknowledging it (AckType.OPENED, T22). */
    private fun acknowledge(intent: Intent?) {
        val key = intent?.getStringExtra(ReminderNotifier.EXTRA_KEY) ?: return
        scheduler.get().onAction(key, ReminderNotifier.ACTION_OPEN, 0, null)
    }
}
