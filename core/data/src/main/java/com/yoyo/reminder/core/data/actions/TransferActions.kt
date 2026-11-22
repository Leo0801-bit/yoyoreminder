package com.yoyo.reminder.core.data.actions

import com.yoyo.reminder.core.data.backup.AppDataCodec
import com.yoyo.reminder.core.data.db.ImportLedgerEntity
import com.yoyo.reminder.core.data.db.YoyoDatabase
import com.yoyo.reminder.core.data.diag.ActivityLog
import com.yoyo.reminder.core.data.legacy.withNamespace
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.backup.BackupCodec
import com.yoyo.reminder.core.domain.backup.BackupContent
import com.yoyo.reminder.core.domain.backup.BackupRecord
import com.yoyo.reminder.core.domain.backup.BackupStore
import com.yoyo.reminder.core.domain.backup.BackupSummary
import com.yoyo.reminder.core.domain.backup.RestoreMode
import com.yoyo.reminder.core.domain.backup.RestoreResult
import com.yoyo.reminder.core.domain.backup.RestoreService
import com.yoyo.reminder.core.domain.importing.CourseCsvImporter
import com.yoyo.reminder.core.domain.importing.CsvImportResult
import com.yoyo.reminder.core.domain.importing.IcsExportResult
import com.yoyo.reminder.core.domain.importing.IcsExporter
import com.yoyo.reminder.core.domain.importing.IcsImportResult
import com.yoyo.reminder.core.domain.importing.IcsImporter
import com.yoyo.reminder.core.domain.importing.ImportedCourseRow
import com.yoyo.reminder.core.domain.importing.TextDecoder
import com.yoyo.reminder.core.domain.timetable.CourseScheduler
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.SourceType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.UUID

/** What the import preview shows (page 13) and what the result page reports (page 14). */
sealed interface ImportPreview {
    val fileName: String

    data class Csv(override val fileName: String, val result: CsvImportResult, val conflicts: List<Pair<ImportedCourseRow, String>>) : ImportPreview
    data class Ics(override val fileName: String, val result: IcsImportResult) : ImportPreview
}

/** Success / skipped (already imported) / failed counts and row-level reasons (page 14). */
data class ImportOutcome(val added: Int, val skipped: Int, val failed: Int, val reasons: List<String>, val committed: Boolean)

/**
 * CSV / ICS import (R28): parse → preview with conflicts and row errors → confirm → one transaction that also
 * writes the idempotency ledger (R27.2, R27.3, R28.3). The current preview survives navigation and process death
 * through [pending] and the import-preview draft.
 */
class ImportActions(private val repo: Repository, private val db: YoyoDatabase, private val log: ActivityLog, private val io: CoroutineDispatcher) {
    private val _pending = MutableStateFlow<ImportPreview?>(null)
    val pending: StateFlow<ImportPreview?> = _pending.asStateFlow()
    private val _outcome = MutableStateFlow<ImportOutcome?>(null)
    val outcome: StateFlow<ImportOutcome?> = _outcome.asStateFlow()

    fun isIcs(name: String, bytes: ByteArray): Boolean =
        name.endsWith(".ics", ignoreCase = true) || TextDecoder.decode(bytes.copyOf(minOf(bytes.size, PEEK_BYTES))).text.trimStart().startsWith("BEGIN:VCALENDAR")

    /** Parses a picked file into a preview; [totalWeeks] comes from the current semester. */
    fun preview(name: String, bytes: ByteArray): ImportPreview {
        val d = repo.data.value
        val p = if (isIcs(name, bytes)) {
            ImportPreview.Ics(name, IcsImporter.import(TextDecoder.decode(bytes).text))
        } else {
            val weeks = d?.semester?.totalWeeks ?: CourseActions.DEFAULT_WEEKS
            val result = CourseCsvImporter.import(bytes, weeks)
            ImportPreview.Csv(name, result, csvConflicts(result.rows))
        }
        _pending.value = p
        _outcome.value = null
        return p
    }

