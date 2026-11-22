package com.yoyo.reminder.core.domain.compliance

import com.yoyo.reminder.core.domain.home.BannerIssue
import java.time.Duration
import java.time.Instant

enum class StartupStage { PRIVACY_PENDING, LOCAL_BASIC_MODE, INITIALIZING, READY }

/**
 * Start-up order of PRD R23.1 / 10.2: privacy consent, then initialisation, then business. Nothing
 * that collects data starts before consent. Refusing leads to the local basic mode (Q4 default): no
 * network, no SDK, no account, but local creation and reminders work. A new policy version asks again.
 */
class PrivacyGate(private val currentPolicyVersion: Int, acceptedVersion: Int?) {
    var stage: StartupStage = if (acceptedVersion != null && acceptedVersion >= currentPolicyVersion) StartupStage.INITIALIZING else StartupStage.PRIVACY_PENDING
        private set

    fun accept() { stage = StartupStage.INITIALIZING }
    fun refuse() { stage = StartupStage.LOCAL_BASIC_MODE }
    fun initialised() {
        check(stage == StartupStage.INITIALIZING) { "initialise only after consent" }
        stage = StartupStage.READY
    }

    fun mayInitialiseCollectors(): Boolean = stage == StartupStage.INITIALIZING || stage == StartupStage.READY
    fun mayUseNetwork(): Boolean = mayInitialiseCollectors()
    fun localFeaturesAvailable(): Boolean = stage == StartupStage.LOCAL_BASIC_MODE || stage == StartupStage.READY

    /** First launch shows only the agreement, never a system permission dialog (D1). */
    fun systemPermissionPromptsAtStartup(): List<String> = emptyList()
}

enum class PermissionTrigger { FIRST_LAUNCH, SAVE_TIMED_REMINDER, CHOOSE_ALARM_MODE, ENABLE_HOLIDAYS, PICK_RINGTONE }

/**
 * When each runtime permission is asked (PRD 10.1 as revised by C1, T13, T14): none at first launch;
 * notifications and exact alarms when the first timed reminder is saved; full screen when the alarm
 * mode is first chosen; picking a ringtone needs no permission (system picker / SAF).
 */
object PermissionPlanner {
    const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
    const val SCHEDULE_EXACT_ALARM = "android.permission.SCHEDULE_EXACT_ALARM"
    const val USE_FULL_SCREEN_INTENT = "android.permission.USE_FULL_SCREEN_INTENT"

    /** Permissions the MVP manifest declares; location, calendar, media and DND access are not among them. */
    val MVP_MANIFEST: Set<String> = setOf(
        POST_NOTIFICATIONS, SCHEDULE_EXACT_ALARM, USE_FULL_SCREEN_INTENT,
        "android.permission.RECEIVE_BOOT_COMPLETED", "android.permission.FOREGROUND_SERVICE",
        "android.permission.FOREGROUND_SERVICE_SPECIAL_USE", "android.permission.INTERNET", "android.permission.VIBRATE",
        "android.permission.WAKE_LOCK",
    )
    val NOT_IN_MVP: Set<String> = setOf(
        "android.permission.ACCESS_FINE_LOCATION", "android.permission.READ_CALENDAR", "android.permission.READ_MEDIA_AUDIO",
        "android.permission.ACCESS_NOTIFICATION_POLICY", "android.permission.READ_PHONE_STATE", "android.permission.READ_CONTACTS",
    )

    fun promptsFor(trigger: PermissionTrigger, sdkInt: Int, granted: Set<String>): List<String> {
        val wanted = when (trigger) {
            PermissionTrigger.FIRST_LAUNCH, PermissionTrigger.PICK_RINGTONE -> emptyList()
            PermissionTrigger.SAVE_TIMED_REMINDER -> listOfNotNull(
                POST_NOTIFICATIONS.takeIf { sdkInt >= 33 },
                SCHEDULE_EXACT_ALARM.takeIf { sdkInt >= 31 },
            )
            PermissionTrigger.ENABLE_HOLIDAYS -> listOfNotNull(POST_NOTIFICATIONS.takeIf { sdkInt >= 33 })
            PermissionTrigger.CHOOSE_ALARM_MODE -> listOfNotNull(USE_FULL_SCREEN_INTENT.takeIf { sdkInt >= 34 })
        }
        return wanted.filter { it !in granted }
    }
}

data class DependencyState(
    val notificationsEnabled: Boolean = true,
    val exactAlarmGranted: Boolean = true,
    val fullScreenGranted: Boolean = true,
    val batteryUnrestricted: Boolean = false,
    val networkAvailable: Boolean = true,
    val loggedIn: Boolean = false,
    val holidayDataFresh: Boolean = true,
    val serverAvailable: Boolean = true,
    val oemBackgroundRestricted: Boolean = false,
    val forceStoppedRecently: Boolean = false,
)

enum class Degraded {
    IN_APP_LIST_ONLY, MAY_BE_DELAYED_LABEL, HIGH_PRIORITY_INSTEAD_OF_FULL_SCREEN, BATTERY_GUIDE, QUEUE_SYNC,
    LOCAL_ONLY, BUILT_IN_HOLIDAY_DATA, RETRY_QUEUE, OEM_GUIDE,
}

