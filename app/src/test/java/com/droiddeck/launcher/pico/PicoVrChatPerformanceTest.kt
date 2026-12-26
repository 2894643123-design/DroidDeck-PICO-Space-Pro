package com.droiddeck.launcher.pico

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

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

    @Test fun turningOffOrInvalidScaleRemovesRequests() {
        val dir = Files.createTempDirectory("vrc-perf").toFile()
        val scale = File(dir,"droiddeck-vrc-scale")
        val monitor = File(dir,"droiddeck-vrc-perf")
        try {
            PicoVrChatPerformance.publish(dir,60,true)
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
