package com.yoyo.reminder.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yoyo.reminder.core.data.actions.BackupActions
import com.yoyo.reminder.core.data.actions.CourseActions
import com.yoyo.reminder.core.data.actions.EditScope
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.actions.ListActions
import com.yoyo.reminder.core.data.actions.ReminderDraft
import com.yoyo.reminder.core.data.db.Mappers
import com.yoyo.reminder.core.data.db.YoyoDatabase
import com.yoyo.reminder.core.data.diag.ActivityLog
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.data.search.Search
import com.yoyo.reminder.core.domain.backup.BackupException
import com.yoyo.reminder.core.domain.backup.RestoreMode
import com.yoyo.reminder.core.model.OverrideAction
import com.yoyo.reminder.core.model.RuleKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Write use cases of the data layer on a real (in-memory) Room database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActionsTest {
    private lateinit var db: YoyoDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var repo: Repository
    private lateinit var log: ActivityLog
    private lateinit var events: EventActions

    @Before
    fun setUp() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, YoyoDatabase::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        repo = Repository(db, Mappers(FakeCipher()), Fixtures.clock(), scope, Dispatchers.IO, { "local" }, { Fixtures.data(it) })
        withTimeout(5_000) { repo.await() }
        log = ActivityLog(db, repo.time, scope, Dispatchers.IO)
        events = EventActions(repo, log)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private val data get() = repo.data.value!!

    @Test
    fun saveCanBeUndoneBackToThePreviousVersion() {
        val before = data.events.first { it.id == "e1" }
        val undo = events.save(before.copy(title = "取快递和外卖"), listOf(ReminderDraft(30)))
        assertEquals("取快递和外卖", data.events.first { it.id == "e1" }.title)
        assertEquals(listOf(30L), data.specsOf("e1").mapNotNull { it.offsetMinutes })
        assertTrue(events.undo(undo))
        assertEquals(before, data.events.first { it.id == "e1" })
        assertEquals(listOf(10L), data.specsOf("e1").mapNotNull { it.offsetMinutes })
    }

    @Test
    fun editingOnlyThisOccurrenceLeavesTheSeriesUntouched() {
        val series = data.events.first { it.id == "e4" }
        val occ = Fixtures.today.atTime(19, 30)
        events.saveOccurrence(series, occ, series.copy(startLocal = Fixtures.today.atTime(21, 0)), emptyList(), EditScope.THIS_ONLY, emptySet())
        val ov = data.overrides.single { it.eventId == "e4" }
        assertEquals(OverrideAction.MODIFY, ov.action)
        assertEquals(Fixtures.today.atTime(21, 0), ov.newStartLocal)
        assertEquals(series, data.events.first { it.id == "e4" })
    }

    @Test
    fun thisAndFollowingSplitsTheSeriesAndCanBeUndoneAsOne() {
        val series = data.events.first { it.id == "e4" }
        val occ = Fixtures.today.atTime(19, 30)
        val undo = events.saveOccurrence(series, occ, series.copy(title = "夜跑"), listOf(ReminderDraft(5)), EditScope.THIS_AND_FOLLOWING, emptySet())
        val old = data.events.first { it.id == "e4" }
        val tail = data.events.single { it.title == "夜跑" }
        assertTrue(old.rrule!!.contains("UNTIL="))
        assertEquals(occ, tail.startLocal)
        assertEquals(RuleKind.RRULE, tail.ruleKind)
        assertEquals(listOf(5L), data.specsOf(tail.id).mapNotNull { it.offsetMinutes })
        assertTrue(events.undo(undo))
        assertEquals(series, data.events.first { it.id == "e4" })
        assertTrue(data.events.none { it.title == "夜跑" })
    }

    @Test
    fun endRepeatStopsTheSeriesBeforeTheOccurrence() {
        val series = data.events.first { it.id == "e4" }
        assertNotNull(events.endRepeat(series, Fixtures.today.atTime(19, 30)))
        assertTrue(data.events.first { it.id == "e4" }.rrule!!.contains("UNTIL="))
        assertEquals(null, events.endRepeat(data.events.first { it.id == "e3" }, Fixtures.today.atTime(9, 30)))
    }

    @Test
    fun deletingAListMovesItsEventsToTheInboxAndUndoRestoresThem() {
        val lists = ListActions(repo)
        val deletion = lists.delete("list-life")!!
        assertTrue(data.list("list-life") == null)
        assertTrue(data.activeEvents.all { it.listId == com.yoyo.reminder.core.data.model.INBOX_ID })
        assertTrue(lists.undoDelete(deletion))
        assertEquals(4, data.activeEvents.count { it.listId == "list-life" })
    }

    @Test
    fun copyingASemesterKeepsSectionsAndCoursesAndArchivesTheOldOne() {
        val courses = CourseActions(repo, log)
        val newId = courses.copySemester("sem", "下学期", LocalDate.of(2027, 2, 22), 18)!!
        assertEquals(newId, data.semester!!.id)
        assertEquals(10, data.semesterSections.size)
        assertEquals(listOf("高等数学"), data.semesterCourses.map { it.name })
        assertEquals(2, data.semesterSlots.size)
        assertFalse(data.semesters.first { it.id == "sem" }.active)
        assertEquals(2, data.slots.count { s -> data.courses.first { it.id == s.courseId }.semesterId == "sem" })
    }

    @Test
    fun applyingAColourSchemeRecoloursOnlyTheCurrentSemesterInOrder() {
        val courses = CourseActions(repo, log)
        assertTrue(courses.save(CourseActions.CourseInput("线代", "", "", 0, java.time.DayOfWeek.FRIDAY, 5, 6, "1-18"), null))
        val otherSemester = data.courses.filter { it.semesterId != data.semester!!.id }.associate { it.id to it.color }
        val scheme = listOf(0xFF111111.toInt(), 0xFF222222.toInt(), 0xFF333333.toInt())
        courses.applyScheme(scheme)
        val ordered = data.semesterCourses.sortedWith(compareBy({ it.createdAt }, { it.name }))
        assertEquals(scheme.take(ordered.size), ordered.map { it.color })
        assertEquals(otherSemester, data.courses.filter { it.semesterId != data.semester!!.id }.associate { it.id to it.color })
    }

    @Test
    fun movesAndSavesOutsideTheSemestersSectionsAreRejected() {
        val courses = CourseActions(repo, log)
        val id = data.semesterCourses.first().id
        val sectionCount = data.semesterSections.size
        val before = data.courseExceptions.size
        courses.moveOnce(id, LocalDate.of(2026, 9, 10), java.time.DayOfWeek.FRIDAY, sectionCount, sectionCount + 1)
        assertEquals(before, data.courseExceptions.size)
        val tooLate = CourseActions.CourseInput("线代", "", "", 0, java.time.DayOfWeek.FRIDAY, sectionCount, sectionCount + 1, "1-18")
        assertFalse(courses.save(tooLate, null))
        courses.moveOnce(id, LocalDate.of(2026, 9, 10), java.time.DayOfWeek.FRIDAY, sectionCount - 1, sectionCount)
        assertEquals(before + 1, data.courseExceptions.size)
    }

    @Test
    fun oneCourseCanTakeItsOwnColour() {
        val courses = CourseActions(repo, log)
        val id = data.semesterCourses.first().id
        courses.setColors(mapOf(id to 0xFF123456.toInt()))
        assertEquals(0xFF123456.toInt(), data.courses.first { it.id == id }.color)
    }

    @Test
    fun courseConflictsAreReportedBeforeSaving() {
        val courses = CourseActions(repo, log)
        val clash = CourseActions.CourseInput("线代", "", "", 0, java.time.DayOfWeek.MONDAY, 2, 3, "1-18")
        assertEquals(listOf("slot1"), courses.conflictsFor(clash, null).map { it.id })
        assertTrue(courses.save(clash, null))
        assertEquals(2, data.semesterCourses.size)
    }

    @Test
    fun encryptedBackupRestoresByMergeAndRejectsAWrongPassword() = runBlocking {
        val backup = BackupActions(repo, log)
        val bytes = backup.export("correct horse".toCharArray())
        events.delete(listOf("e1", "e2"))
        try {
            backup.restore(bytes, "wrong password".toCharArray(), RestoreMode.MERGE)
            fail("a wrong password must be rejected")
        } catch (e: BackupException) {
            // expected
        }
        val r = backup.restore(bytes, "correct horse".toCharArray(), RestoreMode.REPLACE)
        assertTrue(r.replaced)
        assertFalse(data.events.first { it.id == "e1" }.deleted)
    }

    @Test
    fun searchFindsTitlesNotesListsAndCourses() {
        assertEquals(listOf("e1"), Search.query(data, "快递").map { (it as Search.Hit.EventHit).event.id })
        assertEquals(Search.Field.NOTE, (Search.query(data, "3 号柜").single() as Search.Hit.EventHit).matchedIn)
        assertTrue(Search.query(data, "王老师").single() is Search.Hit.CourseHit)
        assertEquals(4, Search.query(data, "", Search.Filters(listId = "list-life")).size)
        assertTrue(Search.query(data, "").isEmpty())
    }
}
