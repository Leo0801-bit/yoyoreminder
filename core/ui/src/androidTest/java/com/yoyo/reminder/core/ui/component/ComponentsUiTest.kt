package com.yoyo.reminder.core.ui.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yoyo.reminder.core.ui.theme.ThemeMode
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Base components on a real device: rendering with the liquid-glass surfaces, input and accessibility semantics. */
@RunWith(AndroidJUnit4::class)
class ComponentsUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun buttonClicksOnlyWhenEnabled() {
        var clicks = 0
        compose.setContent {
            YoyoTheme(ThemeMode.DARK) {
                androidx.compose.foundation.layout.Column {
                    YoyoButton("借书", { clicks++ })
                    YoyoButton("已借满", { clicks += 100 }, enabled = false)
                }
            }
        }
        compose.onNodeWithText("借书").assertIsDisplayed().performClick()
        compose.onNodeWithText("已借满").assertIsNotEnabled().performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun chipReportsSelection() {
        compose.setContent {
            YoyoTheme(ThemeMode.LIGHT) {
                var on by remember { mutableStateOf(false) }
                YoyoChip("只看可借", on, { on = !on })
            }
        }
        compose.onNodeWithText("只看可借").assertIsNotSelected().performClick()
        compose.onNodeWithText("只看可借").assertIsSelected()
    }

    @Test
    fun textFieldAcceptsInput() {
        var value = ""
        compose.setContent {
            YoyoTheme {
                var text by remember { mutableStateOf("") }
                YoyoTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        value = it
                    },
                    label = "要提醒什么？",
                )
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("交作业")
        compose.runOnIdle { assertEquals("交作业", value) }
    }

    @Test
    fun dialogConfirms() {
        var confirmed = false
        compose.setContent {
            YoyoTheme {
                YoyoDialog("确认借阅？", onDismiss = {}, confirmText = "确认", onConfirm = { confirmed = true }, dismissText = "取消")
            }
        }
        compose.onNodeWithText("确认借阅？").assertIsDisplayed()
        compose.onNodeWithText("确认").performClick()
        compose.runOnIdle { assertEquals(true, confirmed) }
    }
}
