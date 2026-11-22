package com.yoyo.reminder.core.domain.compliance

import com.yoyo.reminder.core.domain.home.BannerIssue
import com.yoyo.reminder.core.domain.validation.FieldLimits
import com.yoyo.reminder.core.domain.validation.LimitedField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

class ComplianceTest {
    /** D1, D2 and the Q4 default: consent first, refusal leads to the local basic mode without network. */
    @Test
    fun privacyGateOrdersStartup() {
        val g = PrivacyGate(currentPolicyVersion = 2, acceptedVersion = null)
        assertEquals(StartupStage.PRIVACY_PENDING, g.stage)
        assertTrue(g.systemPermissionPromptsAtStartup().isEmpty())
        assertFalse(g.mayInitialiseCollectors() || g.mayUseNetwork())
        try {
            g.initialised()
            fail("no initialisation before consent")
        } catch (_: IllegalStateException) {
            // expected
        }
        g.refuse()
        assertEquals(StartupStage.LOCAL_BASIC_MODE, g.stage)
        assertTrue(g.localFeaturesAvailable())
        assertFalse(g.mayUseNetwork())
        g.accept()
        g.initialised()
        assertEquals(StartupStage.READY, g.stage)
        assertTrue(g.mayUseNetwork())
        // A newer policy version asks again (PRD 10.2).
        assertEquals(StartupStage.PRIVACY_PENDING, PrivacyGate(3, acceptedVersion = 2).stage)
        assertEquals(StartupStage.INITIALIZING, PrivacyGate(3, acceptedVersion = 3).stage)
    }

    @Test
    fun permissionsAreAskedInContextOnly() {
        assertTrue(PermissionPlanner.promptsFor(PermissionTrigger.FIRST_LAUNCH, 35, emptySet()).isEmpty())
        assertEquals(
            listOf(PermissionPlanner.POST_NOTIFICATIONS, PermissionPlanner.SCHEDULE_EXACT_ALARM),
            PermissionPlanner.promptsFor(PermissionTrigger.SAVE_TIMED_REMINDER, 35, emptySet()),
        )
        assertEquals(listOf(PermissionPlanner.SCHEDULE_EXACT_ALARM), PermissionPlanner.promptsFor(PermissionTrigger.SAVE_TIMED_REMINDER, 32, emptySet()))
        assertTrue(PermissionPlanner.promptsFor(PermissionTrigger.SAVE_TIMED_REMINDER, 30, emptySet()).isEmpty())
        assertEquals(listOf(PermissionPlanner.USE_FULL_SCREEN_INTENT), PermissionPlanner.promptsFor(PermissionTrigger.CHOOSE_ALARM_MODE, 34, emptySet()))
        assertTrue(PermissionPlanner.promptsFor(PermissionTrigger.PICK_RINGTONE, 35, emptySet()).isEmpty())
        assertTrue(PermissionPlanner.promptsFor(PermissionTrigger.SAVE_TIMED_REMINDER, 35, setOf(PermissionPlanner.POST_NOTIFICATIONS, PermissionPlanner.SCHEDULE_EXACT_ALARM)).isEmpty())
        assertTrue(PermissionPlanner.MVP_MANIFEST.intersect(PermissionPlanner.NOT_IN_MVP).isEmpty())
    }

    /** R30 matrix; D3: core creation stays available whatever is denied. */
    @Test
    fun degradationMatrix() {
        val worst = DegradationMatrix.evaluate(
            DependencyState(
                notificationsEnabled = false, exactAlarmGranted = false, fullScreenGranted = false, batteryUnrestricted = false,
                networkAvailable = false, loggedIn = true, holidayDataFresh = false, serverAvailable = false, oemBackgroundRestricted = true,
                forceStoppedRecently = true,
            ),
        )
        assertTrue(worst.coreCreationAvailable)
        assertEquals(
            setOf(
                Degraded.IN_APP_LIST_ONLY, Degraded.MAY_BE_DELAYED_LABEL, Degraded.HIGH_PRIORITY_INSTEAD_OF_FULL_SCREEN, Degraded.BATTERY_GUIDE,
                Degraded.QUEUE_SYNC, Degraded.BUILT_IN_HOLIDAY_DATA, Degraded.RETRY_QUEUE, Degraded.OEM_GUIDE,
            ),
            worst.behaviours,
        )
        assertTrue(BannerIssue.NOTIFICATIONS_OFF in worst.banners && BannerIssue.FORCE_STOPPED in worst.banners)
        val guest = DegradationMatrix.evaluate(DependencyState(batteryUnrestricted = true, networkAvailable = false))
        assertEquals(setOf(Degraded.LOCAL_ONLY), guest.behaviours)
        assertTrue(guest.banners.isEmpty())
    }

