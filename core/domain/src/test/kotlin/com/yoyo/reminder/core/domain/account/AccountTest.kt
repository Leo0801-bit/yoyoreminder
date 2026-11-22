package com.yoyo.reminder.core.domain.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class AccountTest {
    /** D11: logging A out cancels all of A's alarms first; B only gets B's data and reminders. */
    @Test
    fun switchingAccountsIsolatesAlarmsAndData() {
        val registry = AlarmRegistry().apply {
            register("acct-A", listOf("a1", "a2", "a3"))
            register(GUEST_NAMESPACE, listOf("g1"))
        }
        val session = AccountSession(registry, active = "acct-A")
        val steps = session.switchTo("acct-B")

        val cancel = steps.filterIsInstance<SwitchStep.CancelAlarms>().single()
        assertEquals("acct-A", cancel.namespace)
        assertEquals(setOf("a1", "a2", "a3"), cancel.keys)
        assertTrue(steps.indexOf(SwitchStep.PauseScheduling) < steps.indexOf(cancel))
        assertTrue(steps.indexOf(cancel) < steps.indexOf(SwitchStep.ClearCredentials))
        assertTrue(steps.indexOf(SwitchStep.ClearWidgets) < steps.indexOf(SwitchStep.UnlockCache("acct-B")))
        assertEquals(listOf(SwitchStep.RebuildReminders("acct-B")), steps.filterIsInstance<SwitchStep.RebuildReminders>())
        assertTrue(registry.keysOf("acct-A").isEmpty())
        assertEquals(setOf("g1"), registry.keysOf(GUEST_NAMESPACE))
        assertEquals("acct-B", session.active)

        data class Hit(val ns: String, val title: String)
        val visible = session.visible(listOf(Hit("acct-A", "A 的会议"), Hit("acct-B", "B 的会议"), Hit(GUEST_NAMESPACE, "游客草稿"))) { it.ns }
        assertEquals(listOf("B 的会议"), visible.map { it.title })
        try {
            session.switchTo("acct-B")
            fail("switching to the active namespace is an error")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun deviceIdentityNeedsConsentAndNeverSendsRawAndroidId() {
        assertNull(DeviceIdentity.installationId(false) { "uuid" })
        assertEquals("uuid", DeviceIdentity.installationId(true) { "uuid" })
        val h = DeviceIdentity.hashedAndroidId("9774d56d682e549c", "salt-1")
        assertEquals(h, DeviceIdentity.hashedAndroidId("9774d56d682e549c", "salt-1"))
        assertFalse(h.contains("9774d56d682e549c"))
        assertTrue(h != DeviceIdentity.hashedAndroidId("9774d56d682e549c", "salt-2"))
    }

    @Test
    fun deletionHasASevenDayCoolingOff() {
        val t = Instant.parse("2027-01-12T10:00:00Z")
        val r = DeletionRequest(t)
        assertTrue(r.canStillCancel(t.plusSeconds(7L * 86_400 - 1)))
        assertFalse(r.isDue(t.plusSeconds(7L * 86_400 - 1)))
        assertTrue(r.isDue(t.plusSeconds(7L * 86_400)))
    }

    @Test
    fun verificationCodesAreThrottled() {
        val zone = ZoneId.of("Asia/Shanghai")
        val th = VerificationThrottle(zone)
        val t = Instant.parse("2027-01-12T02:00:00Z") // 10:00 local
        th.recordSend("13800000000", t)
        assertEquals(30, th.secondsUntilAllowed("13800000000", t.plusSeconds(30)))
        assertEquals(0, th.secondsUntilAllowed("13800000000", t.plusSeconds(60)))
        assertEquals(0, th.secondsUntilAllowed("13900000000", t))
        try {
            th.recordSend("13800000000", t.plusSeconds(10))
            fail("must wait 60 s")
        } catch (_: IllegalStateException) {
            // expected
        }
        for (i in 1 until 10) th.recordSend("13800000000", t.plusSeconds(60L * i))
        val wait = th.secondsUntilAllowed("13800000000", t.plusSeconds(3600)) // asked at 11:00 local
        assertEquals(13L * 3600, wait) // 11:00 -> 24:00 local, the daily limit resets at midnight
        assertEquals(0, th.secondsUntilAllowed("13800000000", Instant.parse("2027-01-12T16:00:00Z")))
    }

    @Test
    fun a401RefreshesOnceThenLogsOut() {
        assertEquals(AuthDecision.OK, AuthGate.onResponse(200, false))
        assertEquals(AuthDecision.REFRESH_THEN_RETRY, AuthGate.onResponse(401, false))
        assertEquals(AuthDecision.LOGOUT, AuthGate.onResponse(401, true))
    }

    @Test
    fun guestMergeNeedsConfirmationAndKeepsConflictsSideBySide() {
        val guest = listOf(
            NamespacedRecord(GUEST_NAMESPACE, "e1", 1, "买牛奶"),
            NamespacedRecord(GUEST_NAMESPACE, "e2", 1, "交作业"),
            NamespacedRecord(GUEST_NAMESPACE, "e3", 2, "周会 10 点"),
        )
        val account = listOf(NamespacedRecord("acct-A", "e2", 1, "交作业"), NamespacedRecord("acct-A", "e3", 4, "周会 11 点"))
        val declined = GuestMergePlanner.plan(guest, account, "acct-A", ownershipConfirmed = false)
        assertTrue(declined.moved.isEmpty())
        assertEquals(guest, declined.leftInGuest)
        val merged = GuestMergePlanner.plan(guest, account, "acct-A", ownershipConfirmed = true)
        assertEquals(listOf("e1"), merged.moved.map { it.id })
        assertEquals("acct-A", merged.moved.single().namespace)
        assertEquals(listOf("周会 10 点" to "周会 11 点"), merged.conflicts.map { it.first.payload to it.second.payload })
    }
}