data class DegradationResult(val behaviours: Set<Degraded>, val banners: Set<BannerIssue>, val coreCreationAvailable: Boolean)

/** The degradation matrix of PRD R30 (as revised by C20 and T14). Core creation is never blocked (D3). */
object DegradationMatrix {
    fun evaluate(s: DependencyState): DegradationResult {
        val b = mutableSetOf<Degraded>()
        val banners = mutableSetOf<BannerIssue>()
        if (!s.notificationsEnabled) { b += Degraded.IN_APP_LIST_ONLY; banners += BannerIssue.NOTIFICATIONS_OFF }
        if (!s.exactAlarmGranted) { b += Degraded.MAY_BE_DELAYED_LABEL; banners += BannerIssue.EXACT_ALARM_OFF }
        if (!s.fullScreenGranted) b += Degraded.HIGH_PRIORITY_INSTEAD_OF_FULL_SCREEN
        if (!s.batteryUnrestricted) b += Degraded.BATTERY_GUIDE
        if (!s.networkAvailable && s.loggedIn) b += Degraded.QUEUE_SYNC
        if (!s.loggedIn) b += Degraded.LOCAL_ONLY
        if (!s.holidayDataFresh) { b += Degraded.BUILT_IN_HOLIDAY_DATA; banners += BannerIssue.HOLIDAY_DATA_OUTDATED }
        if (!s.serverAvailable && s.loggedIn) { b += Degraded.RETRY_QUEUE; banners += BannerIssue.SYNC_ERROR }
        if (s.oemBackgroundRestricted) b += Degraded.OEM_GUIDE
        if (s.forceStoppedRecently) banners += BannerIssue.FORCE_STOPPED
        return DegradationResult(b, banners, coreCreationAvailable = true)
    }
}

data class LogLine(val at: Instant, val namespace: String, val message: String)

data class DiagnosticsPackage(
    val appVersion: String,
    val sdkInt: Int,
    val oemCategory: String,
    val permissions: Map<String, Boolean>,
    val from: Instant,
    val to: Instant,
    val lines: List<String>,
)

/**
 * Feedback and diagnostics export (PRD 29.7 R39, D13): the last seven days of the current account's
 * log, with event titles, notes, course names, rooms, phone numbers, e-mail addresses and tokens
 * removed. The user sees the package and must confirm before the system share sheet opens; nothing is
 * uploaded automatically.
 */
object DiagnosticsExporter {
    const val MASK = "[已隐藏]"
    private val phone = Regex("(?<!\\d)1[3-9]\\d{9}(?!\\d)")
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val bearer = Regex("(?i)bearer\\s+[A-Za-z0-9._~+/=-]+")
    private val jwt = Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
    private val tokenField = Regex("(?i)(token|password|secret)=[^\\s&]+")

    fun build(
        log: List<LogLine>,
        namespace: String,
        now: Instant,
        sensitiveTexts: Collection<String>,
        appVersion: String,
        sdkInt: Int,
        oemCategory: String,
        permissions: Map<String, Boolean>,
    ): DiagnosticsPackage {
        val from = now.minus(Duration.ofDays(7))
        val secrets = sensitiveTexts.filter { it.isNotBlank() }.sortedByDescending { it.length }
        val lines = log.filter { it.namespace == namespace && !it.at.isBefore(from) && !it.at.isAfter(now) }
            .sortedBy { it.at }
            .map { "${it.at} ${redact(it.message, secrets)}" }
        return DiagnosticsPackage(appVersion, sdkInt, oemCategory, permissions, from, now, lines)
    }

    fun redact(text: String, secrets: Collection<String> = emptyList()): String {
        var out = text
        for (s in secrets) out = out.replace(s, MASK)
        for (r in listOf(jwt, bearer, tokenField, email, phone)) out = r.replace(out, MASK)
        return out
    }

    fun share(pkg: DiagnosticsPackage, userConfirmed: Boolean): DiagnosticsPackage {
        require(userConfirmed) { "the user must review and confirm the package first" }
        return pkg
    }
}

/** Feature metrics carry no free text (PRD R39): name, result, duration, error code, versions, OEM class. */
data class FeatureMetric(val feature: String, val success: Boolean, val durationMs: Long, val errorCode: Int?, val appVersion: String, val sdkInt: Int, val oemCategory: String) {
    init {
        require(feature.matches(Regex("^[a-z][a-z0-9_.]{1,63}$"))) { "feature must be an identifier, not free text" }
        require(oemCategory.matches(Regex("^[a-z]{2,16}$"))) { "oemCategory must be a category id" }
    }
}

/** Anonymous statistics can be switched off; then pending events are discarded (PRD R39). */
class MetricsQueue(private var consent: Boolean) {
    private val pending = ArrayList<FeatureMetric>()
    fun record(m: FeatureMetric) { if (consent) pending += m }
    fun setConsent(on: Boolean) {
        consent = on
        if (!on) pending.clear()
    }
    fun pendingCount(): Int = pending.size
}
