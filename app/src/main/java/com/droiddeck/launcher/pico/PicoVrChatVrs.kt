package com.droiddeck.launcher.pico

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow

internal object PicoVrChatVrs {
    const val ENABLED = "vrChatCompositeVrs"
    const val GAZE = "vrChatCompositeVrsGaze"
    const val FIXED_FLAG = 4096
    const val TRACKED_FLAG = 8192
    const val SIGNAL = "droiddeck-vrc-vrs"
    const val DEFAULT_ENABLED = true
    data class Status(val verified: Boolean, val dynamic: Boolean, val scene: Int, val applied: Int, val fresh: Int)
    val last = MutableStateFlow<Status?>(null)

    fun selection(enable: Boolean, follow: Boolean, permission: Boolean): Int = when {
        !enable -> 0
        !follow -> FIXED_FLAG
        !permission -> 0
        else -> FIXED_FLAG or TRACKED_FLAG
    }

    fun options(context: Context): Int {
        if (!PicoFeatures.headset()) return 0
        val prefs = PicoFeatures.prefs(context)
        val test = PicoSessionChecks.enabled(context, "DD_PICO_VRC_VRS=gaze")
        return selection(
            test || prefs.getBoolean(ENABLED, DEFAULT_ENABLED),
            test || prefs.getBoolean(GAZE, PicoFeatures.granted(context, PicoFeatures.EYES)),
            PicoFeatures.granted(context, PicoFeatures.EYES)
        )
    }

    fun publish(context: Context, flags: Int): Boolean = publish(File(context.filesDir, ".wayland-rt"), flags)

    fun publish(dir: File, flags: Int): Boolean = runCatching {
        val marker = File(dir, SIGNAL)
        if (flags and FIXED_FLAG == 0) return@runCatching !marker.exists() || marker.delete()
        check(dir.isDirectory || dir.mkdirs())
        marker.writeText("1\n")
        true
    }.getOrDefault(false)
}
