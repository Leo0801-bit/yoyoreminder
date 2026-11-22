package com.yoyo.reminder.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.actions.ImportActions
import com.yoyo.reminder.core.data.actions.ImportPreview
import com.yoyo.reminder.core.data.backup.AppDataCodec
import com.yoyo.reminder.core.data.db.Mappers
import com.yoyo.reminder.core.data.db.YoyoDatabase
import com.yoyo.reminder.core.data.diag.ActivityLog
import com.yoyo.reminder.core.data.legacy.LegacyImporter
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.model.SaveState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Room-backed repository behaviour on Robolectric (JUnit4 runner, executed by the JUnit Platform vintage engine). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RepositoryTest {
    private lateinit var ctx: Context
    private lateinit var db: YoyoDatabase
    private lateinit var scope: CoroutineScope
    private val cipher = FakeCipher()

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, YoyoDatabase::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun repo(ns: String = "local", initial: suspend (String) -> AppData = { Fixtures.data(it) }, after: suspend () -> Unit = {}) =
        Repository(db, Mappers(cipher), Fixtures.clock(), scope, Dispatchers.IO, { ns }, initial, after)

    private fun awaitSaved(r: Repository) = runBlocking { withTimeout(5_000) { r.saveState.first { it == SaveState.SAVED } } }

    @Test
    fun firstLoadWritesInitialDataAndASecondInstanceReadsItBack() = runBlocking {
        val first = repo()
        val loaded = withTimeout(5_000) { first.await() }
        assertEquals(4, loaded.events.size)
        val again = repo(initial = { error("must load from the database, not from initial data") })
        val reloaded = withTimeout(5_000) { again.await() }
        assertEquals(loaded.events.toSet(), reloaded.events.toSet())
        assertEquals(loaded.semesters, reloaded.semesters)
        assertEquals(loaded.sections.toSet(), reloaded.sections.toSet())
        assertEquals(loaded.slots.toSet(), reloaded.slots.toSet())
    }

    @Test
    fun updatesArePersistedAsDiffsIncludingDeletesAndEmitChanges() = runBlocking {
        val r = repo()
        withTimeout(5_000) { r.await() }
        r.changes.test {
            r.update { d -> d.copy(events = d.events.filterNot { it.id == "e2" }.map { if (it.id == "e1") it.copy(title = "取快递（改）") else it }) }
            awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
        awaitSaved(r)
        val rows = db.events().all("local")
        assertEquals(3, rows.size)
        val e1 = Mappers(cipher).event(rows.first { it.id == "e1" })
        assertEquals("取快递（改）", e1.title)
    }

    @Test
    fun titlesAndNotesAreStoredEncrypted() = runBlocking {
        val r = repo()
        withTimeout(5_000) { r.await() }
        val row = db.events().all("local").first { it.id == "e1" }
        assertFalse(row.titleEnc.contains("取快递"))
        assertTrue(row.titleEnc.startsWith("enc[local]:"))
        assertFalse(row.noteEnc.contains("3 号柜"))
    }

    @Test
    fun namespacesAreIsolated() = runBlocking {
        withTimeout(5_000) { repo("local").await() }
        val other = repo("acc-b", initial = { ns -> AppData.empty(ns, Fixtures.now, "收件箱") })
        val b = withTimeout(5_000) { other.await() }
        assertTrue(b.events.isEmpty())
        assertEquals(4, db.events().all("local").size)
        assertTrue(db.events().all("acc-b").isEmpty())
    }

    @Test
    fun legacyJsonIsMigratedOnceAndTheFileIsRetiredOnlyAfterCommit() = runBlocking {
        val dir = File(ctx.filesDir, "legacy-test").apply { deleteRecursively(); mkdirs() }
        File(dir, LegacyImporter.DATA_FILE).writeText(AppDataCodec.encodeFile(Fixtures.data()))
        val legacy = LegacyImporter(dir)
        val empty = AppData.empty("local", Fixtures.now, "收件箱")
        val r = repo(initial = { ns -> legacy.readData(ns, empty) ?: empty }, after = { legacy.retire() })
        val d = withTimeout(5_000) { r.await() }
        assertEquals(setOf("取快递", "整理读书笔记", "晨会", "健身"), d.events.map { it.title }.toSet())
        assertEquals("高等数学", d.courses.single().name)
        withTimeout(5_000) { while (File(dir, LegacyImporter.DATA_FILE).exists()) kotlinx.coroutines.delay(20) }
        assertTrue(File(dir, LegacyImporter.DATA_FILE + ".migrated").exists())
        assertNull(legacy.readData("local", empty))
    }

    @Test
    fun deleteCanBeUndoneWithinFiveSeconds() = runBlocking {
        val r = repo()
        withTimeout(5_000) { r.await() }
        val actions = EventActions(r, ActivityLog(db, r.time, scope, Dispatchers.IO))
        val undo = actions.delete(listOf("e1"))
        assertTrue(r.data.value!!.events.first { it.id == "e1" }.deleted)
        assertTrue(actions.undo(undo))
        assertFalse(r.data.value!!.events.first { it.id == "e1" }.deleted)
    }

    @Test
    fun csvImportIsTransactionalAndIdempotent() = runBlocking {
        val r = repo()
        withTimeout(5_000) { r.await() }
        val imports = ImportActions(r, db, ActivityLog(db, r.time, scope, Dispatchers.IO), Dispatchers.IO)
        val csv = "课程名,教师,教室,星期,开始节次,结束节次,周次\n概率论,吴老师,教一 305,周二,5,6,1-16\n坏行,,,周八,1,2,1-16\n".toByteArray()
        val p = imports.preview("courses.csv", csv) as ImportPreview.Csv
        assertEquals(1, p.result.rows.size)
        assertEquals(1, p.result.errors.size)
        val first = imports.commitCsv(p, listOf(1, 2, 3))
        assertEquals(1, first.added)
        assertEquals(1, first.failed)
        val second = imports.commitCsv(imports.preview("courses.csv", csv) as ImportPreview.Csv, listOf(1, 2, 3))
        assertEquals(0, second.added)
        assertEquals(1, second.skipped)
        assertEquals(1, r.data.value!!.courses.count { it.name == "概率论" })
    }
}
