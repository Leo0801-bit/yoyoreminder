package com.yoyo.reminder.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * The email-code login page without a server: local checks run before anything is sent, the code field keeps digits
 * only, and 登录 waits for a code to have been sent. (Sending and signing in need the emailed code: check those by
 * hand against PocketBase, see docs/decisions/ACCOUNT-decisions.md.)
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class AccountE2eTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(NotificationPermissionRule()).around(compose)

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun type(label: String, text: String) = field(label).run {
        performTextClearance()
        performTextInput(text)
    }

    @Test
    fun loginPageChecksLocally() {
        compose.acceptPrivacy()

        // 登录 is off until a code has been sent.
        compose.onNode(hasText("登录") and hasClickAction()).assertIsNotEnabled()

        // No email / a bad email: the send button only shows the field error.
        compose.onNode(hasText(SEND_CODE) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("请输入邮箱")
        type("邮箱", "not-an-email")
        compose.onNode(hasText(SEND_CODE) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("邮箱格式不正确", substring = true)

        // The code field keeps digits only, at most 8.
        type("验证码", "12ab34 5678 90")
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasSetTextAction() and hasText("12345678")).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(compose.onAllNodes(hasText("请输入邮箱")).fetchSemanticsNodes().isEmpty())
    }
}
