package com.yoyo.reminder.core.data.diag

import android.util.Log
import com.yoyo.reminder.core.data.db.DiagLogEntity
import com.yoyo.reminder.core.data.db.YoyoDatabase
import com.yoyo.reminder.core.domain.compliance.DiagnosticsExporter
import com.yoyo.reminder.core.domain.compliance.LogLine
import com.yoyo.reminder.core.model.time.TimeProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

/**
 * Diagnostic log per namespace, 7 days (R39). Messages are redacted on write and again on export by the domain's
 * DiagnosticsExporter, so titles, phone numbers and tokens never reach a shared package.
 */
class ActivityLog(
    private val db: YoyoDatabase,
    private val time: TimeProvider,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    fun log(namespace: String, message: String) {
        val at = time.now()
        Log.d(TAG, message)
        scope.launch(io) {
            runCatching {
                db.diag().insert(DiagLogEntity(namespace = namespace, at = at.toEpochMilli(), message = DiagnosticsExporter.redact(message)))
                db.diag().purge(at.minus(RETENTION).toEpochMilli())
            }.onFailure { Log.w(TAG, "diag log write failed", it) }
        }
    }

    suspend fun recent(namespace: String, now: Instant = time.now()): List<LogLine> = withContext(io) {
        val from = now.minus(RETENTION)
        val logged =
            db.diag().since(namespace, from.toEpochMilli()).map {
                LogLine(Instant.ofEpochMilli(it.at), it.namespace, it.message)
            }
        // Crash and ANR records (CrashRecorder) are device-wide; they are listed with the current namespace's lines.
        val failures = CrashRecorder.recent(from).map { (at, text) -> LogLine(at, namespace, text) }
        (logged + failures).sortedBy { it.at }
    }

    companion object {
        private const val TAG = "YoyoLog"
        val RETENTION: Duration = Duration.ofDays(7)
    }
}
