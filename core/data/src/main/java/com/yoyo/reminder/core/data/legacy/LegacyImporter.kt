package com.yoyo.reminder.core.data.legacy

import android.util.Log
import com.yoyo.reminder.core.data.alarm.LoggedDelivery
import com.yoyo.reminder.core.data.backup.AppDataCodec
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.model.AckType
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.DeliveryLog
import com.yoyo.reminder.core.model.FailReason
import com.yoyo.reminder.core.model.ScheduleTier
import org.json.JSONObject
import java.io.File
import java.time.Instant

/**
 * One-time move of the pre-Room data files (build 0.1.0 kept everything in yoyo-data.json and yoyo-alarms.json)
 * into the database. The files are renamed to *.migrated only after the database write committed, so a crash
 * half-way never loses data; nothing is deleted.
 */
class LegacyImporter(private val filesDir: File) {
    private val dataFile get() = File(filesDir, DATA_FILE)
    private val alarmFile get() = File(filesDir, ALARM_FILE)

    fun hasLegacyData(): Boolean = dataFile.exists()

    /** The legacy snapshot re-homed to [namespace], or null when there is nothing (or nothing readable) to migrate. */
    fun readData(namespace: String, empty: AppData): AppData? {
        if (!dataFile.exists()) return null
        return try {
            val tables = AppDataCodec.decodeFile(dataFile.readText())
            AppDataCodec.fromTables(tables, empty).withNamespace(namespace)
        } catch (e: Exception) {
            Log.e(TAG, "legacy data unreadable; it stays on disk untouched", e)
            null
        }
    }

    /** Delivery history from the legacy scheduler file; registered alarms are rebuilt from the data instead. */
    fun readDeliveryLogs(namespace: String): List<LoggedDelivery> {
        if (!alarmFile.exists()) return emptyList()
        return try {
            val root = JSONObject(alarmFile.readText())
            val titles = HashMap<String, String>()
            listOf("slots", "showing", "oneOff").forEach { key ->
                val arr = root.optJSONArray(key) ?: return@forEach
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val reminders = o.optJSONArray("reminders")
                    if (reminders != null) {
                        for (j in 0 until reminders.length()) reminders.getJSONObject(j).let { r -> titles[r.getString("key")] = r.optString("title") }
                    } else {
                        titles[o.getString("key")] = o.optString("title")
                    }
                }
            }
            val logs = root.optJSONArray("logs") ?: return emptyList()
            (0 until logs.length()).map { logs.getJSONObject(it) }.map { o ->
                fun t(k: String) = if (o.has(k) && !o.isNull(k)) Instant.parse(o.getString(k)) else null
                LoggedDelivery(
                    DeliveryLog(
                        o.getString("key"), namespace, AlertMode.valueOf(o.getString("mode")), ScheduleTier.valueOf(o.getString("tier")),
                        Instant.parse(o.getString("at")), t("fired"), t("posted"), t("ack"),
                        if (o.isNull("ackType") || !o.has("ackType")) null else AckType.valueOf(o.getString("ackType")),
                        o.optInt("snooze"), if (o.isNull("fail") || !o.has("fail")) null else FailReason.valueOf(o.getString("fail")), t("cancelled"),
                    ),
                    titles[o.getString("key")].orEmpty(),
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "legacy alarm history unreadable; skipped", e)
            emptyList()
        }
    }

    fun retire() {
        listOf(dataFile, alarmFile).filter { it.exists() }.forEach { f ->
            if (!f.renameTo(File(f.parentFile, f.name + ".migrated"))) Log.w(TAG, "could not rename ${f.name}")
        }
    }

    companion object {
        private const val TAG = "YoyoLegacy"
        const val DATA_FILE = "yoyo-data.json"
        const val ALARM_FILE = "yoyo-alarms.json"
    }
}

/** Every record of the snapshot moved to [ns]; used for migration and for restoring a backup into an account. */
fun AppData.withNamespace(ns: String): AppData = if (ns == namespace && (lists + events).all { it.namespace == ns }) this else copy(
    namespace = ns,
    lists = lists.map { it.copy(namespace = ns) },
    events = events.map { it.copy(namespace = ns) },
    specs = specs.map { it.copy(namespace = ns) },
    overrides = overrides.map { it.copy(namespace = ns) },
    semesters = semesters.map { it.copy(namespace = ns) },
    courses = courses.map { it.copy(namespace = ns) },
    tags = tags.map { it.copy(namespace = ns) },
)
