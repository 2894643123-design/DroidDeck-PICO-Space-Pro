package com.droiddeck.launcher.pico

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PicoSteamVrLivenessTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var files: File
    private lateinit var active: File
    private lateinit var focus: File
    private lateinit var proc: File
    private lateinit var status: File
    private val data = "{\"serverPid\":312,\"scenePid\":0,\"dashboard\":true}\n"
    private val ok = "Name:\tvrserver\nUmask:\t0077\nState:\tS (sleeping)\nTgid:\t312\nUid:\t10156\t10156\t10156\t10156\n"

    @Before fun setUp() {
        files = folder.newFolder("app")
        val dir = File(files, ".wayland-rt/droiddeck-steamvr")
        check(dir.mkdirs())
        active = File(dir, "active").apply { writeText("") }
        focus = File(dir, "scene-focus.json").apply { writeText(data) }
        proc = folder.newFolder("fake-proc")
        status = File(proc, "312/status").apply { check(parentFile!!.mkdirs()); writeText(ok) }
    }

    private fun live() = PicoSteamVrLiveness.confirmed(files, 10156, proc)

    @Test fun keepsCheckingDuringDashboardOrSceneWithoutReadingGameProcess() {
        assertTrue(live())
        focus.writeText("{\"serverPid\":312,\"scenePid\":875,\"dashboard\":false}\n")
        for (state in "RSDTtI") {
            status.writeText(ok.replace("S (sleeping)", "$state (test)"))
            assertTrue(live())
        }
        assertTrue(status.delete())
        assertFalse(live())
    }

    @Test fun rejectsZombieOtherUidOtherTaskOrWrongRuntime() {
        assertFalse(PicoSteamVrLiveness.confirmed(files, 1000, proc))
        for (record in listOf(ok.replace("S (sleeping)", "Z (zombie)"),
            ok.replace("S (sleeping)", "X (dead)"), ok.replace("312", "313"),
            ok.replace("vrserver", "vrmonitor"), ok.replace("vrserver", "vrserver-extra"),
            ok.substringBefore("Uid"), "")) {
            status.writeText(record)
            assertFalse(live())
        }
    }

    @Test fun fallsBackWhenDriverOutputIsMissingMalformedOrStale() {
        for (record in listOf("", data + data, data.replace("312", "-1"),
            data.replace("312", "0"), data.replace("312", "../312"),
            data.replace("312", "1".repeat(200)), data.replace("true", "1"))) {
            focus.writeText(record)
            assertFalse(live())
        }
        focus.writeText(data)
        check(focus.setLastModified(active.lastModified() - 3000))
        assertFalse(live())
        assertTrue(focus.delete())
        assertFalse(live())
        focus.writeText(data)
        assertTrue(live())
        active.writeText("bad")
        assertFalse(live())
        assertTrue(active.delete())
        assertFalse(live())
    }

    @Test fun rejectsSymbolicReference() {
        val other = File(files, "dummy").apply { writeText(data) }
        check(focus.delete())
        assumeTrue(runCatching { Files.createSymbolicLink(focus.toPath(), other.toPath()) }.isSuccess)
        assertFalse(live())
    }
}
