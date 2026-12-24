package com.yoyo.reminder.core.ui.nav

import android.net.Uri
import androidx.compose.runtime.staticCompositionLocalOf
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Navigation contract shared by feature modules. Features may not depend on each other (PRD 1.4), so they
 * navigate by route through [AppNavigator]; the graph itself is assembled in :app (PRD 22.2).
 */
object Routes {
    // The four bottom tabs of PRD 22.3.
    const val TODAY = "today"
    const val CALENDAR = "calendar"
    const val TIMETABLE = "timetable"
    const val SETTINGS = "settings"

    const val PRIVACY = "privacy"

    // Account (PocketBase): without a session the app opens on LOGIN (password or email code, and registration). No bottom bar.
    const val LOGIN = "login"
    val AUTH = setOf(LOGIN)
    const val EVENT_DETAIL = "event/{id}?occ={occ}"
    const val EVENT_EDIT = "edit?id={id}&date={date}&occ={occ}"
    const val SEARCH = "search"
    const val BATCH = "batch"
    const val MAKEUP = "makeup"
    const val HOLIDAYS = "holidays"
    const val HOLIDAY_SETTINGS = "holiday/{category}"
    const val COURSE_EDIT = "course?slot={slot}&weekday={weekday}&section={section}"
    const val SEMESTERS = "semesters"
    const val IMPORT = "import"
    const val IMPORT_PREVIEW = "import/preview"
    const val IMPORT_RESULT = "import/result"
    const val SELF_CHECK = "selfcheck"
    const val PERMISSIONS = "permissions"
    const val OEM_GUIDE = "oem"
    const val SNOOZE_INFO = "snooze"
    const val RECOVERY = "recovery"
    const val APPEARANCE = "appearance"
    const val ABOUT = "about"
    const val WIDGET_CONFIG = "widget"
    const val FEEDBACK = "feedback"
    const val BACKUP = "backup"
    const val LISTS = "lists"

    fun eventDetail(id: String, occurrence: LocalDateTime? = null) = "event/${Uri.encode(id)}?occ=${occurrence ?: ""}"
    fun eventEdit(id: String? = null, date: LocalDate? = null, occurrence: LocalDateTime? = null) =
        "edit?id=${id?.let(Uri::encode) ?: ""}&date=${date ?: ""}&occ=${occurrence ?: ""}"
    fun holidaySettings(category: String) = "holiday/$category"
    fun courseEdit(slotId: String? = null, weekday: Int? = null, section: Int? = null) =
        "course?slot=${slotId?.let(Uri::encode) ?: ""}&weekday=${weekday ?: ""}&section=${section ?: ""}"

    /** 教务导课: choose the system and address (timetable import from academic-affairs systems). */
    const val IMPORT_EDU = "import/edu"

    /** In-app browser of the 教务 / AI web import; mode is "edu" (一键导课) or "ai" (AI 网页识别). */
    const val IMPORT_WEB = "import/web?mode={mode}&system={system}&url={url}"

    /** AI recognition of a screenshot or pasted text. */
    const val IMPORT_AI = "import/ai"
    const val AI_SETTINGS = "import/ai-settings"

    /** Remote .ics / WebCal calendar subscription (Canvas, Google Calendar, Moodle, etc.). */
    const val IMPORT_ICS_SUB = "import/ics-sub"

    /** 按学校匹配上课时间: look up the school's section times on the web and apply them to the semester. */
    const val SCHOOL_TIMES = "semesters/school-times"

    fun importWeb(
        mode: String,
        system: String,
        url: String,
    ) = "import/web?mode=$mode&system=$system&url=${Uri.encode(url)}"

    val TABS = listOf(TODAY, CALENDAR, TIMETABLE, SETTINGS)

    /** Deep link used by reminder notifications (R26.10): yoyo://event/{id}?occ=... */
    const val DEEP_LINK_EVENT = "yoyo://event/{id}?occ={occ}"
}

interface AppNavigator {
    fun open(route: String)
    fun back()
    fun openTab(route: String)
    /** On wide screens the event detail opens in the right pane instead of a new page (R42). */
    fun openEvent(id: String, occurrence: LocalDateTime? = null)
    fun quickCreate(date: LocalDate? = null)
}

val LocalNavigator = staticCompositionLocalOf<AppNavigator> { error("AppNavigator not provided") }
