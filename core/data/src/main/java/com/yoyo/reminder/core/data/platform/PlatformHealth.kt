package com.yoyo.reminder.core.data.platform

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.yoyo.reminder.core.domain.compliance.DependencyState
import com.yoyo.reminder.core.domain.compliance.PermissionPlanner

/** The five health items of R3.5. AUTOSTART cannot be read on any vendor ROM and is confirmed manually. */
enum class HealthItem { NOTIFICATIONS, EXACT_ALARM, FULL_SCREEN, BATTERY, AUTOSTART }

data class HealthStatus(val item: HealthItem, val ok: Boolean?, val readable: Boolean = true)

/** Device facts for the degradation matrix and the health check; re-read on every resume (R29.6). */
data class PlatformHealth(
    val notifications: Boolean,
    val exactAlarm: Boolean,
    val fullScreen: Boolean,
    val batteryUnrestricted: Boolean,
    val disabledChannels: List<String>,
    val sdkInt: Int = Build.VERSION.SDK_INT,
) {
    val items: List<HealthStatus>
        get() = listOf(
            HealthStatus(HealthItem.NOTIFICATIONS, notifications && disabledChannels.isEmpty()),
            HealthStatus(HealthItem.EXACT_ALARM, exactAlarm),
            HealthStatus(HealthItem.FULL_SCREEN, fullScreen),
            HealthStatus(HealthItem.BATTERY, batteryUnrestricted),
            HealthStatus(HealthItem.AUTOSTART, null, readable = false),
        )

    val allReadableOk: Boolean get() = items.filter { it.readable }.all { it.ok == true }

    fun granted(): Set<String> = buildSet {
        if (notifications) add(PermissionPlanner.POST_NOTIFICATIONS)
        if (exactAlarm) add(PermissionPlanner.SCHEDULE_EXACT_ALARM)
        if (fullScreen) add(PermissionPlanner.USE_FULL_SCREEN_INTENT)
    }

    fun dependencies(holidayDataFresh: Boolean, forceStoppedRecently: Boolean) = DependencyState(
        notificationsEnabled = notifications && disabledChannels.isEmpty(),
        exactAlarmGranted = exactAlarm,
        fullScreenGranted = fullScreen,
        batteryUnrestricted = batteryUnrestricted,
        holidayDataFresh = holidayDataFresh,
        oemBackgroundRestricted = Oem.current() != Oem.OTHER,
        forceStoppedRecently = forceStoppedRecently,
    )

    companion object {
        /**
         * Whether the previous process ended by a user force stop (R23.7). A force stop also clears every alarm, so
         * the home page shows a persistent banner until the user has seen it; read from ApplicationExitInfo (API 30+).
         */
        fun lastExitWasForceStop(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
            val am = context.getSystemService(android.app.ActivityManager::class.java)
            val last = am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull() ?: return false
            return last.reason == android.app.ApplicationExitInfo.REASON_USER_STOPPED
        }

        fun read(context: Context, engine: ReminderEngine?): PlatformHealth {
            val notifications = NotificationManagerCompat.from(context).areNotificationsEnabled()
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
            val full = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
            val battery = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
            return PlatformHealth(notifications, exact, full, battery, engine?.disabledChannels().orEmpty())
        }
    }
}

/** Phone makers with their own background / autostart controls (R23.8). */
enum class Oem {
    XIAOMI, HUAWEI, HONOR, OPPO, VIVO, ONEPLUS, OTHER;

    companion object {
        fun current(): Oem = when (Build.MANUFACTURER.lowercase()) {
            "xiaomi", "redmi", "poco" -> XIAOMI
            "huawei" -> HUAWEI
            "honor" -> HONOR
            "oppo", "realme" -> OPPO
            "vivo", "iqoo" -> VIVO
            "oneplus" -> ONEPLUS
            else -> OTHER
        }
    }
}

/**
 * Jumps into system settings. Every jump falls back to the app details page when a vendor page is missing; the
 * calling page shows the manual path and a re-check button instead of looping (29.3).
 */
object SystemSettings {
    private const val TAG = "YoyoSettings"

    private fun Context.tryStart(vararg intents: Intent): Boolean {
        for (i in intents) {
            try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (e: ActivityNotFoundException) {
                Log.i(TAG, "no activity for $i")
            } catch (e: SecurityException) {
                Log.i(TAG, "not allowed: $i")
            }
        }
        return false
    }

    private fun appDetails(ctx: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))

    fun notifications(ctx: Context) =
        ctx.tryStart(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName), appDetails(ctx))

    fun exactAlarm(ctx: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        ctx.tryStart(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")), appDetails(ctx))

    fun fullScreen(ctx: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        ctx.tryStart(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}")), appDetails(ctx))

    /** Battery: only the settings list, never the direct whitelist request (R22 10.2). */
    fun battery(ctx: Context) = ctx.tryStart(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appDetails(ctx))

    fun appDetailsPage(ctx: Context) = ctx.tryStart(appDetails(ctx))

    fun start(ctx: Context, intent: Intent) = ctx.tryStart(intent, appDetails(ctx))

    /** Vendor autostart / background pages; the component names are the commonly published ones and may change. */
    fun oem(ctx: Context, oem: Oem = Oem.current()): Boolean {
        val pkg = ctx.packageName
        val candidates = when (oem) {
            Oem.XIAOMI -> listOf(
                Intent("miui.intent.action.APP_PERM_EDITOR")
                    .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", pkg),
                Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            )
            Oem.HUAWEI, Oem.HONOR -> listOf(
                Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
                Intent().setComponent(ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            )
            Oem.OPPO -> listOf(Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")))
            Oem.VIVO -> listOf(Intent().setComponent(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")))
            Oem.ONEPLUS -> listOf(Intent().setComponent(ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")))
            Oem.OTHER -> emptyList()
        }
        return ctx.tryStart(*(candidates + appDetails(ctx)).toTypedArray())
    }
}
