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
        assertFalse(PicoVrChatPerformance.publish(app))
        val rt = File(app.filesDir, ".wayland-rt")
        assertEquals("light-1280x1200\n", File(rt, "droiddeck-pico-render-target").readText())
        assertEquals("45\n", File(rt, "droiddeck-vrc-scale").readText())
        assertFalse(File(rt, "droiddeck-vrc-perf").exists())
        assertFalse(File(rt, "droiddeck-vrc-vrs").exists())
        assertEquals(0, PicoFeatures.options(app, false))
        assertFalse(PicoFeatures.automaticUpdates(app))
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun leanStartIsLocalToSpaceProVrSessions() {
        fun launch(steamVr: Boolean, game: String? = null, steam: Boolean = true) =
            PicoLinuxSlim.environment(app, steam, steamVr, game)
        val normal = listOf("DD_PICO_MANAGED_BUS=1")
        val lean = normal + listOf("DD_XWAYLAND_COUNT=1", "DD_PICO_NO_STEAM_VIDEO_CAPTURE=1",
            "DD_PICO_NO_STEAM_PINYIN=1", "DD_LAUNCHER_CORES=0", "DD_PICO_LEAN_VR=1")
        assertEquals(lean, launch(true))
        assertEquals(lean, launch(false, "250820"))
        assertEquals(lean, launch(false, "438100"))
        assertEquals(normal, launch(false))
        assertEquals(normal, launch(false, "250900"))
        assertEquals(emptyList<String>(), launch(true, "438100", steam = false))
        assertTrue(prefs.all.isEmpty())
        prefs.edit().putBoolean(PicoLinuxSlim.ONE_XWAYLAND, true)
            .putBoolean(PicoLinuxSlim.DISABLE_CAPTURE, true).apply()
        assertEquals(lean, launch(true))
        prefs.edit().putBoolean(PicoLinuxSlim.LEAN_VR, false).apply()
        assertEquals(launch(false), launch(true))
        assertEquals(lean.take(3), launch(false, "438100"))
        prefs.edit().putBoolean(PicoLinuxSlim.HIDE_VR_DASHBOARD, true).apply()
        assertEquals(lean.take(3) + listOf("DD_PICO_SLIM_VR=1", "DD_PICO_KEEP_VR_MONITOR=1"), launch(true))
        prefs.edit().clear().apply()
        ShadowBuild.setManufacturer("PICO")
        ShadowBuild.setModel("Other PICO")
        assertEquals(normal, launch(true))
        prefs.edit().putBoolean(PicoLinuxSlim.LEAN_VR, true).apply()
        assertEquals(normal, launch(false, "438100"))
    }

    @Test fun explicitZeroOffAndAutoSurviveReread() {
        prefs.edit().putBoolean("align.enabled", false)
            .putInt(PicoSteamVrRenderTarget.KEY, 0).putInt(PicoVrChatPerformance.KEY, 0)
            .putBoolean(PicoVrChatPerformance.MONITOR, true).apply()
        assertArrayEquals(IntArray(12), PicoControllerAlignment.nativeValues(app))
        assertEquals(PicoSteamVrRenderTarget.REDUCED, PicoSteamVrRenderTarget.requested(app))
        assertEquals(PicoVrChatPerformance.AUTO, PicoVrChatPerformance.requested(app))
        shadowOf(app).grantPermissions(PicoFeatures.EYES)
        assertTrue(PicoVrChatPerformance.publish(app))
        assertEquals("1\n", File(app.filesDir, ".wayland-rt/droiddeck-vrc-perf").readText())
        assertFalse(File(app.filesDir, ".wayland-rt/droiddeck-vrc-scale").exists())
    }

    @Test fun upgradeClearsStaleObserverRequestsWithoutLosingExplicitScaleOrTracking() {
        val rt = File(app.filesDir, ".wayland-rt").apply { mkdirs() }
        val legacy = File(rt, "droiddeck-vrc-vrs").apply { writeText("1\n") }
        val monitor = File(rt, "droiddeck-vrc-perf").apply { writeText("1\n") }
        prefs.edit().putInt(PicoVrChatPerformance.KEY, 60)
            .putBoolean("vrChatCompositeVrs", true).putBoolean("vrChatCompositeVrsGaze", true)
            .putBoolean("localVrsEye", true).putBoolean("steamVrEye", true).apply()
        shadowOf(app).grantPermissions(PicoFeatures.EYES)
        assertFalse(PicoVrChatPerformance.publish(app))
        assertFalse(legacy.exists())
        assertFalse(monitor.exists())
        assertEquals("60\n", File(rt, "droiddeck-vrc-scale").readText())
        assertEquals(PicoFeatures.STEAMVR_EYE, PicoFeatures.options(app, false))
        assertTrue(PicoVrChatPerformance.publish(app, comparing = true))
        assertEquals("trial\n", monitor.readText())
        assertFalse(PicoVrChatPerformance.publish(app))
        assertFalse(monitor.exists())
        assertFalse(prefs.contains(PicoVrChatPerformance.MONITOR))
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
