package com.yoyo.reminder.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import com.yoyo.reminder.core.data.BuildConfig
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL

/**
 * The account journey against the real PocketBase at BuildConfig.BASE_URL: register → home → 退出登录 → login →
 * 注销账号 → the deleted account can no longer log in. Skipped when the server cannot be reached; on a USB phone run
 * `adb reverse tcp:8090 tcp:8090` first so the phone's 127.0.0.1:8090 is the computer's PocketBase.
 *   ./gradlew :app:connectedE2eAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.yoyo.reminder.app.AccountE2eTest
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class AccountE2eTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(NotificationPermissionRule()).around(compose)

    private val email = "e2e.${System.currentTimeMillis()}@example.com"
    private val password = "e2e-pass-123"

    @Before
    fun serverIsUp() {
        val up = runCatching {
            (URL(BuildConfig.BASE_URL + "api/health").openConnection() as HttpURLConnection).run {
                connectTimeout = 3_000
                readTimeout = 3_000
                try { responseCode == 200 } finally { disconnect() }
            }
        }.getOrDefault(false)
        assumeTrue("PocketBase not reachable at ${BuildConfig.BASE_URL}", up)
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    /** Replaces the field's text (fields keep their text across the steps). */
    private fun type(label: String, text: String) = field(label).run {
        performTextClearance()
        performTextInput(text)
    }

    private fun button(text: String) = compose.onNode(hasText(text) and hasClickAction())

    private fun click(text: String) = button(text).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)

    private fun waitForHome() = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isTab("首页")).fetchSemanticsNodes().isNotEmpty() }

    private fun openSettingsAndClick(row: String) {
        compose.tab("设置").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText(row)
        compose.onNode(hasText(row) and hasClickAction()).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun login() {
        compose.waitForText(TO_REGISTER)
        type("邮箱", email)
        type("密码", password)
        click("登录")
    }

    @Test
    fun registerLogoutLoginDelete() {
        compose.acceptPrivacy()

        // Local checks first: nothing is sent while the form is wrong.
        click(TO_REGISTER)
        compose.waitForText("注册新账号")
        click("注册")
        compose.waitForText("请输入邮箱")
        type("邮箱", "not-an-email")
        type("密码", "short")
        compose.waitForText("邮箱格式不正确", substring = true)
        compose.waitForText("密码至少需要 8 位")

        // Register: the app signs in with the new account and opens home.
        type("昵称（选填）", "E2E")
        type("邮箱", email)
        type("密码", password)
        type("确认密码", password)
        click("注册")
        waitForHome()

        // 退出登录 → back on the login page, with nothing behind it.
        openSettingsAndClick("退出登录")
        compose.waitForText(TO_REGISTER)

        // A wrong password is refused with a clear message.
        type("邮箱", email)
        type("密码", "wrong-password")
        click("登录")
        compose.waitForText("邮箱或密码错误")

        // The right one signs in again.
        login()
        waitForHome()

        // 注销账号: confirmation first, then the account is gone and cannot log in any more.
        openSettingsAndClick("注销账号")
        compose.waitForText("确定注销账号？")
        click("永久注销")
        compose.waitForText(TO_REGISTER)
        login()
        compose.waitForText("邮箱或密码错误")
    }
}
