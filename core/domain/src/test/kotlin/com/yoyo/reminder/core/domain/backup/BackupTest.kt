package com.yoyo.reminder.core.domain.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

class BackupTest {
    private val createdAt = Instant.parse("2027-01-06T10:00:00Z")
    private val password = "correct horse".toCharArray()

    /** Faster KDF for the tests that are not about the KDF; the default (600 000) is covered below. */
    private val fast = 120_000

    private val content = BackupContent(
        "guest", 3,
        mapOf(
            "event_list" to listOf(BackupRecord("inbox", """{"name":"收件箱"}"""), BackupRecord("l2", """{"name":"工作"}""")),
            "event" to listOf(BackupRecord("e1", """{"title":"高等数学期中考试","rrule":null}""")),
            "occurrence_override" to listOf(BackupRecord("o1", """{"eventId":"e1","action":"SKIP"}""")),
            "course_slot" to listOf(BackupRecord("cs1", """{"weekPattern":"1-16周(单)"}""")),
            "preferences" to listOf(BackupRecord("prefs", """{"allDayAnchor":"09:00"}""")),
        ),
    )

    /** A16: export then restore gives back every record and the header summary matches. */
    @Test
    fun roundTripWithTheProductionKdf() {
        val bytes = BackupCodec.export(content, password, createdAt)
        val summary = BackupCodec.summary(bytes)
        assertEquals("guest", summary.namespace)
        assertEquals(createdAt, summary.createdAt)
        assertEquals(content.counts(), summary.counts)
        assertEquals(content, BackupCodec.import(bytes, password, currentSchemaVersion = 3))
    }

    @Test
    fun ciphertextDoesNotLeakContent() {
        val bytes = BackupCodec.export(content, password, createdAt, fast)
        val text = String(bytes, Charsets.ISO_8859_1)
        assertFalse(text.contains(String("高等数学".toByteArray(), Charsets.ISO_8859_1)))
        assertFalse(text.contains("weekPattern"))
    }

    /** A17: wrong password, tampering or unknown formats are all refused. */
    @Test
    fun invalidBackupsAreRefused() {
        val bytes = BackupCodec.export(content, password, createdAt, fast)
        expect(BackupError.WRONG_PASSWORD_OR_TAMPERED) { BackupCodec.import(bytes, "wrong password".toCharArray(), 3) }
        val bodyFlip = bytes.copyOf().also { it[it.size - 5] = (it[it.size - 5].toInt() xor 1).toByte() }
        expect(BackupError.WRONG_PASSWORD_OR_TAMPERED) { BackupCodec.import(bodyFlip, password, 3) }
        val headerText = String(bytes, Charsets.ISO_8859_1)
        val idx = headerText.indexOf("\"event\":1")
        assertTrue(idx > 0)
        val headerFlip = bytes.copyOf().also { it[idx + 8] = '7'.code.toByte() }
        expect(BackupError.WRONG_PASSWORD_OR_TAMPERED) { BackupCodec.import(headerFlip, password, 3) }
        expect(BackupError.UNKNOWN_FORMAT) { BackupCodec.import("hello".toByteArray(), password, 3) }
        val v2 = bytes.copyOf().also { it[7] = 2 }
        expect(BackupError.UNSUPPORTED_FORMAT_VERSION) { BackupCodec.import(v2, password, 3) }
        expect(BackupError.UNSUPPORTED_SCHEMA) { BackupCodec.import(bytes, password, currentSchemaVersion = 2) }
    }

    /** D15: no tokens, logs or rebuildable instances in a backup, and a passphrase is required. */
    @Test
    fun forbiddenTablesAndWeakPasswordsAreRejected() {
        for (t in listOf("tokens", "diagnostics", "delivery_log", "reminder_instance")) {
            try {
                BackupContent("guest", 1, mapOf(t to emptyList()))
                fail("$t must be refused")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
        try {
            BackupCodec.export(content, "short".toCharArray(), createdAt, fast)
            fail("short password must be refused")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    private class MemoryStore(val data: MutableMap<String, Map<String, List<BackupRecord>>> = mutableMapOf(), var failNextWrite: Boolean = false) : BackupStore {
        override fun read(namespace: String) = data[namespace] ?: emptyMap()
        override fun write(namespace: String, tables: Map<String, List<BackupRecord>>) {
            if (failNextWrite) {
                failNextWrite = false
                throw IllegalStateException("disk full")
            }
            data[namespace] = tables
        }
    }

    @Test
    fun mergeDeduplicatesKeepsBothOnConflictAndTouchesOnlyTheTarget() {
        val store = MemoryStore(
            mutableMapOf(
                "guest" to mapOf("event" to listOf(BackupRecord("e1", """{"title":"改过的标题"}"""), BackupRecord("e9", "{}")), "event_list" to listOf(BackupRecord("inbox", """{"name":"收件箱"}"""))),
                "acct-A" to mapOf("event" to listOf(BackupRecord("a1", "{}"))),
            ),
        )
        val r = RestoreService(store).restore(content, "guest", RestoreMode.MERGE)
        assertEquals(1, r.unchanged) // inbox identical
        assertEquals(1, r.conflictsKeptBoth) // e1 differs
        assertEquals(4, r.added) // l2, o1, cs1, prefs
        assertTrue(r.rebuildRequired)
        assertEquals(setOf("e1", "e9", "e1~restored"), store.data.getValue("guest").getValue("event").map { it.id }.toSet())
        assertEquals(listOf("a1"), store.data.getValue("acct-A").getValue("event").map { it.id })
    }

    @Test
    fun replaceNeedsConfirmationAndRollsBackOnFailure() {
        val before = mapOf("event" to listOf(BackupRecord("old", "{}")))
        val store = MemoryStore(mutableMapOf("guest" to before))
        try {
            RestoreService(store).restore(content, "guest", RestoreMode.REPLACE)
            fail("replace without confirmation")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        store.failNextWrite = true
        try {
            RestoreService(store).restore(content, "guest", RestoreMode.REPLACE, replaceConfirmed = true)
            fail("the write failure must surface")
        } catch (_: IllegalStateException) {
            // expected
        }
        assertEquals(before, store.data["guest"])
        val ok = RestoreService(store).restore(content, "guest", RestoreMode.REPLACE, replaceConfirmed = true)
        assertTrue(ok.replaced)
        assertEquals(content.tables, store.data["guest"])
    }

    /** A17 "原有数据不变": a refused file never reaches the store. */
    @Test
    fun refusedFileLeavesDataUntouched() {
        val before = mapOf("event" to listOf(BackupRecord("old", "{}")))
        val store = MemoryStore(mutableMapOf("guest" to before))
        val bytes = BackupCodec.export(content, password, createdAt, fast)
        try {
            val parsed = BackupCodec.import(bytes, "not the password".toCharArray(), 3)
            RestoreService(store).restore(parsed, "guest", RestoreMode.REPLACE, replaceConfirmed = true)
            fail("must not get here")
        } catch (e: BackupException) {
            assertEquals(BackupError.WRONG_PASSWORD_OR_TAMPERED, e.error)
        }
        assertEquals(before, store.data["guest"])
    }

    private fun expect(error: BackupError, block: () -> Unit) {
        try {
            block()
            fail("expected $error")
        } catch (e: BackupException) {
            assertEquals(error, e.error)
        }
    }
}
