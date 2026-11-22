package com.yoyo.reminder.core.notification

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/**
 * Plays reminder sounds itself instead of relying on the notification channel.
 *
 * Why: on Android 15+ the notification "cooldown" mutes apps that alerted recently ("Muting recently noisy"),
 * and HyperOS rewrites third-party channels' sound/vibration at ranking time. A reminder app cannot depend on
 * either, so the channels are silent and the app plays the sound: alarm mode on the alarm stream (like the
 * system clock, it ignores the ringer switch but not total silence), ring mode once on the notification
 * stream and only when the phone's ringer and Do Not Disturb allow it.
 */
object ReminderSound {
    private const val TAG = "YoyoSound"

    val ALARM_ATTRS: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    val NOTIFICATION_ATTRS: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    /** Settings-provider URIs: readable without media permission even when the user's tone is a file on shared storage. */
    fun candidates(alarm: Boolean): List<Uri> = listOfNotNull(
        if (alarm) RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) else null,
        if (alarm) RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE) else null,
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
    )

    /** A prepared player for the first candidate that opens, or null when none does. */
    fun preparePlayer(context: Context, alarm: Boolean, looping: Boolean): MediaPlayer? {
        for (uri in candidates(alarm)) {
            val mp = MediaPlayer()
            try {
                mp.setAudioAttributes(if (alarm) ALARM_ATTRS else NOTIFICATION_ATTRS)
                mp.setDataSource(context, uri)
                mp.isLooping = looping
                mp.prepare()
                Log.i(TAG, "using tone $uri (alarm=$alarm)")
                return mp
            } catch (e: Exception) {
                Log.w(TAG, "cannot open $uri", e)
                mp.release()
            }
        }
        return null
    }

    data class Decision(val sound: Boolean, val vibrate: Boolean, val reason: String)

    /** Ring mode follows the phone: normal → sound + vibration, vibrate → vibration, silent or DND → nothing. */
    fun ringDecision(context: Context): Decision {
        val am = context.getSystemService(AudioManager::class.java)
        val filter = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter
        if (filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN) {
            return Decision(false, false, "do not disturb")
        }
        return when (am.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> Decision(am.getStreamVolume(AudioManager.STREAM_NOTIFICATION) > 0, true, "ringer normal")
            AudioManager.RINGER_MODE_VIBRATE -> Decision(false, true, "ringer vibrate")
            else -> Decision(false, false, "ringer silent")
        }
    }

    /**
     * Alarm mode yields to "total silence" Do Not Disturb, like the system clock. With [ignoreSilent] off
     * (R26.6, user setting) it also follows the ringer switch: silent mutes it, vibrate keeps only vibration.
     */
    fun alarmAllowed(context: Context, ignoreSilent: Boolean = true): Boolean {
        if (context.getSystemService(NotificationManager::class.java).currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE) return false
        return ignoreSilent || context.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL
    }

    /**
     * One notification sound for ring mode. Blocks up to [maxMs] so the process is not frozen mid-sound
     * (it runs on the scheduler thread while the alarm broadcast is still held open).
     */
    fun playRingOnce(context: Context, maxMs: Long = 6000) {
        val d = ringDecision(context)
        Log.i(TAG, "ring: sound=${d.sound} vibrate=${d.vibrate} (${d.reason})")
        if (d.vibrate) vibrate(context, longArrayOf(0, 250, 150, 250), repeat = false, alarm = false)
        if (!d.sound) return
        val am = context.getSystemService(AudioManager::class.java)
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(NOTIFICATION_ATTRS).build()
        am.requestAudioFocus(focus)
        val mp = preparePlayer(context, alarm = false, looping = false)
        try {
            if (mp == null) {
                beep(AudioManager.STREAM_NOTIFICATION, 600)
                return
            }
            val done = java.util.concurrent.CountDownLatch(1)
            mp.setOnCompletionListener { done.countDown() }
            mp.setOnErrorListener { _, _, _ -> done.countDown(); true }
            mp.start()
            done.await(maxMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        } finally {
            runCatching { mp?.stop() }
            mp?.release()
            am.abandonAudioFocusRequest(focus)
        }
    }

    /** Fallback when the ring service cannot start: loop the alarm tone in-process for at most [maxMs]. */
    fun playAlarmBlocking(context: Context, maxMs: Long, ignoreSilent: Boolean = true) {
        if (!alarmAllowed(context, ignoreSilent)) return
        val am = context.getSystemService(AudioManager::class.java)
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(ALARM_ATTRS).build()
        am.requestAudioFocus(focus)
        vibrate(context, longArrayOf(0, 700, 500), repeat = true, alarm = true)
        val mp = preparePlayer(context, alarm = true, looping = true)
        try {
            if (mp == null) beep(AudioManager.STREAM_ALARM, 2000) else {
                mp.start()
                Thread.sleep(maxMs)
            }
        } finally {
            runCatching { mp?.stop() }
            mp?.release()
            vibrator(context).cancel()
            am.abandonAudioFocusRequest(focus)
        }
    }

    fun beep(stream: Int, ms: Int) = runCatching {
        val tg = ToneGenerator(stream, ToneGenerator.MAX_VOLUME)
        tg.startTone(ToneGenerator.TONE_PROP_BEEP2, ms)
        Thread.sleep(ms.toLong())
        tg.release()
    }.onFailure { Log.w(TAG, "tone fallback failed", it) }

    fun vibrator(context: Context): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)

    fun vibrate(context: Context, pattern: LongArray, repeat: Boolean, alarm: Boolean) {
        val v = vibrator(context)
        if (!v.hasVibrator()) return
        val effect = VibrationEffect.createWaveform(pattern, if (repeat) 0 else -1)
        if (Build.VERSION.SDK_INT >= 33) {
            v.vibrate(effect, VibrationAttributes.createForUsage(if (alarm) VibrationAttributes.USAGE_ALARM else VibrationAttributes.USAGE_NOTIFICATION))
        } else {
            @Suppress("DEPRECATION") v.vibrate(effect, if (alarm) ALARM_ATTRS else NOTIFICATION_ATTRS)
        }
    }

    /** Volumes shown in settings so "no sound" can be told apart from "volume at zero". */
    data class Volumes(val alarm: Int, val alarmMax: Int, val notification: Int, val notificationMax: Int, val ringerMode: Int)

    fun volumes(context: Context): Volumes {
        val am = context.getSystemService(AudioManager::class.java)
        return Volumes(
            am.getStreamVolume(AudioManager.STREAM_ALARM), am.getStreamMaxVolume(AudioManager.STREAM_ALARM),
            am.getStreamVolume(AudioManager.STREAM_NOTIFICATION), am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION), am.ringerMode,
        )
    }
}
