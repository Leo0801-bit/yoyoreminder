package com.yoyo.reminder.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * End-to-end journeys on the real app (Hilt graph, Room database, navigation), each from a fresh install state.
 * Runs on the "e2e" build (com.yoyo.reminder.e2e), so an installed copy of the app is never touched.
 *   Android Studio: right-click app/src/androidTest > Run 'Tests in ...' (select the e2e build variant first), or
 *   ./gradlew :app:connectedE2eAndroidTest
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class FirstRunE2eTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(NotificationPermissionRule()).around(compose)

    @Test
    fun privacyConsentLeadsToLogin() {
        compose.acceptPrivacy()
        compose.accountTab("登录").assertIsSelected()
        compose.accountTab("注册").assertExists()
    }

    @Test
    fun localOnlyModeOpensHomeWithoutAccount() {
        compose.enterLocalOnly()
        compose.tab("首页").assertIsSelected()
    }

    @Test
    fun everyTabOpens() {
        compose.enterLocalOnly()
        for (label in listOf("月历", "课程表", "设置", "首页")) {
            compose.tab(label).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(TIMEOUT_MS) { runCatching { compose.tab(label).assertIsSelected() }.isSuccess }
        }
    }

    @Test
    fun quickCreateSavesAReminder() {
        val title = "E2E 测试提醒"
        compose.enterLocalOnly()
        compose.onNode(hasText("快速新增") or androidx.compose.ui.test.hasContentDescription("快速新增")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("快速创建")
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput(title)
        compose.onNode(hasText("无日期")).performSemanticsAction(SemanticsActions.OnClick)
        compose.onNode(hasText("保存")).performSemanticsAction(SemanticsActions.OnClick)
        // The sheet closes and the new reminder is listed (and announced) on the home tab.
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("快速创建")).fetchSemanticsNodes().isEmpty() }
        compose.waitForText(title, substring = true)
    }
}
