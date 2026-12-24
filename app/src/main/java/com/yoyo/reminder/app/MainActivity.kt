package com.yoyo.reminder.app

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalConfiguration
import com.yoyo.reminder.core.data.prefs.LocaleBoot
import com.yoyo.reminder.core.ui.text.LocalChinaFeatures
import com.yoyo.reminder.core.ui.text.LocalWeekStart
import com.yoyo.reminder.core.ui.theme.LocalThemeTransition
import com.yoyo.reminder.core.ui.theme.ThemeTransitionHost
import java.util.Locale
import kotlinx.coroutines.launch
import android.content.pm.ApplicationInfo
import android.util.Log
import com.yoyo.reminder.core.ui.glass.GlassDebug
import com.yoyo.reminder.core.ui.glass.GlassSwitch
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

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleBoot.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // W9-01a: the liquid-glass switch. No remote-config channel exists yet, so decorativeBlur is "unavailable"
        // and counts as true (D-003); debug builds say so once. (The app has no BuildConfig; the debuggable flag is
        // the same signal.)
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        GlassDebug.enabled = debuggable
        GlassSwitch.init(this)
        if (debuggable) Log.d("YoyoGlass", "Glass: remote config unavailable")
        // W9-01e: the window behind the app follows the app's theme (dark by default), so a cold start does not flash
        // the light window background before the first frame.
        applyWindowTheme(effectiveDark(prefs.get().prefs.value.theme, systemDark()))
        acknowledge(intent)
        links.value = intent?.takeIf { it.action == Intent.ACTION_VIEW }
        setContent {
            val p by prefs.get().prefs.collectAsStateWithLifecycle()
            val mode = when (p.theme) { ThemePref.SYSTEM -> ThemeMode.SYSTEM; ThemePref.LIGHT -> ThemeMode.LIGHT; ThemePref.DARK -> ThemeMode.DARK }
            val dark = effectiveDark(p.theme, isSystemInDarkTheme())
            // Status / navigation bar icons and the window colour follow the app's theme, not the system's.
            SideEffect { applyWindowTheme(dark) }
            ThemeTransitionHost(dark, animate = !p.reduceMotion) {
                val transition = LocalThemeTransition.current
                val cfg = LocalConfiguration.current
                val locale = cfg.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()
                val chinaFeatures = p.effectiveChinaFeatures(locale)
                val weekStart = p.effectiveWeekStart(locale)
                YoyoTheme(mode, p.reduceMotion) {
                    CompositionLocalProvider(
                        LocalChinaFeatures provides chinaFeatures,
                        LocalWeekStart provides weekStart,
                    ) {
                        AppShell(
                            consented = p.privacyAcceptedVersion == PrefsStore.PRIVACY_POLICY_VERSION || p.localBasicMode,
                            localOnly = p.localBasicMode,
                            appScope = lifecycleScope,
                            links = links,
                            onConsented = { (application as YoyoApp).startServices() },
                            dark = dark,
                            // W9-01e: the top-bar capsule switches light <-> dark directly (and leaves "follow system");
                            // the new theme spreads out as a circle from the button until it covers the screen.
                            onToggleTheme = { center ->
                                val next = if (dark) ThemePref.LIGHT else ThemePref.DARK
                                val apply = {
                                    lifecycleScope.launch { prefs.get().setTheme(next) }
                                    Unit
                                }
                                transition?.switch(apply, origin = center) ?: apply()
                            },
                        )
                    }
                }
            }
        }
    }

    private fun systemDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun effectiveDark(theme: ThemePref, systemDark: Boolean): Boolean = when (theme) {
        ThemePref.SYSTEM -> systemDark
        ThemePref.LIGHT -> false
        ThemePref.DARK -> true
    }

    private var windowDark: Boolean? = null

    private fun applyWindowTheme(dark: Boolean) {
        if (windowDark == dark) return
        windowDark = dark
        val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        window.setBackgroundDrawable(ColorDrawable(getColor(if (dark) R.color.yoyo_background_dark else R.color.yoyo_background)))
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
