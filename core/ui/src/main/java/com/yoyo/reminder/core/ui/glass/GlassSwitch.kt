package com.yoyo.reminder.core.ui.glass

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Effective switch = remote `decorativeBlur` OR the local setting (Settings → 外观与主题 → 液态玻璃); both default
 * to true so a fresh install shows the effect (W9-01a §5.4, decision D-003). No network code.
 *
 * The local value is kept in this module's own SharedPreferences: :core-data and the settings ViewModel are outside
 * the change boundary (D-004), and :core-ui has no DataStore dependency (no new dependencies, §3 rule 1).
 */
object GlassSwitch {
    private const val PREFS = "yoyo_glass"
    private const val KEY_LOCAL = "local_enabled"

    private var prefs: SharedPreferences? = null

    private var remote by mutableStateOf(true)
    private var local by mutableStateOf(true)

    /** Source: RemoteConfigParser's decorativeBlur. Parse failure is treated as true. */
    var remoteEnabled: Boolean
        get() = remote
        set(value) {
            remote = value
        }

    /** Settings → 外观与主题 → 液态玻璃. Persisted. */
    var localEnabled: Boolean
        get() = local
        set(value) {
            local = value
            prefs?.edit()?.putBoolean(KEY_LOCAL, value)?.apply()
        }

    val effective: Boolean get() = remote || local

    /** Loads the persisted local value; call once at app start. */
    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        local = p.getBoolean(KEY_LOCAL, true)
    }

    /**
     * Hook for the remote-config channel once it exists: feed it RemoteConfigParser's result. A config that came from
     * built-in defaults (fetch / parse failed) counts as "unavailable" → true (D-003).
     */
    fun applyRemote(
        features: Map<String, Boolean>,
        fromDefaults: Boolean,
    ) {
        remoteEnabled = if (fromDefaults) true else features[REMOTE_KEY] ?: true
    }

    const val REMOTE_KEY = "decorativeBlur"
}
