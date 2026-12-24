package com.yoyo.reminder.core.data.actions

import com.yoyo.reminder.core.data.ai.ImportConfigStore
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
import com.yoyo.reminder.core.domain.importing.edu.AiCourseJson
import com.yoyo.reminder.core.domain.importing.edu.EduImport
import com.yoyo.reminder.core.domain.importing.edu.EduParsers
import com.yoyo.reminder.core.domain.importing.edu.EduSystem
import com.yoyo.reminder.core.domain.timetable.CourseScheduler
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.Course
import com.yoyo.reminder.core.model.CourseSlot
import com.yoyo.reminder.core.model.Section
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.domain.importing.CourseRows
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.SourceType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalTime
import java.util.UUID

/** What the import preview shows (page 13) and what the result page reports (page 14). */
sealed interface ImportPreview {
    val fileName: String

    /** Course rows from a CSV file, a 教务 system ([sourceType] edu) or AI recognition ([sourceType] ai). */
    data class Csv(
        override val fileName: String,
        val result: CsvImportResult,
        val conflicts: List<Pair<ImportedCourseRow, String>>,
        val sourceType: String = ImportActions.CSV,
        /** Clashes among the imported rows only: what is left when the import replaces the semester's courses. */
        val ownConflicts: List<Pair<ImportedCourseRow, String>> = emptyList(),
        /** Courses of the current semester now; the preview offers to replace them. */
        val existingCourses: Int = 0,
        /** Custom clock-time section blocks synthesized from time-based (period-free) AI timetable extraction. */
        val customSections: List<Pair<LocalTime, LocalTime>>? = null,
    ) : ImportPreview
    data class Ics(override val fileName: String, val result: IcsImportResult) : ImportPreview
}

