package com.yoyo.reminder.core.data.diag

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import com.yoyo.reminder.core.domain.compliance.DiagnosticsExporter
import java.io.File
import java.time.Instant

/**
 * Local crash and ANR monitoring (PRD R39). The privacy policy rules out third-party analytics SDKs and any upload,
 * so failures are recorded on the device only and reach a developer through the feedback page's diagnostics package,
 * which the user reviews and shares by hand (ActivityLog.recent merges these records into it).
 *
 * - Uncaught exceptions: the exception chain and the top stack frames are appended synchronously before the process
 *   dies, then the previous handler runs (the system crash dialog and logcat are unchanged).
 * - Since Android 11 the system's own record of how earlier processes ended is read on the next start: ANRs, native
 *   crashes, kills for low memory and so on, i.e. everything an in-process handler cannot see.
 *
 * Records are redacted like every diagnostic line, kept in device-protected storage (writable before the first unlock
 * after a reboot) and capped at [MAX_BYTES].
 */
object CrashRecorder {
    private const val TAG = "YoyoCrash"
    private const val DIR = "diag"
    private const val LOG = "crashes.log"
    private const val SEEN = "exit-seen"
    private const val MAX_BYTES = 64 * 1024
    private const val MAX_FRAMES = 12
    private const val MAX_CAUSES = 4
    private const val MAX_EXITS = 16
    private const val MESSAGE_LIMIT = 300
    private const val SEP = '\t'
    private const val LINE_BREAK = " ⏎ "

    // REASON_CRASH (an uncaught Java/Kotlin exception) is left out: the handler already recorded it in full.
    private val REPORTED =
        setOf(
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_LOW_MEMORY,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        )

    @Volatile private var dir: File? = null

    /** Call first thing in Application.onCreate. */
    fun install(context: Context) {
        val storage = context.createDeviceProtectedStorageContext()
        dir = File(storage.filesDir, DIR).apply { mkdirs() }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { append(Instant.now(), "crash", describe(thread.name, error)) }
            previous?.uncaughtException(thread, error)
        }
        runCatching { recordExitReasons(context) }.onFailure { Log.w(TAG, "exit reasons unavailable", it) }
    }

    /** Recorded failures at or after [since], oldest first, as (time, message). */
    fun recent(since: Instant): List<Pair<Instant, String>> {
        val f = dir?.let { File(it, LOG) }?.takeIf { it.isFile } ?: return emptyList()
        return runCatching { f.readLines().mapNotNull { parse(it, since) } }.getOrDefault(emptyList())
    }

    private fun parse(
        line: String,
        since: Instant,
    ): Pair<Instant, String>? {
        val at = line.substringBefore(SEP).toLongOrNull()?.let(Instant::ofEpochMilli)
        return if (at == null || at.isBefore(since)) null else at to line.substringAfter(SEP).replace(LINE_BREAK, "\n")
    }

    internal fun describe(
        threadName: String,
        error: Throwable,
    ): String {
        val out = StringBuilder("thread=").append(threadName)
        var cause: Throwable? = error
        var depth = 0
        while (cause != null && depth < MAX_CAUSES) {
            out.append(if (depth == 0) "\n" else "\nCaused by: ").append(cause.javaClass.name)
            cause.message?.let { out.append(": ").append(it.take(MESSAGE_LIMIT)) }
            cause.stackTrace.take(MAX_FRAMES).forEach { out.append("\n  at ").append(it) }
            cause = cause.cause.takeIf { it !== cause }
            depth++
        }
        return out.toString()
    }

    private fun recordExitReasons(context: Context) {
        val d = dir
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || d == null) return
        val seenFile = File(d, SEEN)
        val seen = seenFile.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0L
        val am = context.getSystemService(ActivityManager::class.java)
        val history = am.getHistoricalProcessExitReasons(context.packageName, 0, MAX_EXITS)
        val exits = history.filter { it.timestamp > seen && it.reason in REPORTED }.sortedBy { it.timestamp }
        for (e in exits) {
            val description = e.description?.let { " description=${it.take(MESSAGE_LIMIT)}" }.orEmpty()
            val text = "exit=${reasonName(e.reason)} importance=${e.importance} pss=${e.pss}KB rss=${e.rss}KB$description"
            append(Instant.ofEpochMilli(e.timestamp), "exit", text)
        }
        val newest = history.maxOfOrNull { it.timestamp } ?: seen
        if (newest > seen) seenFile.writeText(newest.toString())
    }

    @Synchronized
    private fun append(
        at: Instant,
        kind: String,
        text: String,
    ) {
        val d = dir ?: return
        val f = File(d, LOG)
        val line = "${at.toEpochMilli()}$SEP$kind: ${DiagnosticsExporter.redact(text).replace("\n", LINE_BREAK)}\n"
        if (f.isFile && f.length() + line.length > MAX_BYTES) {
            // Keep the newer half so a crash loop cannot fill the disk.
            val all = f.readText()
            f.writeText(all.substring(all.length / 2).substringAfter('\n'))
        }
        f.appendText(line)
        Log.w(TAG, text)
    }

    private fun reasonName(reason: Int): String =
        when (reason) {
            ApplicationExitInfo.REASON_ANR -> "ANR"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
            else -> reason.toString()
        }
}
