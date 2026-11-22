package com.yoyo.reminder.core.data.repo

import android.util.Log
import androidx.room.withTransaction
import com.yoyo.reminder.core.data.db.EventTagEntity
import com.yoyo.reminder.core.data.db.HolidayMuteEntity
import com.yoyo.reminder.core.data.db.Mappers
import com.yoyo.reminder.core.data.db.MetaEntity
import com.yoyo.reminder.core.data.db.YoyoDatabase
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.domain.holiday.HolidayDefaults
import com.yoyo.reminder.core.model.HolidayCategory
import com.yoyo.reminder.core.model.SaveState
import com.yoyo.reminder.core.model.time.TimeProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single source of the current namespace's data (PRD R27, R43).
 *
 * Reads: [data] is an in-memory snapshot, null until the first load finishes (pages show skeletons, R23.2:
 * the first frame never waits for the database). Writes: [update] applies the change to the snapshot at once and
 * then persists the difference in one Room transaction on a single writer; [saveState] turns SAVED only after
 * that transaction commits, SAVE_FAILED keeps the in-memory state and [retrySave] tries again (30.1).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Repository(
    private val db: YoyoDatabase,
    private val map: Mappers,
    val time: TimeProvider,
    private val scope: CoroutineScope,
    io: CoroutineDispatcher,
    private val namespaceProvider: () -> String,
    /** Data for a namespace that has nothing stored yet: migrated legacy data or an empty start. */
    private val initialData: suspend (String) -> AppData,
    /** Called once [initialData] is committed, e.g. to retire the legacy file. */
    private val onInitialDataCommitted: suspend () -> Unit = {},
) {
    private val writer = io.limitedParallelism(1)
    private val writeLock = Mutex()

    private val _data = MutableStateFlow<AppData?>(null)
    val data: StateFlow<AppData?> = _data.asStateFlow()

    private val _saveState = MutableStateFlow(SaveState.SAVED)
    val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
    /** Emits after each committed change; the scheduler, widget and search index refresh on it (R36, R45). */
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    /** What the database holds, the base of the next diff. */
    private var persisted: AppData? = null

    val namespace: String get() = _data.value?.namespace ?: namespaceProvider()

    init {
        scope.launch(writer) {
            val loaded = runCatching { load(namespaceProvider()) }.getOrElse {
                Log.e(TAG, "load failed, starting empty in memory", it)
                null
            }
            var base: AppData? = loaded
            val snapshot = loaded ?: initialData(namespaceProvider()).also { fresh ->
                val written = runCatching { db.withTransaction { writeDiff(null, fresh) } }.onFailure { Log.e(TAG, "initial write failed", it) }.isSuccess
                if (written) runCatching { onInitialDataCommitted() }.onFailure { Log.e(TAG, "post-migration step failed", it) }
                // When the first write fails, the next save writes everything instead of a diff.
                base = if (written) fresh else null
            }
            persisted = base
            _data.value = snapshot
        }
    }

    suspend fun await(): AppData = data.filterNotNull().first()

    fun update(change: (AppData) -> AppData) {
        if (_data.value == null) {
            // Not loaded yet: queue the change behind the load instead of dropping it.
            scope.launch(writer) { await(); update(change) }
            return
        }
        _data.update { it?.let(change) }
        persist()
    }

    /** Runs [change] and returns once it is committed; used where the caller must know the outcome (imports, restore). */
    suspend fun updateAndCommit(change: (AppData) -> AppData, alsoInTransaction: (() -> Unit)? = null): Boolean {
        val before = await()
        _data.value = change(before)
        val ok = persistNow(alsoInTransaction)
        // A failed import or restore must leave nothing behind (R27.2): roll the snapshot back as well.
        if (!ok) { _data.value = before; _saveState.value = SaveState.SAVED }
        return ok
    }

    fun retrySave() = persist()

    /** SQLite quick_check for the recovery page (page 25); never clears anything itself. */
    suspend fun integrityCheck(): Boolean = kotlinx.coroutines.withContext(writer) {
        runCatching {
            db.openHelper.readableDatabase.query("PRAGMA quick_check").use { c -> c.moveToFirst() && c.getString(0) == "ok" }
        }.getOrDefault(false)
    }

    private fun persist() {
        _saveState.value = SaveState.SAVING
        scope.launch(writer) { persistNow() }
    }

    private suspend fun persistNow(extra: (() -> Unit)? = null): Boolean = writeLock.withLock {
        val target = _data.value ?: return@withLock true
        val ok = try {
            db.withTransaction {
                writeDiff(persisted, target)
                extra?.invoke()
            }
            persisted = target
            true
        } catch (e: Exception) {
            Log.e(TAG, "save failed", e)
            false
        }
        _saveState.value = if (ok) SaveState.SAVED else SaveState.SAVE_FAILED
        if (ok) _changes.tryEmit(Unit)
        ok
    }

    private fun load(ns: String): AppData? {
        val lists = db.lists().all(ns)
        if (lists.isEmpty()) return null
        val settings = db.holidays().settings(ns).map(map::holiday).associateBy { it.category }
        val meta = db.meta().all(ns).associate { it.key to it.value }
        return AppData(
            namespace = ns,
            lists = lists.map(map::list),
            events = db.events().all(ns).map(map::event),
            specs = db.specs().all(ns).map(map::spec),
            overrides = db.overrides().all(ns).map(map::override),
            semesters = db.semesters().all(ns).map(map::semester),
            sections = db.sections().all(ns).map(map::section),
            courses = db.courses().all(ns).map(map::course),
            slots = db.slots().all(ns).map(map::slot),
            courseExceptions = db.courseExceptions().all(ns).map(map::courseException),
            holidaySettings = HolidayDefaults.initial() + settings,
            mutedHolidayKeys = db.holidays().mutes(ns).map { it.key }.toSet(),
            followShiftedWorkdays = meta[META_FOLLOW_SHIFTED] == "true",
            tags = db.tags().all(ns).map(map::tag),
            eventTags = db.tags().links(ns).map(map::eventTag),
        )
    }

    /** Writes only what changed between [old] and [new]; a null [old] writes everything. */
    private fun writeDiff(old: AppData?, new: AppData) {
        val ns = new.namespace
        fun <T> changed(o: List<T>?, n: List<T>, id: (T) -> String): Pair<List<T>, List<String>> {
            val before = o.orEmpty().associateBy(id)
            val after = n.associateBy(id)
            return n.filter { before[id(it)] != it } to (before.keys - after.keys).toList()
        }
        changed(old?.lists, new.lists) { it.id }.let { (up, del) -> if (up.isNotEmpty()) db.lists().upsert(up.map(map::list)); if (del.isNotEmpty()) db.lists().delete(ns, del) }
        changed(old?.events, new.events) { it.id }.let { (up, del) -> if (up.isNotEmpty()) db.events().upsert(up.map(map::event)); if (del.isNotEmpty()) db.events().delete(ns, del) }
        changed(old?.specs, new.specs) { it.id }.let { (up, del) -> if (up.isNotEmpty()) db.specs().upsert(up.map(map::spec)); if (del.isNotEmpty()) db.specs().delete(ns, del) }
        changed(old?.overrides, new.overrides) { it.id }.let { (up, del) -> if (up.isNotEmpty()) db.overrides().upsert(up.map(map::override)); if (del.isNotEmpty()) db.overrides().delete(ns, del) }
        changed(old?.semesters, new.semesters) { it.id }.let { (up, del) -> if (up.isNotEmpty()) db.semesters().upsert(up.map(map::semester)); if (del.isNotEmpty()) db.semesters().delete(ns, del) }
        changed(old?.sections, new.sections) { it.id }.let { (up, del) -> if (up.isNotEmpty()) db.sections().upsert(up.map { map.section(ns, it) }); if (del.isNotEmpty()) db.sections().delete(ns, del) }
        changed(old?.courses, new.courses) { it.id }.let { (up, del) -> if (up.isNotEmpty()) db.courses().upsert(up.map(map::course)); if (del.isNotEmpty()) db.courses().delete(ns, del) }
        changed(old?.slots, new.slots) { it.id }.let { (up, del) -> if (up.isNotEmpty()) db.slots().upsert(up.map { map.slot(ns, it) }); if (del.isNotEmpty()) db.slots().delete(ns, del) }
        changed(old?.courseExceptions, new.courseExceptions) { it.id }.let { (up, del) ->
            if (up.isNotEmpty()) db.courseExceptions().upsert(up.map { map.courseException(ns, it) }); if (del.isNotEmpty()) db.courseExceptions().delete(ns, del)
        }
        changed(old?.tags, new.tags) { it.id }.let { (up, del) -> if (up.isNotEmpty()) db.tags().upsert(up.map(map::tag)); if (del.isNotEmpty()) db.tags().delete(ns, del) }
        val oldLinks = old?.eventTags.orEmpty().toSet()
        val newLinks = new.eventTags.toSet()
        (oldLinks - newLinks).forEach { db.tags().deleteLink(ns, it.eventId, it.tagId) }
        (newLinks - oldLinks).takeIf { it.isNotEmpty() }?.let { links -> db.tags().upsertLinks(links.map { EventTagEntity(ns, it.eventId, it.tagId) }) }
        val settingsChanged = HolidayCategory.entries.mapNotNull { c -> new.holidaySettings[c]?.takeIf { it != old?.holidaySettings?.get(c) } }
        if (settingsChanged.isNotEmpty()) db.holidays().upsertSettings(settingsChanged.map { map.holiday(ns, it) })
        val oldMutes = old?.mutedHolidayKeys.orEmpty()
        (new.mutedHolidayKeys - oldMutes).takeIf { it.isNotEmpty() }?.let { db.holidays().upsertMutes(it.map { k -> HolidayMuteEntity(ns, k) }) }
        (oldMutes - new.mutedHolidayKeys).takeIf { it.isNotEmpty() }?.let { db.holidays().deleteMutes(ns, it.toList()) }
        if (old?.followShiftedWorkdays != new.followShiftedWorkdays) db.meta().upsert(listOf(MetaEntity(ns, META_FOLLOW_SHIFTED, new.followShiftedWorkdays.toString())))
    }

    companion object {
        private const val TAG = "YoyoRepository"
        private const val META_FOLLOW_SHIFTED = "followShiftedWorkdays"
    }
}