    fun clear() {
        _pending.value = null
    }

    /** Rows that clash with existing slots or with each other (R28.4); they are shown and need confirmation. */
    private fun csvConflicts(rows: List<ImportedCourseRow>): List<Pair<ImportedCourseRow, String>> {
        val d = repo.data.value ?: return emptyList()
        val weeks = d.semester?.totalWeeks ?: CourseActions.DEFAULT_WEEKS
        val existing = d.semesterSlots
        val names = d.courses.associate { it.id to it.name }
        return rows.mapNotNull { row ->
            val probe = CourseSlot("row${row.line}", "row", row.weekday, row.startSection, row.endSection, row.weekPattern)
            val clash = CourseScheduler.conflicts(existing + probe, weeks).firstOrNull { (a, b) -> a.id == probe.id || b.id == probe.id }
            clash?.let { (a, b) -> row to (names[(if (a.id == probe.id) b else a).courseId] ?: "") }
        }
    }

    suspend fun commitCsv(p: ImportPreview.Csv, colors: List<Int>): ImportOutcome = withContext(io) {
        val d = repo.await()
        val semester = d.semester ?: return@withContext ImportOutcome(0, 0, p.result.errors.size, listOf(NO_SEMESTER), false).also { _outcome.value = it }
        val ledger = db.importLedger().all(d.namespace).map { "${it.sourceType}|${it.sourceId}|${it.ruleHash}" }.toSet()
        val fresh = p.result.rows.distinctBy { it.sourceId to it.ruleHash }.filter { "$CSV|${it.sourceId}|${it.ruleHash}" !in ledger }
        val skipped = p.result.rows.size - fresh.size
        val now = repo.time.now()
        val ok = repo.updateAndCommit({ cur ->
            var courses = cur.courses
            val slots = cur.slots.toMutableList()
            for ((i, row) in fresh.withIndex()) {
                val course = courses.firstOrNull { !it.deleted && it.semesterId == semester.id && it.name == row.name }
                    ?: Course("course-${UUID.randomUUID()}", cur.namespace, semester.id, row.name, row.teacher, row.location, colors[(courses.size + i) % colors.size], createdAt = now, updatedAt = now)
                        .also { courses = courses + it }
                slots += CourseSlot("slot-${UUID.randomUUID()}", course.id, row.weekday, row.startSection, row.endSection, row.weekPattern, row.location.takeIf { it.isNotBlank() && it != course.location })
            }
            cur.copy(courses = courses, slots = slots)
        }) {
            db.importLedger().insert(fresh.map { ImportLedgerEntity(d.namespace, CSV, it.sourceId, it.ruleHash, now.toEpochMilli()) })
        }
        val reasons = p.result.errors.map { "${it.line}: ${it.reason}" }
        log.log(d.namespace, "csv import added=${fresh.size} skipped=$skipped failed=${p.result.errors.size} ok=$ok")
        ImportOutcome(if (ok) fresh.size else 0, skipped, p.result.errors.size, reasons, ok).also { _outcome.value = it; if (ok) _pending.value = null }
    }

