package com.yoyo.reminder.core.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.yoyo.reminder.core.data.model.GUEST_NAMESPACE
import com.yoyo.reminder.core.model.time.TimeConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import java.time.LocalTime

enum class ThemePref { SYSTEM, LIGHT, DARK }
enum class WidgetDensity { COMFORTABLE, COMPACT }

/**
 * Device preferences (not user data, so not in backups). No secrets live here: tokens would go to encrypted
 * storage and reminder text is in Room, encrypted (PRD 1.2).
 */
data class Prefs(
    /** Privacy policy version the user accepted; null = never accepted (R22, R29.5). */
    val privacyAcceptedVersion: Int? = null,
    /** The user chose "不同意，仅本地查看" (R22: local basic mode). */
    val localBasicMode: Boolean = false,
    val namespace: String = GUEST_NAMESPACE,
    /** W9-01e: dark by default; "follow system" is opt-in (docs/decisions/W9-01e-decisions.md). */
    val theme: ThemePref = ThemePref.DARK,
    val reduceMotion: Boolean = false,
    /** Anchor of all-day reminders, 09:00 by default (R34). */
    val allDayAnchor: LocalTime = LocalTime.of(TimeConstants.ALL_DAY_DEFAULT_HOUR, 0),
    /** Lock screen shows reminder details (R26.7); hidden by default. */
    val lockScreenDetails: Boolean = false,
    /** Alarm-mode reminders ring even when the phone is on silent (R26.6). */
    val alarmIgnoresSilent: Boolean = true,
    val defaultSnoozeMinutes: Long = 10,
    /** Anonymous feature metrics, only after privacy consent and switchable off (R39). */
    val metricsConsent: Boolean = false,
    val onboardingDismissed: Boolean = false,
    val widgetListId: String? = null,
    val widgetDensity: WidgetDensity = WidgetDensity.COMFORTABLE,
    /** Last time the app process ran; a long gap or a force stop triggers the home banner (R23.7). */
    val lastAliveAt: Long = 0,
    /** Missed reminders (dedupe keys) the user has already seen; the home banner only announces the others. */
    val seenMissedKeys: Set<String> = emptySet(),
)

private val Context.store: DataStore<Preferences> by preferencesDataStore(name = "yoyo_prefs")

class PrefsStore(context: Context, scope: CoroutineScope) {
    private val ds = context.applicationContext.store

    private object K {
        val privacy = intPreferencesKey("privacy_version")
        val basic = booleanPreferencesKey("local_basic")
        val ns = stringPreferencesKey("namespace")
        val theme = stringPreferencesKey("theme")
        val motion = booleanPreferencesKey("reduce_motion")
        val anchor = stringPreferencesKey("all_day_anchor")
        val lockDetails = booleanPreferencesKey("lock_details")
        val alarmLoud = booleanPreferencesKey("alarm_ignores_silent")
        val snooze = longPreferencesKey("snooze_default")
        val metrics = booleanPreferencesKey("metrics")
        val onboarding = booleanPreferencesKey("onboarding_dismissed")
        val widgetList = stringPreferencesKey("widget_list")
        val widgetDensity = stringPreferencesKey("widget_density")
        val alive = longPreferencesKey("last_alive")
        val seenMissed = stringSetPreferencesKey("seen_missed")
    }

    private fun read(p: Preferences) = Prefs(
        privacyAcceptedVersion = p[K.privacy],
        localBasicMode = p[K.basic] ?: false,
        namespace = p[K.ns] ?: GUEST_NAMESPACE,
        theme = p[K.theme]?.let { runCatching { ThemePref.valueOf(it) }.getOrNull() } ?: ThemePref.DARK,
        reduceMotion = p[K.motion] ?: false,
        allDayAnchor = p[K.anchor]?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: LocalTime.of(TimeConstants.ALL_DAY_DEFAULT_HOUR, 0),
        lockScreenDetails = p[K.lockDetails] ?: false,
        alarmIgnoresSilent = p[K.alarmLoud] ?: true,
        defaultSnoozeMinutes = p[K.snooze] ?: 10,
        metricsConsent = p[K.metrics] ?: false,
        onboardingDismissed = p[K.onboarding] ?: false,
        widgetListId = p[K.widgetList],
        widgetDensity = p[K.widgetDensity]?.let { runCatching { WidgetDensity.valueOf(it) }.getOrNull() } ?: WidgetDensity.COMFORTABLE,
        lastAliveAt = p[K.alive] ?: 0,
        seenMissedKeys = p[K.seenMissed] ?: emptySet(),
    )

    /** Loaded once at startup (a small file); afterwards observed. Receivers read [current] synchronously. */
    val prefs: StateFlow<Prefs> = ds.data.map(::read).stateIn(scope, SharingStarted.Eagerly, runBlocking { read(ds.data.first()) })
    val current: Prefs get() = prefs.value

    suspend fun acceptPrivacy(version: Int) { ds.edit { it[K.privacy] = version; it[K.basic] = false } }
    suspend fun enterLocalBasicMode() { ds.edit { it[K.basic] = true } }
    suspend fun setTheme(t: ThemePref) { ds.edit { it[K.theme] = t.name } }
    suspend fun setReduceMotion(on: Boolean) { ds.edit { it[K.motion] = on } }
    suspend fun setAllDayAnchor(t: LocalTime) { ds.edit { it[K.anchor] = t.toString() } }
    suspend fun setLockScreenDetails(on: Boolean) { ds.edit { it[K.lockDetails] = on } }
    suspend fun setAlarmIgnoresSilent(on: Boolean) { ds.edit { it[K.alarmLoud] = on } }
    suspend fun setDefaultSnooze(minutes: Long) { ds.edit { it[K.snooze] = minutes } }
    suspend fun setMetricsConsent(on: Boolean) { ds.edit { it[K.metrics] = on } }
    suspend fun dismissOnboarding() { ds.edit { it[K.onboarding] = true } }
    suspend fun setWidget(listId: String?, density: WidgetDensity) {
        ds.edit {
        if (listId == null) it.remove(K.widgetList) else it[K.widgetList] = listId
        it[K.widgetDensity] = density.name
        }
    }
    suspend fun markAlive(at: Long) { ds.edit { it[K.alive] = at } }

    /** Replaces the seen set with [keys] (the missed reminders on screen now), so it never grows past one window. */
    suspend fun markMissedSeen(keys: Set<String>) { ds.edit { it[K.seenMissed] = keys } }

    companion object {
        /** Bump when the bundled privacy policy text changes; users must accept again (R29.5). */
        const val PRIVACY_POLICY_VERSION = 1
    }
}
