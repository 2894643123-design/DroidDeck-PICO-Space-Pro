package com.droiddeck.launcher.pico

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.droiddeck.launcher.session.SessionPrefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w1100dp-h720dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicoMicrophoneTest {
    @get:Rule val screen = createAndroidComposeRule<PicoHubActivity>()

    @Test
    fun microphoneIsOptInAndUsesSessionPreference() {
        screen.runOnIdle {
            val host = screen.activity
            shadowOf(host.application).grantPermissions(Manifest.permission.RECORD_AUDIO)
            assertFalse(SessionPrefs.micEnabled(host))
            host.setHeadsetMicrophone(true)
            assertTrue(SessionPrefs.micEnabled(host))
            host.setHeadsetMicrophone(false)
            assertFalse(SessionPrefs.micEnabled(host))
        }
        screen.onNodeWithText("启用头显麦克风").performScrollTo().assertExists()
    }
}