    suspend fun commitIcs(p: ImportPreview.Ics, listId: String): ImportOutcome = withContext(io) {
        val d = repo.await()
        val ledger = db.importLedger().all(d.namespace).map { "${it.sourceType}|${it.sourceId}|${it.ruleHash}" }.toSet()
        fun hash(e: com.yoyo.reminder.core.domain.importing.IcsEvent) = sha("${e.startLocal}|${e.rrule}|${e.summary}")
        val fresh = p.result.events.filter { "$ICS|${it.uid}|${hash(it)}" !in ledger }
        val now = repo.time.now()
        val ok = repo.updateAndCommit({ cur ->
            val events = fresh.map { ev ->
                Event(
                    "event-${UUID.randomUUID()}", cur.namespace, ev.summary.ifBlank { UNTITLED }.take(TITLE_MAX),
                    note = listOf(ev.location, ev.description).filter { it.isNotBlank() }.joinToString(" · ").take(NOTE_MAX),
                    startLocal = ev.startLocal, endLocal = ev.endLocal, allDay = ev.allDay, tzId = ev.zone?.id,
                    ruleKind = if (ev.rrule != null) RuleKind.RRULE else RuleKind.NONE, rrule = ev.rrule, exDatesLocal = ev.exDatesLocal,
                    listId = listId, createdAt = now, updatedAt = now,
                )
            }
            val specs = events.map {
                ReminderSpec("spec-${UUID.randomUUID()}", cur.namespace, SourceType.EVENT, it.id, offsetMinutes = if (it.allDay) 0 else DEFAULT_ICS_LEAD, alertMode = AlertMode.RING, createdAt = now, updatedAt = now)
            }
            cur.copy(events = cur.events + events, specs = cur.specs + specs)
        }) {
            db.importLedger().insert(fresh.map { ImportLedgerEntity(d.namespace, ICS, it.uid, hash(it), now.toEpochMilli()) })
        }
        val reasons = p.result.errors.map { "${it.line}: ${it.reason}" } + p.result.ignored.map { (k, v) -> "$k ×$v" }
        log.log(d.namespace, "ics import added=${fresh.size} skipped=${p.result.events.size - fresh.size} failed=${p.result.errors.size} ok=$ok")
        ImportOutcome(if (ok) fresh.size else 0, p.result.events.size - fresh.size, p.result.errors.size, reasons, ok).also { _outcome.value = it; if (ok) _pending.value = null }
    }

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(HASH_CHARS)

    companion object {
        const val CSV = "csv"
        const val ICS = "ics"
        const val NO_SEMESTER = "no-semester"
        private const val UNTITLED = "（无标题）"
        private const val TITLE_MAX = 200
        private const val NOTE_MAX = 5000
        private const val DEFAULT_ICS_LEAD = 15L
        private const val PEEK_BYTES = 64
        private const val HASH_CHARS = 32
    }
}

/**
 * Full backup and restore (R45) and ICS export (R27.5). Only user data; tokens, logs, delivery history and
 * reminder instances are never exported (D15). Restore touches only the current namespace.
 */
class BackupActions(private val repo: Repository, private val log: ActivityLog) {
    fun export(password: CharArray): ByteArray {
        val d = repo.data.value ?: error("data not loaded")
        val content = BackupContent(d.namespace, AppDataCodec.SCHEMA_VERSION, AppDataCodec.toTables(d))
        log.log(d.namespace, "backup export")
        return BackupCodec.export(content, password, repo.time.now())
    }

    fun summary(bytes: ByteArray): BackupSummary = BackupCodec.summary(bytes)

    /** Decrypts, verifies and restores; a failed write rolls back (the store snapshot below plus the transaction). */
    suspend fun restore(bytes: ByteArray, password: CharArray, mode: RestoreMode): RestoreResult {
        val content = BackupCodec.import(bytes, password, AppDataCodec.SCHEMA_VERSION)
        val ns = repo.await().namespace
        var committed = true
        val store = object : BackupStore {
            override fun read(namespace: String): Map<String, List<BackupRecord>> = AppDataCodec.toTables(repo.data.value ?: error("not loaded"))
            override fun write(namespace: String, tables: Map<String, List<BackupRecord>>) {
                val next = AppDataCodec.fromTables(tables, repo.data.value ?: error("not loaded")).withNamespace(ns)
                committed = kotlinx.coroutines.runBlocking { repo.updateAndCommit({ next }) }
                if (!committed) error("restore write failed")
            }
        }
        val result = RestoreService(store).restore(content, ns, mode, replaceConfirmed = mode == RestoreMode.REPLACE)
        log.log(ns, "backup restore mode=$mode added=${result.added} conflicts=${result.conflictsKeptBoth}")
        return result
    }

    fun exportIcs(): IcsExportResult {
        val d = repo.data.value ?: error("data not loaded")
        return IcsExporter.export(d.activeEvents, d.specs, repo.time.now())
    }
}
