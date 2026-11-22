package com.yoyo.reminder.core.domain.sync

import com.yoyo.reminder.core.model.OutboxEntry
import com.yoyo.reminder.core.model.SaveState
import com.yoyo.reminder.core.model.SyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class SyncTest {
    private val t = Instant.parse("2027-01-18T08:00:00Z")
    private fun e(id: String, base: Long?, payload: String?, sec: Long) = OutboxEntry("event", id, base, payload, "k$sec", t.plusSeconds(sec))

    /** D12: many offline edits of one entity become one push of the latest state. */
    @Test
    fun outboxCoalescesPerEntity() {
        val ops = OutboxCoalescer.coalesce(
            listOf(
                e("new", null, "v1", 1), e("new", null, "v2", 2), e("new", null, "v3", 3),
                e("tmp", null, "x", 4), e("tmp", null, null, 5),
                e("old", 5, "a", 6), e("old", 5, "b", 7),
                e("gone", 9, "c", 8), e("gone", 9, null, 9),
            ),
        )
        assertEquals(listOf("gone", "new", "old"), ops.map { it.entityId })
        val byId = ops.associateBy { it.entityId }
        assertEquals(PushKind.CREATE to "v3", byId.getValue("new").kind to byId.getValue("new").payload)
        assertEquals(PushKind.UPDATE, byId.getValue("old").kind)
        assertEquals(5L, byId.getValue("old").baseVersion)
        assertEquals("b", byId.getValue("old").payload)
        assertEquals(PushKind.DELETE, byId.getValue("gone").kind)
        assertNull(byId.getValue("gone").payload)
    }

    @Test
    fun idempotencyKeyIsStableForTheSameFinalState() {
        val a = OutboxCoalescer.coalesce(listOf(e("x", 3, "p", 1)))
        val b = OutboxCoalescer.coalesce(listOf(e("x", 3, "p", 7)))
        val c = OutboxCoalescer.coalesce(listOf(e("x", 3, "q", 1)))
        assertEquals(a.single().idempotencyKey, b.single().idempotencyKey)
        assertNotEquals(a.single().idempotencyKey, c.single().idempotencyKey)
    }

    @Test
    fun conflictsKeepBothSidesUntilTheUserChooses() {
        val op = OutboxCoalescer.coalesce(listOf(e("x", 3, "本地版本", 1))).single()
        val copy = ConflictResolver.conflictOf(op, PushResponse.Conflict(5, "服务端版本"))
        assertEquals("本地版本", copy.localPayload)
        assertEquals("服务端版本", copy.serverPayload)
        val local = ConflictResolver.resolve(copy, ConflictChoice.KEEP_LOCAL, t)
        assertEquals(5L, local.newOutboxEntry!!.baseVersion)
        assertEquals("本地版本", local.newOutboxEntry!!.payload)
        assertNull(local.applyServerPayload)
        val server = ConflictResolver.resolve(copy, ConflictChoice.KEEP_SERVER, t)
        assertNull(server.newOutboxEntry)
        assertEquals("服务端版本", server.applyServerPayload)
        assertEquals(ConflictChoice.KEEP_SERVER, server.rebuildFrom)
    }

    @Test
    fun syncStatesFollowResponses() {
        val s = SyncStatusTracker()
        s.onLocalChange()
        assertEquals(SyncState.PENDING, s.state)
        s.onPushed(PushResponse.NetworkError)
        assertEquals(SyncState.FAILED_RETRYING, s.state)
        assertEquals(1, s.attempts)
        s.onPushed(PushResponse.Conflict(2, "x"))
        assertEquals(SyncState.CONFLICT, s.state)
        s.onLocalChange()
        assertEquals(SyncState.CONFLICT, s.state) // a new edit does not hide the conflict
        s.onConflictResolved()
        s.onPushed(PushResponse.Accepted(3))
        assertEquals(SyncState.SYNCED, s.state)
        assertEquals(0, s.attempts)
    }

    @Test
    fun networkPolicy() {
        assertEquals(Duration.ofSeconds(5), NetworkPolicy.CONNECT_TIMEOUT)
        assertEquals(Duration.ofSeconds(15), NetworkPolicy.READ_TIMEOUT)
        assertEquals(listOf(1L, 2L, 4L, 8L), (0..3).map { NetworkPolicy.retryDelay(it, true)!!.seconds })
        assertEquals(300L, NetworkPolicy.retryDelay(20, true)!!.seconds)
        assertNull(NetworkPolicy.retryDelay(0, idempotent = false))
    }

    @Test
    fun savedOnlyAfterCommitAndSaveIsSingleFlight() {
        assertEquals(SaveState.SAVED, SaveStatus.afterLocalTransaction(true))
        assertEquals(SaveState.SAVE_FAILED, SaveStatus.afterLocalTransaction(false))
        val sf = SingleFlight()
        assertTrue(sf.tryBegin("new-event"))
        assertFalse(sf.tryBegin("new-event"))
        sf.end("new-event")
        assertTrue(sf.tryBegin("new-event"))
    }

    @Test
    fun remoteConfigFallsBackToDefaults() {
        val ok = RemoteConfigParser.parse("""{"minVersion":"1.2.0","features":{"decorativeBlur":true,"x":"bad"},"serverTimeMillis":1800000000000,"other":1}""")
        assertFalse(ok.fromDefaults)
        assertEquals("1.2.0", ok.minVersion)
        assertEquals(true, ok.features["decorativeBlur"])
        assertEquals(false, ok.features["solarTerms"])
        assertEquals(Instant.ofEpochMilli(1_800_000_000_000), ok.serverTime)
        assertTrue(RemoteConfigParser.parse("{broken").fromDefaults)
        assertTrue(RemoteConfigParser.parse(null).fromDefaults)
    }

    @Test
    fun versionGateAndClockSkew() {
        assertTrue(VersionGate.mustUpdate("1.9.9", "1.10.0"))
        assertFalse(VersionGate.mustUpdate("1.10.0", "1.10.0"))
        assertEquals(0, VersionGate.compare("1.2", "1.2.0"))
        assertFalse(VersionGate.mustUpdate("2.0.0-beta", "1.99.0"))
        val server = Instant.parse("2027-01-18T08:00:00Z")
        assertTrue(ClockSkew.isSkewed(server.plusSeconds(181), server))
        assertTrue(ClockSkew.isSkewed(server.minusSeconds(181), server))
        assertFalse(ClockSkew.isSkewed(server.plusSeconds(60), server))
    }
}