/** Success / skipped (already imported) / failed counts and row-level reasons (page 14). */
data class ImportOutcome(val added: Int, val skipped: Int, val failed: Int, val reasons: List<String>, val committed: Boolean, val courses: Boolean = false)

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
        val weeksNow = d?.semester?.totalWeeks ?: CourseActions.DEFAULT_WEEKS
        val p = if (name.endsWith(EDU_SUFFIX) || name.endsWith(AI_SUFFIX)) {
            courseSource(name, String(bytes, Charsets.UTF_8), weeksNow)
        } else if (isIcs(name, bytes)) {
            ImportPreview.Ics(name, IcsImporter.import(TextDecoder.decode(bytes).text))
        } else {
            val weeks = d?.semester?.totalWeeks ?: CourseActions.DEFAULT_WEEKS
            val result = CourseCsvImporter.import(bytes, weeks)
            csvPreview(name, result, CSV)
        }
        _pending.value = p
        _outcome.value = null
        return p
    }

    fun clear() {
        _pending.value = null
    }

    /**
     * A staged 教务 capture ("<system>.edu", the payload the WebView read) or AI answer ("<label>.ai"). Both end up as
     * course rows, so preview, conflicts, ledger and commit are the CSV path (R28).
     */
    private fun courseSource(
        name: String,
        text: String,
        totalWeeks: Int,
    ): ImportPreview.Csv {
        val stem = name.substringBeforeLast('.')
        val (parsed, label, type) =
            if (name.endsWith(EDU_SUFFIX)) {
                val chosen = EduSystem.of(stem) ?: EduSystem.AUTO
                val system = if (chosen == EduSystem.AUTO) EduParsers.detect(text) ?: EduSystem.AUTO else chosen
                Triple(EduParsers.parse(system, text), system.label, EDU)
            } else {
                Triple(AiCourseJson.parse(text), stem, AI)
            }
        val existingPairs = repo.data.value?.semesterSections?.map { it.startLocal to it.endLocal }.orEmpty()
        val (resolved, customSections) = EduImport.resolveTimeCourses(parsed, existingPairs)
        val result = EduImport.toResult(resolved, totalWeeks, label)
        return csvPreview(label, result, type, customSections)
    }

    private fun csvPreview(
        name: String,
        result: CsvImportResult,
        type: String,
        customSections: List<Pair<LocalTime, LocalTime>>? = null,
    ): ImportPreview.Csv =
        ImportPreview.Csv(
            name, result, csvConflicts(result.rows, true), type,
            csvConflicts(result.rows, false), repo.data.value?.semesterCourses?.size ?: 0, customSections,
        )

    /** Rows that clash with existing slots or with each other (R28.4); they are shown and need confirmation. */
    private fun csvConflicts(rows: List<ImportedCourseRow>, withExisting: Boolean): List<Pair<ImportedCourseRow, String>> {
        val d = repo.data.value ?: return emptyList()
        val weeks = d.semester?.totalWeeks ?: CourseActions.DEFAULT_WEEKS
        val names = d.courses.associate { it.id to it.name } + rows.associate { "row${it.line}" to it.name }
        // Repeated rows are one course (they are written once), so they do not clash with themselves.
        val unique = rows.distinctBy { it.sourceId to it.ruleHash }
        val probes = unique.map { CourseSlot("row${it.line}", "row${it.line}", it.weekday, it.startSection, it.endSection, it.weekPattern) }
        val pairs = CourseScheduler.conflicts((if (withExisting) d.semesterSlots else emptyList()) + probes, weeks)
        return unique.mapNotNull { row ->
            val id = "row${row.line}"
            pairs.firstOrNull { (a, b) -> a.id == id || b.id == id }?.let { (a, b) -> row to (names[(if (a.id == id) b else a).courseId] ?: "") }
        }
    }

    /**
     * Writes the previewed course rows. [replace] first removes every course of the current semester, so importing the
     * timetable again replaces the earlier import instead of stacking a second copy on it. Without it, a row is skipped
     * only when the same course is still in the timetable (name, weekday, sections and weeks): the ledger alone would
     * also skip courses the user has since deleted. Sections the rows need beyond the semester's are added.
     */
    suspend fun commitCsv(p: ImportPreview.Csv, colors: List<Int>, replace: Boolean = false): ImportOutcome = withContext(io) {
        val d = repo.await()
        val semester = d.semester ?: return@withContext ImportOutcome(0, 0, p.result.errors.size, listOf(NO_SEMESTER), false).also { _outcome.value = it }
        val names = d.semesterCourses.associate { it.id to it.name.lowercase() }
        val present = if (replace) emptySet() else d.semesterSlots.map { slotKey(names[it.courseId].orEmpty(), it.weekday, it.startSection, it.endSection, it.weekPattern) }.toSet()
        val fresh = p.result.rows.distinctBy { it.sourceId to it.ruleHash }
            .filter { slotKey(it.name.lowercase(), it.weekday, it.startSection, it.endSection, it.weekPattern) !in present }
        val skipped = p.result.rows.size - fresh.size
        val removed = if (replace) d.semesterCourses.size else 0
        val now = repo.time.now()
        val ok = repo.updateAndCommit({ cur0 ->
            val cur = if (replace) withoutSemesterCourses(cur0, semester.id, now) else cur0
            var courses = cur.courses
            val slots = cur.slots.toMutableList()
            for ((i, row) in fresh.withIndex()) {
                val course = courses.firstOrNull { !it.deleted && it.semesterId == semester.id && it.name == row.name }
                    ?: Course("course-${UUID.randomUUID()}", cur.namespace, semester.id, row.name, row.teacher, row.location, colors[(courses.size + i) % colors.size], createdAt = now, updatedAt = now)
                        .also { courses = courses + it }
                slots += CourseSlot("slot-${UUID.randomUUID()}", course.id, row.weekday, row.startSection, row.endSection, row.weekPattern, row.location.takeIf { it.isNotBlank() && it != course.location })
            }
            val nextSections = applyImportedSections(cur.sections, semester.id, p.customSections, replace, fresh.maxOfOrNull { it.endSection } ?: 0)
            cur.copy(courses = courses, slots = slots, sections = nextSections)
        }) {
            db.importLedger().insert(fresh.map { ImportLedgerEntity(d.namespace, CSV, it.sourceId, it.ruleHash, now.toEpochMilli()) })
        }
        val reasons = listOfNotNull(if (removed > 0) "已替换本学期原有的 $removed 门课程" else null) + p.result.errors.map { "${it.line}: ${it.reason}" }
        log.log(d.namespace, "${p.sourceType} import added=${fresh.size} skipped=$skipped removed=$removed failed=${p.result.errors.size} ok=$ok")
        ImportOutcome(if (ok) fresh.size else 0, skipped, p.result.errors.size, reasons, ok, courses = true).also { _outcome.value = it; if (ok) _pending.value = null }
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

    private fun slotKey(name: String, weekday: java.time.DayOfWeek, start: Int, end: Int, weeks: String) = "$name|$weekday|$start|$end|${weeks.replace(" ", "")}"

    /**
     * Fetches a remote `.ics` or `webcal://` calendar feed (Canvas, Google Calendar, Apple Calendar, Moodle, etc.)
     * and commits new or rescheduled items idempotently into [listId].
     */
    suspend fun syncIcsUrl(rawUrl: String, listId: String): ImportOutcome = withContext(io) {
        val normalized = normalizeIcsUrl(rawUrl)
        if (!normalized.startsWith("https://", ignoreCase = true) && !normalized.startsWith("http://", ignoreCase = true)) {
            return@withContext ImportOutcome(0, 0, 1, listOf("Invalid URL: must start with https:// or webcal://"), false)
        }
        val bytes = try {
            fetchCalendarBytes(normalized)
        } catch (e: IOException) {
            return@withContext ImportOutcome(0, 0, 1, listOf(e.message ?: e.javaClass.simpleName), false)
        }
        val parsed = IcsImporter.import(TextDecoder.decode(bytes).text)
        if (parsed.events.isEmpty() && parsed.errors.isNotEmpty()) {
            return@withContext ImportOutcome(0, 0, parsed.errors.size, parsed.errors.map { "${it.line}: ${it.reason}" }, false)
        }
        commitIcs(ImportPreview.Ics(normalized, parsed), listId)
    }

    /** Syncs all configured `.ics` subscriptions in the background; returns total newly imported items. */
    suspend fun syncAllSubscriptions(store: ImportConfigStore): Int = withContext(io) {
        val subs = store.readSubscriptions()
        if (subs.isEmpty()) return@withContext 0
        var totalAdded = 0
        for (sub in subs) {
            val res = runCatching { syncIcsUrl(sub.url, sub.listId) }.getOrNull() ?: continue
            if (res.committed) {
                totalAdded += res.added
                store.updateSubscriptionSync(sub.id, repo.time.now().toEpochMilli(), res.added)
            }
        }
        totalAdded
    }

    private fun fetchCalendarBytes(initialUrl: String): ByteArray {
        var current = initialUrl
        repeat(MAX_REDIRECTS) {
            val conn = URL(current).openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.requestMethod = "GET"
                conn.connectTimeout = SUB_CONNECT_TIMEOUT_MS
                conn.readTimeout = SUB_READ_TIMEOUT_MS
                conn.setRequestProperty("Accept", "text/calendar, text/plain, */*")
                conn.setRequestProperty("User-Agent", "YoyoReminder/1.0")
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (loc.isEmpty()) throw IOException("HTTP $code redirect without Location")
                    current = normalizeIcsUrl(URL(URL(current), loc).toString())
                    return@repeat
                }
                if (code !in 200..299) throw IOException("HTTP $code")
                return conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_ICS_BYTES) throw IOException("ICS feed exceeds 4 MB limit")
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    private fun applyImportedSections(
        sections: List<Section>,
        semesterId: String,
        custom: List<Pair<LocalTime, LocalTime>>?,
        replace: Boolean,
        needed: Int,
    ): List<Section> {
        if (custom != null && custom.isNotEmpty()) {
            val own = sections.filter { it.semesterId == semesterId }
            if (replace || own.isEmpty()) {
                val others = sections.filterNot { it.semesterId == semesterId }
                val fresh = custom.take(CourseRows.MAX_SECTION).mapIndexed { i, (s, e) -> Section("sec-${UUID.randomUUID()}", semesterId, i + 1, s, e) }
                return others + fresh
            }
            if (own.size < custom.size) {
                val sortedOwn = own.sortedBy { it.index }
                val extra = custom.drop(sortedOwn.size).take(CourseRows.MAX_SECTION - sortedOwn.size).mapIndexed { idx, (s, e) ->
                    Section("sec-${UUID.randomUUID()}", semesterId, sortedOwn.size + idx + 1, s, e)
                }
                return sections + extra
            }
        }
        return withSectionsUpTo(sections, semesterId, needed)
    }
    /** Marks every course of [semesterId] deleted and drops their slots and one-off changes (导入时替换本学期课程). */
    private fun withoutSemesterCourses(d: AppData, semesterId: String, now: java.time.Instant): AppData {
        val ids = d.courses.filter { !it.deleted && it.semesterId == semesterId }.map { it.id }.toSet()
        if (ids.isEmpty()) return d
        return d.copy(
            courses = d.courses.map { if (it.id in ids) it.copy(deleted = true, updatedAt = now, version = it.version + 1) else it },
            slots = d.slots.filterNot { it.courseId in ids },
            courseExceptions = d.courseExceptions.filterNot { it.courseId in ids },
        )
    }

    /** Adds sections after the last one (10 min break, 45 min lesson) until the semester has [needed]; never removes. */
    private fun withSectionsUpTo(sections: List<Section>, semesterId: String, needed: Int): List<Section> {
        val own = sections.filter { it.semesterId == semesterId }.sortedBy { it.index }
        if (own.isEmpty() || own.size >= needed) return sections
        val added = ArrayList<Section>()
        var last = own.last()
        for (i in own.size + 1..minOf(needed, CourseRows.MAX_SECTION)) {
            val start = last.endLocal.plusMinutes(EXTRA_SECTION_BREAK)
            last = Section("sec-${UUID.randomUUID()}", semesterId, i, start, start.plusMinutes(EXTRA_SECTION_MINUTES))
            added += last
        }
        return sections + added
    }

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(HASH_CHARS)

    companion object {
        const val CSV = "csv"
        const val ICS = "ics"
        const val NO_SEMESTER = "no-semester"
        const val EDU = "edu"
        const val AI = "ai"

        /** Staged file name of a 教务 capture: "<system id>.edu". */
        const val EDU_SUFFIX = ".edu"

        /** Staged file name of an AI answer: "<source label>.ai". */
        const val AI_SUFFIX = ".ai"
        private const val UNTITLED = "（无标题）"
        private const val TITLE_MAX = 200
        private const val NOTE_MAX = 5000
        private const val DEFAULT_ICS_LEAD = 15L
        private const val PEEK_BYTES = 64
        private const val HASH_CHARS = 32
        private const val EXTRA_SECTION_BREAK = 10L
        private const val EXTRA_SECTION_MINUTES = 45L
        private const val SUB_CONNECT_TIMEOUT_MS = 15_000
        private const val SUB_READ_TIMEOUT_MS = 30_000
        private const val MAX_REDIRECTS = 4
        private const val MAX_ICS_BYTES = 4 * 1024 * 1024

        fun normalizeIcsUrl(raw: String): String {
            val trimmed = raw.trim()
            return when {
                trimmed.startsWith("webcal://", ignoreCase = true) -> "https://" + trimmed.substring("webcal://".length)
                trimmed.startsWith("webcals://", ignoreCase = true) -> "https://" + trimmed.substring("webcals://".length)
                else -> trimmed
            }
        }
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
