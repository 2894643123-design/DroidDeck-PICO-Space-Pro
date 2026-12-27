package com.droiddeck.launcher.pico

import android.app.Application
import com.droiddeck.launcher.runtime.LinuxRuntime
import com.droiddeck.launcher.session.ProtonDefault
import com.droiddeck.launcher.session.SteamClientPrefetch
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PicoSpaceProInstallTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = PicoFeatures.prefs(app)
    private val games get() = File(LinuxRuntime.rootDir(app), "root/.local/share/droiddeck-compat/games.json")

    @Before fun headset() {
        ShadowBuild.setManufacturer("ByteDance")
        ShadowBuild.setModel("B3110")
        shadowOf(app).denyPermissions(PicoFeatures.EYES, PicoFeatures.FACE, PicoFeatures.HANDS)
    }

    @Test fun noPreferencesNoOperatorAndNoEyeAccess() {
        assertTrue(prefs.all.isEmpty())
        assertArrayEquals(intArrayOf(17, -21, -45, -6, 0, 0, -17, -21, -45, -6, 0, 0),
            PicoControllerAlignment.nativeValues(app))
        val target = PicoSteamVrRenderTarget.requested(app)
        assertEquals(PicoSteamVrRenderTarget.LIGHT, target)
        assertTrue(PicoSteamVrRenderTarget.publish(app, target))
        PicoVrChatPerformance.publish(app)
        val rt = File(app.filesDir, ".wayland-rt")
        assertEquals("light-1280x1200\n", File(rt, "droiddeck-pico-render-target").readText())
        assertEquals("45\n", File(rt, "droiddeck-vrc-scale").readText())
        assertEquals("1\n", File(rt, "droiddeck-vrc-perf").readText())
        assertEquals(PicoVrChatVrs.FIXED_FLAG, PicoVrChatVrs.options(app))
        assertEquals(0, PicoFeatures.options(app, false))
        assertFalse(PicoFeatures.automaticUpdates(app))
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun explicitZeroOffAndAutoSurviveReread() {
        prefs.edit().putBoolean("align.enabled", false)
            .putInt(PicoSteamVrRenderTarget.KEY, 0).putInt(PicoVrChatPerformance.KEY, 0)
            .putBoolean(PicoVrChatVrs.ENABLED, false).apply()
        assertArrayEquals(IntArray(12), PicoControllerAlignment.nativeValues(app))
        assertEquals(PicoSteamVrRenderTarget.REDUCED, PicoSteamVrRenderTarget.requested(app))
        assertEquals(PicoVrChatPerformance.AUTO, PicoVrChatPerformance.requested(app))
        shadowOf(app).grantPermissions(PicoFeatures.EYES)
        assertEquals(0, PicoVrChatVrs.options(app))
        PicoVrChatPerformance.publish(app)
        assertFalse(File(app.filesDir, ".wayland-rt/droiddeck-vrc-scale").exists())
    }

    @Test fun partialCalibrationCannotAcquireValuesFromPreset() {
        prefs.edit().putInt("align.right.x", 21).apply()
        assertArrayEquals(IntArray(12), PicoControllerAlignment.nativeValues(app))
        prefs.edit().putBoolean("align.enabled", true).apply()
        assertArrayEquals(IntArray(12).apply { this[6] = 21 }, PicoControllerAlignment.nativeValues(app))
    }

    @Test fun otherDevicesRetainPreviousDefaults() {
        ShadowBuild.setManufacturer("PICO")
        ShadowBuild.setModel("Other PICO")
        assertArrayEquals(IntArray(12), PicoControllerAlignment.nativeValues(app))
        assertEquals(PicoSteamVrRenderTarget.REDUCED, PicoSteamVrRenderTarget.requested(app))
        assertEquals(PicoVrChatPerformance.AUTO, PicoVrChatPerformance.requested(app))
    }

    @Test fun clientRoutingIsGuestLocalAndDefaultsToAutomatic() {
        val root = LinuxRuntime.rootDir(app)
        val file = File(root, "root/.dd-pico-client-route")
        file.parentFile!!.mkdirs()
        PicoSteamRoute.publish(app, root)
        assertEquals("auto\n", file.readText())
        prefs.edit().putInt(PicoSteamRoute.KEY, 2).apply()
        PicoSteamRoute.publish(app, root)
        assertEquals("akamai\n", file.readText())
        prefs.edit().putInt(PicoSteamRoute.KEY, 927).apply()
        PicoSteamRoute.publish(app, root)
        assertEquals("auto\n", file.readText())
        assertEquals("Fastly", PicoSteamRoute.label("== STEP 12:00:01 Steam client route: fastly"))
        assertNull(PicoSteamRoute.label("Steam client route: elsewhere"))
        assertEquals(1, file.parentFile!!.listFiles()!!.size)
    }

    @Test fun measurementIgnoresMalformedDataAndDoesNotOverrideTheUser() {
        prefs.edit().putInt(PicoSteamRoute.KEY, 2).apply()
        val report = PicoSteamRoute.summary(sequenceOf(
            "bad", "DDP-ROUTE default 153005", "DDP-ROUTE fastly 1552000",
            "DDP-ROUTE default 9940000", "DDP-ROUTE other 5000999",
            "DDP-ROUTE akamai -3", "== STEP Steam client route: akamai", "DDP-FAIL range",
        ))
        assertEquals("本次最快 · Fastly（2/3 条有效）\nFastly 1.55 MB/s  ·  Steam 默认 153.0 KB/s", report)
        assertNull(PicoSteamRoute.summary(sequenceOf("DDP-ROUTE fastly 0", "DDP-ROUTE akamai 1234567890123")))
        assertEquals(2, PicoSteamRoute.choice(app))
        assertTrue(PicoSteamRoute.summary(sequenceOf("DDP-FAIL dns")).orEmpty().contains("域名"))
        assertTrue(PicoSteamRoute.summary(sequenceOf("DDP-FAIL range")).orEmpty().contains("时限"))
    }

    @Test fun bootableClientDoesNotNeedTheOptionalCacheStamp() {
        val home = File(LinuxRuntime.rootDir(app), "root")
        val client = File(home, ".local/share/Steam")
        val binary = File(client, "steamrtarm64/steam")
        val pkg = File(client, "package")
        binary.parentFile!!.mkdirs()
        pkg.mkdirs()
        assertTrue(SteamClientPrefetch.pending(app))
        File(pkg, "droiddeck-installed").writeText("1234")
        assertTrue(SteamClientPrefetch.pending(app))
        binary.writeText("#!/bin/sh\n")
        binary.setExecutable(true)
        assertTrue(binary.canExecute())
        assertFalse(SteamClientPrefetch.pending(app))
        val syncing = File(pkg, "droiddeck-syncing")
        syncing.writeText("1235")
        assertTrue(SteamClientPrefetch.pending(app))
        syncing.delete()
        val repair = File(home, ".dd-steam-repair")
        repair.createNewFile()
        assertTrue(SteamClientPrefetch.pending(app))
        repair.delete()
        assertFalse(SteamClientPrefetch.pending(app))
        ShadowBuild.setModel("other")
        assertTrue(SteamClientPrefetch.pending(app))
        File(pkg, "droiddeck-cached").writeText("1234")
        assertFalse(SteamClientPrefetch.pending(app))
    }

    @Test fun initialX64ChoiceSurvivesRepairButUserCanRestoreDefault() {
        PicoPackages.prepareVrChat(app)
        assertTrue(PicoPackages.selected(app))
        PicoPackages.prepareVrChat(app)
        assertEquals(setOf("438100"), ProtonDefault.gameChoices(app).keys)
        PicoPackages.restore(app)
        assertNull(ProtonDefault.gameChoice(app, "438100"))
        games.writeText("""{"version":1,"games":{}}""")
        PicoPackages.prepareVrChat(app)
        assertTrue(ProtonDefault.gameChoices(app).isEmpty())
    }

    @Test fun existingArmAndExplicitFollowDefaultRemainIntact() {
        games.parentFile!!.mkdirs()
        games.writeText("""{"version":1,"games":{"438100":{"valve":false,"dir":"ARM"},"250900":null}}""")
        val before = games.readText()
        PicoPackages.prepareVrChat(app)
        assertEquals(before, games.readText())
        assertFalse(ProtonDefault.requestGameIfAbsent(app, "250900", ProtonDefault.GameChoice(false, "test")))
        assertEquals(before, games.readText())
    }

    @Test fun corruptListIsNeverReplacedByAutoconfiguration() {
        games.parentFile!!.mkdirs()
        games.writeText("{")
        assertTrue(runCatching { PicoPackages.prepareVrChat(app) }.isFailure)
        assertEquals("{", games.readText())
    }

    @Test fun existingSteamInstallationCannotBeResetByImportingComponents() {
        games.parentFile!!.mkdirs()
        File(games.parentFile, "state.json").writeText("{}")
        PicoPackages.prepareVrChat(app)
        assertFalse(games.exists())
    }

    @Test fun protonInstallerPublishingGuestStateDuringFirstImportDoesNotSkipVrChat() {
        games.parentFile!!.mkdirs()
        File(games.parentFile, "state.json").writeText("{}")
        PicoPackages.prepareVrChat(app, newInstall = true)
        assertTrue(PicoPackages.selected(app))
        PicoPackages.restore(app)
        PicoPackages.prepareVrChat(app, newInstall = true)
        assertFalse(PicoPackages.selected(app))
    }
}
