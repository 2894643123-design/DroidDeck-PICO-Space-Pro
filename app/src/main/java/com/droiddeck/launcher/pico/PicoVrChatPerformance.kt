package com.droiddeck.launcher.pico

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

internal object PicoVrChatPerformance {
    const val KEY = "vrChatResolutionScale"
    const val MONITOR = "vrChatFrameStats"
    const val AUTO = 0
    const val DEFAULT_MONITOR = true
    val choices = listOf(AUTO, 75, 60, 45)
    fun scale(value: Int) = value.takeIf { it in choices } ?: AUTO

    data class Report(val submits: Double?, val gpu: Double?, val cpu: Double?, val seconds: Double)
    val last = MutableStateFlow<Report?>(null)

    fun parse(scene: JSONObject, perf: JSONObject, nowNs: Long): Report? {
        val time = perf.optLong("monotonicNs")
        val active = scene.optLong("monotonicNs")
        if (!scene.optBoolean("valid") || scene.optLong("frames") <= 0 ||
            active <= 0 || time <= 0 || nowNs-active !in 0L..500_000_000L ||
            nowNs-time !in 0L until 2_000_000_000L) return null
        val elapsed = perf.optLong("runElapsedNs")
        if (elapsed !in 1_000_000_000L..86_400_000_000_000L || perf.optLong("runSamples") <= 0) return null
        val seconds = elapsed / 1e9
        fun ms(key: String, samples: String) = perf.optDouble(key)
            .takeIf { it.isFinite() && it > 0 && it < 60000 && perf.optLong(samples) > 0 }
        val rate = perf.optLong("runSubmits", -1).takeIf { it >= 0 }?.let { it / seconds }
            ?.takeIf { it in 0.0..1000.0 }
        return Report(rate, ms("runSceneGpuMs","runGpuSamples"), ms("runAppCpuMs","runCpuSamples"),seconds)
    }

    fun publish(context: Context) {
        last.value = null
        val prefs = PicoFeatures.prefs(context)
        val testScale = choices.firstOrNull { PicoSessionChecks.enabled(context,"DD_PICO_VRC_SCALE=$it") }
        val request = testScale ?: scale(prefs.getInt(KEY,AUTO))
        val dir = File(context.filesDir, ".wayland-rt")
        runCatching {
            check(dir.isDirectory || dir.mkdirs())
            publish(dir, request, prefs.getBoolean(MONITOR, DEFAULT_MONITOR))
        }.onFailure { android.util.Log.w("DroidDeckPico", "VRChat performance settings unavailable") }
    }

    fun publish(dir: File, request: Int, monitor: Boolean) {
        val scaleFile = File(dir,"droiddeck-vrc-scale")
        val statsFile = File(dir,"droiddeck-vrc-perf")
        if (scale(request) == AUTO) check(!scaleFile.exists() || scaleFile.delete())
        else scaleFile.writeText("$request\n")
        if (monitor) statsFile.writeText("1\n") else check(!statsFile.exists() || statsFile.delete())
    }

    fun sample(context: Context) {
        val dir = File(context.filesDir,".wayland-rt/droiddeck-steamvr")
        if (!File(dir,"active").isFile || !File(context.filesDir, ".wayland-rt/droiddeck-vrc-perf").isFile) return
        val stats = File(dir, "vrc-perf.json")
        if (stats.length() !in 1L..1024L) return
        val reading = runCatching {
            val perf = JSONObject(stats.bufferedReader().use { it.readLine()?.take(1024).orEmpty() })
            val sceneFile = File(dir,"vrc-scene.json")
            if (sceneFile.length() !in 1L..128L) return
            val scene = JSONObject(sceneFile.bufferedReader().use { it.readLine()?.take(128).orEmpty() })
            parse(scene, perf, System.nanoTime())
        }.getOrNull() ?: return
        last.value = reading
    }
}
