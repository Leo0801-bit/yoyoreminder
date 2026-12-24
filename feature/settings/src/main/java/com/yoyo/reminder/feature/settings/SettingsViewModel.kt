package com.yoyo.reminder.feature.settings

import android.app.Activity
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.alarm.AlarmState
import com.yoyo.reminder.core.data.platform.ReminderEngine
import com.yoyo.reminder.core.data.prefs.AppLanguage
import com.yoyo.reminder.core.data.prefs.LocaleBoot
import com.yoyo.reminder.core.data.prefs.Prefs
import com.yoyo.reminder.core.data.prefs.PrefsStore
import com.yoyo.reminder.core.data.prefs.RegionMode
import com.yoyo.reminder.core.data.prefs.ThemePref
import com.yoyo.reminder.core.data.prefs.WeekStartPref
import com.yoyo.reminder.core.data.prefs.WidgetDensity
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.SaveState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.LocalTime
import javax.inject.Inject

/** Preferences, scheduler state and data shared by the settings pages. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repo: Repository,
    private val prefs: PrefsStore,
    val engine: ReminderEngine,
) : ViewModel() {
    val data = repo.data
    val prefsFlow: StateFlow<Prefs> = prefs.prefs
    val alarms: StateFlow<AlarmState> = engine.state
    val saveState: StateFlow<SaveState> = repo.saveState
    val now get() = repo.time.now()
    val zone get() = repo.time.zone()
    val today get() = now.atZone(zone).toLocalDate()

    fun setTheme(t: ThemePref) = viewModelScope.launch { prefs.setTheme(t) }
    fun setReduceMotion(on: Boolean) = viewModelScope.launch { prefs.setReduceMotion(on) }
    fun setAllDayAnchor(t: LocalTime) = viewModelScope.launch { prefs.setAllDayAnchor(t) }
    fun setLockDetails(on: Boolean) = viewModelScope.launch { prefs.setLockScreenDetails(on) }
    fun setAlarmLoud(on: Boolean) = viewModelScope.launch { prefs.setAlarmIgnoresSilent(on) }
    fun setSnooze(minutes: Long) = viewModelScope.launch { prefs.setDefaultSnooze(minutes) }
    fun setWidget(listId: String?, density: WidgetDensity) = viewModelScope.launch { prefs.setWidget(listId, density) }
    fun acceptPrivacy() = viewModelScope.launch { prefs.acceptPrivacy(PrefsStore.PRIVACY_POLICY_VERSION) }
    fun localBasicMode() = viewModelScope.launch { prefs.enterLocalBasicMode() }
    fun withdrawPrivacy() = viewModelScope.launch { prefs.withdrawPrivacy() }
    fun test(mode: AlertMode) = engine.scheduleTest(mode, TEST_DELAY_SECONDS)
    fun retrySave() = repo.retrySave()
    suspend fun integrityOk(): Boolean = repo.integrityCheck()

    fun setChinaMode(mode: RegionMode) = viewModelScope.launch { prefs.setChinaMode(mode) }
    fun setWeekStart(pref: WeekStartPref) = viewModelScope.launch { prefs.setWeekStart(pref) }

    fun setLanguage(context: Context, lang: AppLanguage) {
        viewModelScope.launch {
            prefs.setLanguageTag(lang.tag)
            if (LocaleBoot.apply(context, lang.tag)) {
                (context as? Activity)?.recreate()
            }
        }
    }

    companion object {
        const val TEST_DELAY_SECONDS = 10L
    }
}
