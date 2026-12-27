package com.droiddeck.launcher.pico

import android.app.Application
import com.droiddeck.launcher.session.SessionPrefs
import com.wireguard.crypto.KeyPair
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], application=Application::class)
class PicoSettingsTest {
    @Test fun headsetKeepsSteamOpenUnlessExplicitlyChanged() {
        val app = RuntimeEnvironment.getApplication()
        ShadowBuild.setManufacturer("Other")
        ShadowBuild.setModel("Android")
        assertTrue(SessionPrefs.returnAfterGame(app))
        ShadowBuild.setManufacturer("ByteDance")
        ShadowBuild.setModel("B3110")
        assertFalse(SessionPrefs.returnAfterGame(app))
        SessionPrefs.setReturnAfterGame(app,true)
        assertTrue(SessionPrefs.returnAfterGame(app))
        SessionPrefs.setReturnAfterGame(app,false)
        assertFalse(SessionPrefs.returnAfterGame(app))
    }

    @Test fun freshInstallIsPrivateAndUsesXbox() {
        val app = RuntimeEnvironment.getApplication()
        assertFalse(PicoFeatures.automaticUpdates(app))
        assertEquals(0,PicoFeatures.options(app,true))
        assertEquals(0,PicoFeatures.options(app,false))
        assertEquals(SessionPrefs.CONTROLLER_XBOX360,SessionPrefs.steamController(app))
        assertFalse(PicoFeatures.prefs(app).getBoolean("stereo",false))
        assertFalse(PicoNetwork.status.value.connected)
        PicoFeatures.prefs(app).edit().putBoolean("bodyOsc",true).putBoolean("extraJoints",true).commit()
        assertEquals(PicoFeatures.SEND_BODY or PicoFeatures.MORE_JOINTS,PicoFeatures.options(app,false))
        assertEquals(0,PicoFeatures.options(app,true))
    }

    @Test fun legacyVrsSwitchCannotReadGazeOrEnableSteamVrEyeSharing() {
        val app = RuntimeEnvironment.getApplication()
        org.robolectric.shadows.ShadowBuild.setBrand("PICO")
        PicoFeatures.prefs(app).edit().putBoolean("localVrsEye", true)
            .putBoolean("vrChatCompositeVrs", true).putBoolean("vrChatCompositeVrsGaze", true).commit()
        assertEquals(0, PicoFeatures.options(app, false))
        org.robolectric.Shadows.shadowOf(app).grantPermissions(PicoFeatures.EYES)
        assertEquals(0, PicoFeatures.options(app, false))
        assertEquals(0, PicoFeatures.options(app, true))
        PicoFeatures.prefs(app).edit().putBoolean("steamVrEye", true).putBoolean("wideFocus", true).commit()
        assertEquals(PicoFeatures.STEAMVR_EYE, PicoFeatures.options(app, false))
        assertEquals(PicoFeatures.FOVEATE, PicoFeatures.options(app, true))
        PicoFeatures.prefs(app).edit().putBoolean("vrFocus", true).commit()
        assertEquals(PicoFeatures.STEAMVR_EYE or PicoFeatures.FOVEATE, PicoFeatures.options(app, false))
    }

    @Test fun importedTunnelCannotRouteAnotherApp() {
        val testInterface = KeyPair()
        val testPeer = KeyPair()
        val conf = """
            [Interface]
            PrivateKey = ${testInterface.privateKey.toBase64()}
            Address = 10.43.0.2/32
            ExcludedApplications = example.other
            DNS = 192.0.2.1
            [Peer]
            PublicKey = ${testPeer.publicKey.toBase64()}
            AllowedIPs = 0.0.0.0/0, ::/0
            Endpoint = 192.0.2.7:51820
        """.trimIndent()
        val scoped = PicoNetwork.scoped(conf.byteInputStream(),"io.github.droiddeckspace.pico")
        assertEquals(setOf("io.github.droiddeckspace.pico"), scoped.`interface`.includedApplications.toSet())
        assertTrue(scoped.`interface`.excludedApplications.isEmpty())
        assertEquals(1,scoped.peers.size)
        assertFalse(PicoNetwork.status.value.connected)
    }

    @Test fun rejectsOversizeAndEmptyConfig() {
        for (size in listOf(0,65537)) assertThrows(IllegalArgumentException::class.java) {
            PicoNetwork.scoped(ByteArray(size).inputStream(),"app.invalid")
        }
    }
}
