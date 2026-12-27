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

    enum class Trial(val tag: String) {
        OFF("off"), FIXED("fixed"), GAZE("gaze");

        fun flags(permission: Boolean) = selection(this != OFF, this == GAZE, permission)
    }

    fun trial(context: Context) = Trial.entries.firstOrNull {
        PicoSessionChecks.enabled(context, "DD_PICO_VRC_VRS=${it.tag}")
    }

    fun options(context: Context, trial: Trial? = null): Int {
        if (!PicoFeatures.headset()) return 0
        val permission = PicoFeatures.granted(context, PicoFeatures.EYES)
        if (trial != null) return trial.flags(permission)
        val prefs = PicoFeatures.prefs(context)
        return selection(
            prefs.getBoolean(ENABLED, DEFAULT_ENABLED),
            prefs.getBoolean(GAZE, permission),
            permission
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
