package com.yoyo.reminder.app

import android.Manifest
import android.os.Build
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

const val TIMEOUT_MS = 10_000L

/**
 * Grants the notification permission before the activity starts, so the Android 13+ system dialog never covers the
 * app during a test. (GrantPermissionRule cannot be used: the permission does not exist below API 33.)
 */
class NotificationPermissionRule : TestRule {
    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.POST_NOTIFICATIONS)
            }
            base.evaluate()
        }
    }
}

fun ComposeTestRule.waitForText(text: String, substring: Boolean = false) =
    waitUntil(TIMEOUT_MS) { onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty() }

/** A fresh install opens on the privacy page; accept it and wait for the home tab. */
fun ComposeTestRule.acceptPrivacy() {
    waitForText("同意并继续")
    onNode(hasText("同意并继续")).performSemanticsAction(SemanticsActions.OnClick)
    waitUntil(TIMEOUT_MS) { onAllNodes(isTab("首页")).fetchSemanticsNodes().isNotEmpty() }
}

/** Bottom-bar tab (liquid-glass bar on phones, navigation rail on tablets) by its label. */
fun isTab(label: String) = hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

fun ComposeTestRule.tab(label: String): SemanticsNodeInteraction = onNode(isTab(label), useUnmergedTree = false)
