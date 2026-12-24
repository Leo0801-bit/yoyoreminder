package com.yoyo.reminder.core.data.prefs

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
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
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.temporal.WeekFields
import java.util.Locale

enum class ThemePref { SYSTEM, LIGHT, DARK }
enum class WidgetDensity { COMFORTABLE, COMPACT }
enum class RegionMode { AUTO, ON, OFF }
enum class WeekStartPref { SYSTEM, MONDAY, SUNDAY }

enum class AppLanguage(val tag: String, val nativeLabel: String) {
    SYSTEM("", ""),
    ZH_CN("zh-CN", "简体中文"),
    ZH_TW("zh-TW", "繁體中文"),
    EN("en", "English"),
    ES("es", "Español"),
    JA("ja", "日本語"),
    KO("ko", "한국어"),
    FR("fr", "Français"),
    DE("de", "Deutsch"),
    ;

    companion object {
        fun of(tag: String): AppLanguage = entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) } ?: SYSTEM
    }
}

/**
 * Synchronous locale helper for per-app language switching on API 26–35 without AppCompat.
 * On Android 13+ (API 33+), delegates to system [LocaleManager]; on older versions wraps [Context] at attach time.
 */
object LocaleBoot {
    private const val PREFS_NAME = "yoyo_locale_boot"
    private const val KEY_TAG = "lang_tag"

    fun currentTag(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sys = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            if (sys != null && !sys.isEmpty) return sys.toLanguageTags().substringBefore(',')
        }
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_TAG, "").orEmpty()
    }

    fun apply(context: Context, tag: String): Boolean {
        val clean = AppLanguage.of(tag).tag
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_TAG, clean).commit()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = context.getSystemService(LocaleManager::class.java)
            val target = if (clean.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(clean)
            if (lm != null && lm.applicationLocales != target) {
                lm.applicationLocales = target
            }
            return false
        }
        return true
    }

    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_TAG, "").orEmpty()
        if (tag.isEmpty()) return base
        val locales = LocaleList.forLanguageTags(tag)
        if (locales.isEmpty) return base
        Locale.setDefault(locales[0])
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocales(locales)
        return base.createConfigurationContext(cfg)
    }
}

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
    /** BCP-47 language tag ("" = follow system). */
    val languageTag: String = "",
    /** Chinese lunar calendar, 24 solar terms, legal shifted workdays, Chinese 教务 import & ICP number. */
    val chinaMode: RegionMode = RegionMode.AUTO,
    /** First day of week in calendar views. */
    val weekStart: WeekStartPref = WeekStartPref.SYSTEM,
) {
    fun effectiveChinaFeatures(locale: Locale): Boolean = when (chinaMode) {
        RegionMode.ON -> true
        RegionMode.OFF -> false
        RegionMode.AUTO -> locale.language == "zh" && (locale.country.isEmpty() || locale.country.equals("CN", ignoreCase = true))
    }

    fun effectiveWeekStart(locale: Locale): DayOfWeek = when (weekStart) {
        WeekStartPref.MONDAY -> DayOfWeek.MONDAY
        WeekStartPref.SUNDAY -> DayOfWeek.SUNDAY
        WeekStartPref.SYSTEM -> if (WeekFields.of(locale).firstDayOfWeek == DayOfWeek.SUNDAY) DayOfWeek.SUNDAY else DayOfWeek.MONDAY
    }
}

private val Context.store: DataStore<Preferences> by preferencesDataStore(name = "yoyo_prefs")

class PrefsStore(context: Context, scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val ds = appContext.store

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
        val language = stringPreferencesKey("language_tag")
        val chinaMode = stringPreferencesKey("china_mode")
        val weekStart = stringPreferencesKey("week_start")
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
        languageTag = p[K.language] ?: LocaleBoot.currentTag(appContext),
        chinaMode = p[K.chinaMode]?.let { runCatching { RegionMode.valueOf(it) }.getOrNull() } ?: RegionMode.AUTO,
        weekStart = p[K.weekStart]?.let { runCatching { WeekStartPref.valueOf(it) }.getOrNull() } ?: WeekStartPref.SYSTEM,
    )

    /** Loaded once at startup (a small file); afterwards observed. Receivers read [current] synchronously. */
    val prefs: StateFlow<Prefs> = ds.data.map(::read).stateIn(scope, SharingStarted.Eagerly, runBlocking { read(ds.data.first()) })
    val current: Prefs get() = prefs.value

    suspend fun acceptPrivacy(version: Int) { ds.edit { it[K.privacy] = version; it[K.basic] = false } }
    suspend fun enterLocalBasicMode() { ds.edit { it[K.basic] = true } }

    /**
     * 撤回同意（个人信息保护法要求可撤回）：清掉同意状态并退出本地基础模式，界面会回到首启隐私页。
     * 本机数据不删除——用户只是不再同意联网处理，卸载才是彻底删除。
     */
    suspend fun withdrawPrivacy() { ds.edit { it[K.privacy] = 0; it[K.basic] = false } }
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

    suspend fun setLanguageTag(tag: String) {
        val clean = AppLanguage.of(tag).tag
        ds.edit { it[K.language] = clean }
    }

    suspend fun setChinaMode(mode: RegionMode) { ds.edit { it[K.chinaMode] = mode.name } }
    suspend fun setWeekStart(pref: WeekStartPref) { ds.edit { it[K.weekStart] = pref.name } }

    companion object {
        /** Bump when the bundled privacy policy text changes; users must accept again (R29.5). */
        const val PRIVACY_POLICY_VERSION = 1
    }
}