    /** D13: no titles, notes, course names, phone numbers or tokens in the diagnostics package. */
    @Test
    fun diagnosticsAreRedactedScopedAndNeedConfirmation() {
        val now = Instant.parse("2027-01-27T08:00:00Z")
        val log = listOf(
            LogLine(now.minusSeconds(3600), "acct-A", "schedule ok for 高等数学期中考试 at 教一-201"),
            LogLine(now.minusSeconds(1800), "acct-A", "login 13812345678 Authorization: Bearer abc.def-123 token=xyz&x=1"),
            LogLine(now.minusSeconds(900), "acct-A", "sync user a.b@example.com jwt eyJhbGciOi.eyJzdWIiOi.c2lnbmF0dXJl"),
            LogLine(now.minusSeconds(8L * 86_400), "acct-A", "too old"),
            LogLine(now.minusSeconds(60), "acct-B", "other account"),
        )
        val pkg = DiagnosticsExporter.build(log, "acct-A", now, listOf("高等数学期中考试", "教一-201"), "1.0.0", 35, "xiaomi", mapOf("exact" to true))
        val text = pkg.lines.joinToString("\n")
        assertEquals(3, pkg.lines.size)
        for (secret in listOf("高等数学", "教一-201", "13812345678", "abc.def-123", "xyz", "a.b@example.com", "eyJhbGciOi")) {
            assertFalse("$secret leaked", text.contains(secret))
        }
        assertTrue(text.contains("schedule ok for"))
        try {
            DiagnosticsExporter.share(pkg, userConfirmed = false)
            fail("sharing needs confirmation")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertEquals(pkg, DiagnosticsExporter.share(pkg, userConfirmed = true))
    }

    @Test
    fun metricsCarryNoFreeTextAndStopOnOptOut() {
        val q = MetricsQueue(consent = true)
        q.record(FeatureMetric("import.csv", true, 820, null, "1.0.0", 35, "xiaomi"))
        assertEquals(1, q.pendingCount())
        try {
            FeatureMetric("导入了 高等数学", true, 1, null, "1.0.0", 35, "xiaomi")
            fail("free text must be refused")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        q.setConsent(false)
        assertEquals(0, q.pendingCount())
        q.record(FeatureMetric("import.csv", true, 1, null, "1.0.0", 35, "xiaomi"))
        assertEquals(0, q.pendingCount())
    }

    /** PRD 29.3, counted in code points and never truncated. */
    @Test
    fun fieldLimits() {
        assertTrue(FieldLimits.check(LimitedField.EVENT_TITLE, "😀".repeat(200)).ok)
        assertFalse(FieldLimits.check(LimitedField.EVENT_TITLE, "😀".repeat(201)).ok)
        assertEquals(-1, FieldLimits.check(LimitedField.EVENT_TITLE, "a".repeat(201)).remaining)
        assertFalse(FieldLimits.check(LimitedField.EVENT_TITLE, "   ").ok)
        assertTrue(FieldLimits.check(LimitedField.EVENT_NOTE, "").ok)
        assertFalse(FieldLimits.check(LimitedField.EVENT_NOTE, "x".repeat(5001)).ok)
        assertTrue(FieldLimits.check(LimitedField.COURSE_NAME, "课".repeat(100)).ok)
        assertFalse(FieldLimits.check(LimitedField.LOCATION, "楼".repeat(101)).ok)
    }
}
