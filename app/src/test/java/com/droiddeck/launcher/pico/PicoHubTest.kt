package com.droiddeck.launcher.pico

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicoHubTest {
    @get:Rule val screen = createAndroidComposeRule<PicoHubActivity>()

    @Test @Config(qualifiers = "zh-rCN-w411dp-h850dp-port")
    fun narrowHomeAlwaysShowsLaunchAndBothImportPaths() {
        screen.onNodeWithText("双手柄大屏").assertIsDisplayed().assertIsNotEnabled()
        screen.onNodeWithText("普通窗口").assertIsDisplayed().assertIsNotEnabled()
        screen.onNodeWithText("组件安装").performClick()
        screen.onNodeWithText("自主导入").assertIsDisplayed()
        screen.onNodeWithText("选择本地安装包").assertExists()
        screen.onNodeWithText("扫描下载目录和应用目录").assertExists()
        screen.onNodeWithText("一键补齐组件和 Steam").performScrollTo().assertIsDisplayed()
        screen.onNodeWithText("自动更新").performScrollTo().assertIsDisplayed()
    }

    @Test @Config(qualifiers = "zh-rCN-w411dp-h850dp-port")
    fun spaceProPresetSavesBothControllersInOneClick() {
        ShadowBuild.setManufacturer("ByteDance")
        ShadowBuild.setModel("B3110")
        screen.onNodeWithText("空间与手柄").performClick()
        val preset = screen.onNodeWithText("PSP 预设")
        preset.performScrollTo().assertIsDisplayed().assertIsSelected()
        screen.onNodeWithText("原始握持点").performClick()
        preset.assertIsNotSelected().performClick()
        preset.assertIsSelected()
        screen.onNodeWithText("PSP 预设已启用").assertExists()
        org.junit.Assert.assertEquals(PicoControllerAlignment.psp, PicoControllerAlignment.read(screen.activity))
        screen.onNodeWithText("原始握持点").performClick()
        preset.assertIsNotSelected()
        org.junit.Assert.assertArrayEquals(IntArray(12), PicoControllerAlignment.nativeValues(screen.activity))
        screen.onNodeWithText("45%").performScrollTo().assertIsSelected()
        screen.onNodeWithText("1280×1200 + 轻量输出").performScrollTo().assertIsSelected()
        screen.onNodeWithText("组件安装").performClick()
        screen.onNodeWithText("自动择优").performScrollTo().assertIsSelected()
        screen.onNodeWithText("Akamai").performScrollTo().performClick().assertIsSelected()
        screen.onNodeWithText("检测下载线路").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        screen.onNodeWithText("自动择优").performScrollTo().performClick().assertIsSelected()
    }

    @Test @Config(qualifiers = "zh-rCN-w1100dp-h720dp-land")
    fun headsetPanelsExposeStereoHandsAndVpn() {
        screen.onNodeWithText("双手柄大屏").assertIsDisplayed()
        screen.onNodeWithText("普通窗口").assertIsDisplayed()
        screen.onNodeWithText("空间与手柄").performClick()
        screen.onNodeWithText("手势和手指骨骼").assertIsDisplayed()
        screen.onNodeWithText("2D 转 3D").performClick()
        screen.onNodeWithText("立体强度").assertExists()
        screen.onNodeWithText("网络").performClick()
        screen.onNodeWithText("Clash VPN").assertIsDisplayed()
        screen.onNodeWithText("连接 VPN").assertIsNotEnabled()
        screen.waitUntil(timeoutMillis = 5000) {
            !PicoClash.status.value.busy
        }
        screen.onNodeWithText("从 URL 导入订阅").performClick()
        screen.onNodeWithText("导入 Clash 订阅").assertIsDisplayed()
        screen.onNodeWithText("下载并导入").assertIsNotEnabled()
        screen.onNodeWithText("订阅 URL").performTextInput("https://example.test/config?token=mock")
        screen.onNodeWithText("下载并导入").assertIsEnabled()
        screen.onNodeWithText("取消").performClick()
        screen.onNodeWithText("连接 VPN").assertIsNotEnabled()
    }
}
