package com.yoyo.reminder.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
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
 * The login page without a server: 登录 (password) and 注册 are separate tabs, local checks run before anything is sent,
 * the code field keeps digits only, and registering waits for a code to have been sent. (Sending and signing in need the
 * emailed code: check those by hand against PocketBase, see docs/decisions/ACCOUNT-decisions.md.)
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

    private fun click(label: String) =
        compose.onNode(hasText(label) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun passwordLoginChecksLocally() {
        compose.acceptPrivacy()
        type("邮箱", "not-an-email")
        compose.onNode(hasText("登录") and hasClickAction() and !isSelectable()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("邮箱格式不正确", substring = true)
        compose.waitForText("请输入密码")
    }

    @Test
    fun registerPageChecksLocally() {
        compose.acceptPrivacy()
        compose.accountTab("注册").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText(SEND_CODE)

        // Registering is off until a code has been sent.
        compose.onNode(hasText("注册并登录") and hasClickAction()).assertIsNotEnabled()

        // No email / a bad email: the send button only shows the field error.
        click(SEND_CODE)
        compose.waitForText("请输入邮箱")
        type("邮箱", "not-an-email")
        click(SEND_CODE)
        compose.waitForText("邮箱格式不正确", substring = true)

        // The code field keeps digits only, at most 8.
        type("验证码", "12ab34 5678 90")
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasSetTextAction() and hasText("12345678")).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(compose.onAllNodes(hasText("请输入邮箱")).fetchSemanticsNodes().isEmpty())
    }
}
