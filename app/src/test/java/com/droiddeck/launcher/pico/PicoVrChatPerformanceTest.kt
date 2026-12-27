package com.droiddeck.launcher.pico

import android.app.Application
import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PicoVrChatPerformanceTest {
    private val now = 5_000_000_000L
    private fun scene() = JSONObject().put("valid", true).put("frames",32).put("monotonicNs",now - 20_000_000L)
    private fun perf() = JSONObject()
        .put("runSubmits",36).put("runElapsedNs",2_000_000_000L)
        .put("runSamples",90).put("shown",84).put("repeatPresents",18)
        .put("runSceneGpuMs",22.4).put("runGpuSamples",12).put("runAppCpuMs",17.5).put("runCpuSamples",36)
        .put("monotonicNs",now - 110_000_000L)

    @Test fun onlyNewSubmissionsCountAndMissingDataRemainsUnknown() {
        val data = PicoVrChatPerformance.parse(scene(), perf(), now)!!
        assertEquals(18.0, data.submits!!, 0.001)
        assertEquals(22.4, data.gpu!!, 0.001)
        assertEquals(17.5, data.cpu!!, 0.001)
        val unavailable = perf().put("runSubmits",JSONObject.NULL).put("runGpuSamples",0).put("runAppCpuMs",0)
        val missing = PicoVrChatPerformance.parse(scene(),unavailable,now)!!
        assertNull(missing.submits)
        assertNull(missing.gpu)
        assertNull(missing.cpu)
    }

    @Test fun invalidOrStaleMeasurementsAreNotDisplayed() {
        val scenes = listOf(scene().put("valid",false),scene().put("frames",0),
            scene().put("monotonicNs",now + 1),scene().put("monotonicNs",now - 500_000_001L))
        for (s in scenes) assertNull(PicoVrChatPerformance.parse(s,perf(),now))
        val stats = listOf(perf().put("runElapsedNs",999_999_999L),perf().put("monotonicNs",now + 1),
            perf().put("monotonicNs",now - 2_000_000_000L),perf().put("runSamples",0))
        for (p in stats) assertNull(PicoVrChatPerformance.parse(scene(),p,now))
    }

    @Test fun aFrozenCounterIsNotAnEstimateOfSubmissionRate() {
        val frozen = perf().put("submits", JSONObject.NULL).put("runShown", 24)
        val data = PicoVrChatPerformance.parse(scene(), frozen, now)!!
        assertNull(data.submits)
        assertNull(data.cpu)
        assertEquals(12.0, data.shown!!, 0.001)
        assertEquals(22.4, data.gpu!!, 0.001)
        for (count in listOf(0, -1, "42", 4.2, JSONObject.NULL)) {
            val candidate = perf().put("runSubmits", count)
            assertNull(PicoVrChatPerformance.parse(scene(), candidate, now)!!.submits)
        }
    }

    @Test fun reportsFromAnEarlierRunAreRejected() {
        val first = scene().put("monotonicNs", now - 500_000_000L)
        assertNull(PicoVrChatPerformance.parse(first, perf().put("monotonicNs", now - 600_000_000L), now))
        assertNull(PicoVrChatPerformance.parse(scene(), perf().put("monotonicNs", now), now))
        assertNull(PicoVrChatPerformance.parse(scene(), perf().put("runShown", 33), now))
        assertNull(PicoVrChatPerformance.parse(scene(), perf().put("runShown", 10).put("runSamples", 9), now))
        assertNull(PicoVrChatPerformance.parse(scene(), perf().put("runElapsedNs", now), now))
    }

    @Test fun onlyDistinctPresentedFramesAreDisplayedWhenTheSubmissionCounterIsMissing() {
        val counts = perf().put("runSubmits", JSONObject.NULL).put("runShown", 24)
            .put("repeatPresents", 700).put("reprojected", 500).put("motionFrames", 9)
        val data = PicoVrChatPerformance.parse(scene(), counts, now)!!
        assertEquals(12.0, data.shown!!, 0.001)
        assertNull(data.submits)
        assertNull(data.cpu)
        assertNull(PicoVrChatPerformance.parse(scene(), counts.put("runShown", 0), now)!!.shown)
    }

    @Test fun realElapsedIncludesTimeoutsAndApplicationGpuIsSeparateFromSceneGpu() {
        val counters = perf().put("runSubmits", 8).put("runShown", 8).put("runSamples", 8)
            .put("runSceneGpuMs", 12.5).put("runGpuSamples", 8)
            .put("runAppGpuMs", 18.75).put("runAppGpuSamples", 8)
            .put("runTimeouts", 4).put("runTimeoutPresents", 62)
        val data = PicoVrChatPerformance.parse(scene(), counters, now)!!
        assertEquals(4.0, data.submits!!, 0.001)
        assertEquals(12.5, data.gpu!!, 0.001)
        assertEquals(18.75, data.appGpu!!, 0.001)
        assertEquals(4L, data.timeouts)
        assertEquals(62L, data.timeoutPresents)
        counters.put("runGpuSamples", 0)
        val noScene = PicoVrChatPerformance.parse(scene(), counters, now)!!
        assertNull(noScene.gpu)
        assertEquals(18.75, noScene.appGpu!!, 0.001)
    }

    @Test fun unavailableApplicationTimingDoesNotReplaceSceneGpu() {
        val old = PicoVrChatPerformance.parse(scene(), perf(), now)!!
        assertNull(old.appGpu)
        assertNull(old.timeouts)
        assertNull(old.timeoutPresents)
        for (count in listOf(0, 37, -1, "2", JSONObject.NULL)) {
            val p = perf().put("runAppGpuMs", 11.0).put("runAppGpuSamples", count)
            val data = PicoVrChatPerformance.parse(scene(), p, now)!!
            assertNull(data.appGpu)
            assertEquals(22.4, data.gpu!!, 0.001)
        }
        val stale = perf().put("submits", JSONObject.NULL)
            .put("runAppGpuMs", 11.0).put("runAppGpuSamples", 36)
            .put("runTimeouts", JSONObject.NULL).put("runTimeoutPresents", -1)
        val missing = PicoVrChatPerformance.parse(scene(), stale, now)!!
        assertNull(missing.appGpu)
        assertNull(missing.timeouts)
        assertNull(missing.timeoutPresents)
    }

    @Test fun turningOffOrInvalidScaleRemovesRequests() {
        val dir = Files.createTempDirectory("vrc-perf").toFile()
        val scale = File(dir,"droiddeck-vrc-scale")
        val monitor = File(dir,"droiddeck-vrc-perf")
        try {
            PicoVrChatPerformance.publish(dir,60,true,comparing = true)
            assertEquals("trial\n", monitor.readText())
            PicoVrChatPerformance.publish(dir,60,true)
            assertEquals("1\n", monitor.readText())
            assertEquals("60\n",scale.readText())
            assertTrue(monitor.exists())
            PicoVrChatPerformance.publish(dir,88,false)
            assertFalse(scale.exists())
            assertFalse(monitor.exists())
            PicoVrChatPerformance.publish(dir,75,false)
            PicoVrChatPerformance.publish(dir,0,false)
            assertFalse(scale.exists())
        } finally {
            scale.delete()
            monitor.delete()
            dir.delete()
        }
    }
}
