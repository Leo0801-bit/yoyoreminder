package com.yoyo.reminder.core.notification

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.content.IntentCompat

/**
 * Rings alarm-mode (and escalated) reminders until the user handles them (PRD 3.6, R3.2, T3, T14).
 *
 * The reminder's own notification is the foreground notification, so the user sees one entry. Several alarms may
 * ring at once; the sound stops when the last one is handled or after [RING_TIMEOUT_MS]. Audio focus is requested
 * before ringing and ringing pauses while another app (an incoming call) holds focus (R26.4). Deliberately not a
 * Hilt entry point: it also runs before the first unlock (direct boot), when injected singletons are unavailable.
 */
class AlarmRingService : Service() {
    private val ringing = LinkedHashMap<String, Pair<Int, Notification>>()
    private var foregroundKey: String? = null
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var ignoreSilent = true
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable {
        Log.i(TAG, "ring timeout, stopping sound (notifications stay)")
        stopSound()
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> player?.takeIf { it.isPlaying }?.pause()
            AudioManager.AUDIOFOCUS_GAIN -> if (ringing.isNotEmpty()) player?.takeIf { !it.isPlaying }?.start()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val key = intent.getStringExtra(EXTRA_KEY) ?: return START_NOT_STICKY
                val id = intent.getIntExtra(EXTRA_ID, 0)
                val n = IntentCompat.getParcelableExtra(intent, EXTRA_NOTIFICATION, Notification::class.java) ?: return START_NOT_STICKY
                ignoreSilent = intent.getBooleanExtra(EXTRA_IGNORE_SILENT, true)
                ringing[key] = id to n
                if (foregroundKey == null) {
                    startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                    foregroundKey = key
                } else {
                    getSystemService(NotificationManager::class.java).notify(id, n)
                }
                startSound()
            }
            ACTION_STOP -> {
                val key = intent.getStringExtra(EXTRA_KEY)
                if (key == null) ringing.clear() else ringing.remove(key)
                if (ringing.isEmpty()) {
                    shutdown()
                } else if (key == foregroundKey) {
                    val (nextKey, value) = ringing.entries.first().toPair()
                    startForeground(value.first, value.second, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                    foregroundKey = nextKey
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startSound() {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, RING_TIMEOUT_MS)
        if (player != null) return
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "yoyo:alarm-ring").apply { acquire(RING_TIMEOUT_MS + WAKE_MARGIN_MS) }
        }
        val am = getSystemService(AudioManager::class.java)
        if (!ReminderSound.alarmAllowed(this, ignoreSilent)) {
            Log.i(TAG, "silenced by Do Not Disturb or the ringer switch; vibration only")
            if (am.ringerMode != AudioManager.RINGER_MODE_SILENT) ReminderSound.vibrate(this, VIBRATION, repeat = true, alarm = true)
            return
        }
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(ReminderSound.ALARM_ATTRS)
            .setOnAudioFocusChangeListener(focusListener, handler).build().also { am.requestAudioFocus(it) }
        player = ReminderSound.preparePlayer(this, alarm = true, looping = true)?.also { it.start() }
        if (player == null) {
            Log.w(TAG, "no playable alarm tone, falling back to beeps")
            Thread { repeat(FALLBACK_BEEPS) { if (ringing.isNotEmpty()) ReminderSound.beep(AudioManager.STREAM_ALARM, FALLBACK_BEEP_MS) } }.start()
        }
        ReminderSound.vibrate(this, VIBRATION, repeat = true, alarm = true)
        Log.i(TAG, "ringing (alarm volume ${am.getStreamVolume(AudioManager.STREAM_ALARM)}/${am.getStreamMaxVolume(AudioManager.STREAM_ALARM)})")
    }

    private fun stopSound() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        ReminderSound.vibrator(this).cancel()
        focus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focus = null
    }

    private fun shutdown() {
        handler.removeCallbacks(timeout)
        stopSound()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        foregroundKey = null
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeout)
        stopSound()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "YoyoRing"
        const val RING_TIMEOUT_MS = 10 * 60 * 1000L
        private const val WAKE_MARGIN_MS = 5_000L
        private const val FALLBACK_BEEPS = 10
        private const val FALLBACK_BEEP_MS = 800
        private val VIBRATION = longArrayOf(0, 700, 500)
        private const val ACTION_START = "com.yoyo.reminder.RING_START"
        private const val ACTION_STOP = "com.yoyo.reminder.RING_STOP"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_ID = "id"
        private const val EXTRA_NOTIFICATION = "notification"
        private const val EXTRA_IGNORE_SILENT = "ignore_silent"

        /** False when the system refused the background start; the caller then falls back to in-process ringing. */
        fun start(context: Context, key: String, id: Int, notification: Notification, ignoreSilent: Boolean): Boolean = try {
            context.startForegroundService(
                Intent(context, AlarmRingService::class.java).setAction(ACTION_START)
                    .putExtra(EXTRA_KEY, key).putExtra(EXTRA_ID, id).putExtra(EXTRA_NOTIFICATION, notification).putExtra(EXTRA_IGNORE_SILENT, ignoreSilent),
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "foreground service start refused", e)
            false
        }

        fun stop(context: Context, key: String?) {
            runCatching {
                context.startService(Intent(context, AlarmRingService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_KEY, key))
            }.onFailure { Log.w(TAG, "stop request failed (service not running)", it) }
        }
    }
}
