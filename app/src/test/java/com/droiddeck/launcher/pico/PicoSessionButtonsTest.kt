package com.droiddeck.launcher.pico

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import com.droiddeck.launcher.gpu.SteamVr
import com.droiddeck.launcher.ui.createRobolectricComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w1100dp-h720dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicoSessionButtonsTest {
    @get:Rule val screen = createRobolectricComposeRule()

    @Test
    fun menuIsCollapsedUntilTappedAndClosesAfterSteamVrAction() {
        val actions = mutableListOf<String>()
        var expanded = false
        screen.setContent {
            MaterialTheme {
                PicoSessionButtons(null, true, SteamVr.Status.READY,
                    vr = { actions.add(it) }, cinema = {}, expanded = { expanded = it })
            }
        }
        screen.onNodeWithContentDescription("展开游戏快捷菜单").assertIsDisplayed()
        screen.onNodeWithText("双手柄大屏").assertDoesNotExist()
        screen.onNodeWithText("Xbox 补键").assertDoesNotExist()
        screen.onNodeWithText("进入 SteamVR").assertDoesNotExist()
        screen.runOnIdle { assertFalse(expanded) }

        screen.onNodeWithContentDescription("展开游戏快捷菜单").performClick()
        screen.onNodeWithText("双手柄大屏").assertIsDisplayed()
        screen.onNodeWithText("Xbox 补键").assertIsDisplayed()
        screen.onNodeWithText("进入 SteamVR").assertIsDisplayed()
        screen.runOnIdle { assertTrue(expanded) }
        screen.onNodeWithContentDescription("收起游戏快捷菜单").performClick()
        screen.onNodeWithText("进入 SteamVR").assertDoesNotExist()
        screen.runOnIdle { assertFalse(expanded) }

        screen.onNodeWithContentDescription("展开游戏快捷菜单").performClick()
        screen.onNodeWithText("进入 SteamVR").performClick()
        screen.onNodeWithContentDescription("展开游戏快捷菜单").assertIsDisplayed()
        screen.onNodeWithText("进入 SteamVR").assertDoesNotExist()
        screen.runOnIdle {
            assertEquals(listOf("start"), actions)
            assertFalse(expanded)
        }
    }
}