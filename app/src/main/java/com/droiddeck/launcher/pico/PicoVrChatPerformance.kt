package com.droiddeck.launcher.pico

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

internal object PicoVrChatPerformance {
    const val KEY = "vrChatResolutionScale"
    const val MONITOR = "vrChatFrameStats"
    const val AUTO = 0
    const val DEFAULT_MONITOR = false
    val choices = listOf(AUTO, 75, 60, 45)
    fun scale(value: Int) = value.takeIf { it in choices } ?: AUTO
    fun requested(context: Context) = scale(PicoFeatures.prefs(context).getInt(KEY, if (PicoFeatures.spacePro()) 45 else AUTO))

    data class Report(
        val submits: Double?, val gpu: Double?, val cpu: Double?, val seconds: Double, val shown: Double?,
        val appGpu: Double? = null, val timeouts: Long? = null, val timeoutPresents: Long? = null,
    )
    val last = MutableStateFlow<Report?>(null)

    fun parse(scene: JSONObject, perf: JSONObject, nowNs: Long): Report? {
        fun JSONObject.count(key: String) = when (val number = opt(key)) {
            is Int -> number.toLong()
            is Long -> number
            else -> -1L
        }
        val time = perf.count("monotonicNs")
        val active = scene.count("monotonicNs")
        if (scene.opt("valid") != true || scene.count("frames") <= 0 ||
            active < time || time <= 0 || nowNs-active !in 0L until 500_000_000L ||
            nowNs-time !in 0L until 2_000_000_000L) return null
        val elapsed = perf.count("runElapsedNs")
        val samples = perf.count("runSamples")
        if (elapsed !in 1_000_000_000L..86_400_000_000_000L || elapsed > time || samples <= 0) return null
        val seconds = elapsed / 1e9
        fun ms(key: String, count: String, limit: Long) = (perf.opt(key) as? Number)?.toDouble()
            ?.takeIf { it.isFinite() && it > 0 && it < 60000 && perf.count(count) in 1L..limit }
        fun rate(frames: Long) = (frames / seconds).takeIf { it > 0 && it <= 1000.0 }
        val submits = perf.count("runSubmits")
        val fresh = !perf.has("submits") || perf.count("submits") in 1L..submits
        val gameRate = if (fresh) rate(submits) else null
        val presented = perf.count("runShown")
        if (presented > scene.count("frames") || presented > samples) return null
        val shown = rate(presented)
        val gpu = ms("runSceneGpuMs", "runGpuSamples", samples)
        val cpu = if (gameRate != null) ms("runAppCpuMs", "runCpuSamples", submits) else null
        val appGpu = if (gameRate != null) ms("runAppGpuMs", "runAppGpuSamples", submits) else null
        val timeouts = perf.count("runTimeouts").takeIf { it >= 0 }
        val timeoutPresents = perf.count("runTimeoutPresents").takeIf { it >= 0 }
        return Report(gameRate, gpu, cpu, seconds, shown, appGpu, timeouts, timeoutPresents)
    }

    fun publish(context: Context, comparing: Boolean = false): Boolean {
        last.value = null
        val prefs = PicoFeatures.prefs(context)
        val testScale = choices.firstOrNull { PicoSessionChecks.enabled(context,"DD_PICO_VRC_SCALE=$it") }
        val request = testScale ?: requested(context)
        val dir = File(context.filesDir, ".wayland-rt")
        val monitor = comparing || prefs.getBoolean(MONITOR, DEFAULT_MONITOR)
        return runCatching {
            check(dir.isDirectory || dir.mkdirs())
            publish(dir, request, monitor, comparing)
            monitor
        }.getOrElse {
            android.util.Log.w("DroidDeckPico", "VRChat performance settings unavailable")
            false
        }
    }

    fun publish(dir: File, request: Int, monitor: Boolean, comparing: Boolean = false) {
        File(dir, "droiddeck-vrc-vrs").delete()
        val scaleFile = File(dir,"droiddeck-vrc-scale")
        val statsFile = File(dir,"droiddeck-vrc-perf")
        if (scale(request) == AUTO) check(!scaleFile.exists() || scaleFile.delete())
        else scaleFile.writeText("$request\n")
        if (monitor) statsFile.writeText(if (comparing) "trial\n" else "1\n")
        else check(!statsFile.exists() || statsFile.delete())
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
