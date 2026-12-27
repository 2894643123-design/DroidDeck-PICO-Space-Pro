package com.droiddeck.launcher.pico

import android.app.Application
import android.os.PowerManager
import com.droiddeck.launcher.core.WirelessAdbFix
import com.droiddeck.launcher.session.SessionPhase
import com.droiddeck.launcher.session.SessionState
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PicoProcessBudgetTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val budget get() = PicoProcessBudget
    private val file get() = File(app.noBackupFilesDir, "pico-child-limit")

    @Before fun idle() {
        ShadowBuild.setManufacturer("ByteDance")
        ShadowBuild.setModel("B3110")
        SessionState.running = false
        SessionState.phase = SessionPhase.IDLE
        budget.status.value = PicoProcessBudget.Status()
    }

    @Test fun autoOnSpaceProNeverClaims64WithoutLocalPairing() {
        budget.recoverIfIdle(app)
        assertEquals(PicoBudgetMode.AUTO, budget.status.value.mode)
        assertFalse(WirelessAdbFix.hasPairedLoopback(app))
        budget.begin(app, 7) { true }
        assertFalse(budget.status.value.active)
        assertFalse(budget.status.value.pending)
        assertTrue(budget.status.value.message.contains("未完成本机配对"))
        budget.end(app, 7)
        assertFalse(file.exists())
        assertFalse(File(app.noBackupFilesDir, "wireless-adb-key.pem").exists())
    }

    @Test fun spaceProPairingIsReusableByDroidDeckAndRemainsLocal() {
        val dir = app.noBackupFilesDir
        File(dir, "wireless-adb-key.pem").writeText("fixture")
        File(dir, "wireless-adb-cert.pem").writeText("fixture")
        File(dir, "wireless-adb-host.txt").writeText("127.0.0.1")
        File(dir, "wireless-adb-connection.txt").writeText("127.0.0.1\n39009")
        assertTrue(WirelessAdbFix.hasPairedLoopback(app))
        assertTrue(WirelessAdbFix.hasSavedPairing(app))
        assertTrue(WirelessAdbFix.savedPairingIsLocal(app))
        assertEquals("127.0.0.1:39009", WirelessAdbFix.savedConnectionAddress(app))
        File(dir, "wireless-adb-host.txt").writeText("203.0.113.10")
        assertTrue(WirelessAdbFix.hasSavedPairing(app))
        assertFalse(WirelessAdbFix.hasPairedLoopback(app))
        assertFalse(WirelessAdbFix.savedPairingIsLocal(app))
    }

    @Test fun userCanKeepTheSystemValueAcrossRestarts() {
        budget.select(app, PicoBudgetMode.SYSTEM)
        budget.status.value = PicoProcessBudget.Status()
        budget.recoverIfIdle(app)
        assertEquals(PicoBudgetMode.SYSTEM, budget.status.value.mode)
        budget.begin(app, 8) { true }
        assertEquals(PicoProcessBudget.Status(), budget.status.value)
        assertFalse(file.exists())
    }

    @Test fun existingJournalSurvivesDisconnectionAndColdStart() {
        file.writeText("null")
        budget.recoverIfIdle(app)
        assertTrue(budget.status.value.pending)
        budget.begin(app, 9) { true }
        assertFalse(budget.status.value.active)
        assertTrue(budget.status.value.pending)
        budget.end(app, 8)
        budget.end(app, 9)
        assertEquals("null", file.readText())
        assertTrue(budget.status.value.pending)
    }

    @Test fun otherModelsKeepSystemDefaultsAndNeverDisableMonitoringDuringSetup() {
        assertEquals(PicoBudgetMode.SYSTEM, PicoBudgetMode.saved(false, true))
        assertEquals(PicoBudgetMode.SYSTEM, PicoBudgetMode.saved(true, false))
        assertTrue(runCatching { WirelessAdbFix.setUsingSavedPairing(app, false) }.exceptionOrNull()
            ?.message?.contains("保留进程监控") == true)
        assertFalse(file.exists())
    }

    @Test fun noChangesWhileStopping() {
        SessionState.phase = SessionPhase.STOPPING
        try {
            budget.select(app, PicoBudgetMode.SYSTEM)
            assertTrue(PicoFeatures.prefs(app).all.isEmpty())
            assertFalse(file.exists())
        } finally {
            SessionState.phase = SessionPhase.IDLE
        }
    }

    @Test fun lowMemoryOrSevereHeatBlocksARaiseOnly() {
        val cool = PicoHeadroom(1024L * 1024 * 1024, 512L * 1024 * 1024, false, PowerManager.THERMAL_STATUS_NONE)
        assertNull(cool.issue)
        assertNotNull(cool.copy(lowMemory = true).issue)
        assertNotNull(cool.copy(available = cool.threshold).issue)
        assertNull(cool.copy(thermal = PowerManager.THERMAL_STATUS_MODERATE).issue)
        assertNotNull(cool.copy(thermal = PowerManager.THERMAL_STATUS_SEVERE).issue)
        assertNotNull(cool.copy(thermal = PowerManager.THERMAL_STATUS_CRITICAL).issue)
    }
}
