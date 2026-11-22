package com.yoyo.reminder.core.notification

import android.content.Context
import android.util.Log
import com.yoyo.reminder.core.model.AlertMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Content-free copy of the registered alarms in device-protected storage (PRD R23.3: LOCKED_BOOT_COMPLETED).
 * After a reboot and before the first unlock the real database is unreadable, so only these slots can be
 * re-registered; when they fire, a generic "你有一条提醒" is shown (and alarm mode still rings). No titles,
 * notes or ids of user data are written here.
 */
class DirectBootMirror(context: Context) {
    private val file = File(context.createDeviceProtectedStorageContext().filesDir, FILE)

    data class Slot(val code: Int, val triggerAtMillis: Long, val tier: String, val alarm: Boolean, val channel: String, val ignoreSilent: Boolean)

    fun write(slots: List<Slot>) = runCatching {
        val arr = JSONArray(slots.map {
            JSONObject().put("code", it.code).put("at", it.triggerAtMillis).put("tier", it.tier).put("alarm", it.alarm).put("channel", it.channel).put("loud", it.ignoreSilent)
        })
        file.writeText(arr.toString())
    }.onFailure { Log.w(TAG, "mirror write failed", it) }

    fun read(): List<Slot> = runCatching {
        if (!file.exists()) return emptyList()
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            Slot(it.getInt("code"), it.getLong("at"), it.getString("tier"), it.getBoolean("alarm"), it.getString("channel"), it.optBoolean("loud", true))
        }
    }.getOrElse {
        Log.w(TAG, "mirror unreadable", it)
        emptyList()
    }

    fun slot(code: Int): Slot? = read().firstOrNull { it.code == code }

    companion object {
        private const val TAG = "YoyoDirectBoot"
        private const val FILE = "alarm-mirror.json"
        fun isAlarm(mode: AlertMode) = mode == AlertMode.ALARM
    }
}
