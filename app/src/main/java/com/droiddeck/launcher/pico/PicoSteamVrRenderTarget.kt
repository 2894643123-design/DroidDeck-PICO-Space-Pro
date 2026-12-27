package com.droiddeck.launcher.pico

import android.content.Context
import java.io.File

internal object PicoSteamVrRenderTarget {
    const val KEY = "steamVrRenderTarget"
    const val REDUCED = 0
    const val NATIVE = 1
    const val PERFORMANCE = 2
    const val LOW = 3
    const val LIGHT = 4
    const val PERIPHERY_KEY = "steamVrPeripheralDivisor"
    const val PERIPHERY_DEFAULT = 3
    const val FOCUS_RANGE_KEY = "steamVrFocusRange"
    const val FOCUS_REFERENCE = 0
    const val FOCUS_SLIM = 1
    const val FOCUS_WIDE = 2
    fun focusRange(value: Int) = if (value in FOCUS_REFERENCE..FOCUS_WIDE) value else FOCUS_REFERENCE
    private const val FILE = "droiddeck-pico-render-target"

    fun peripheral(value: Int) = if (value in 2..4) value else PERIPHERY_DEFAULT
    fun clean(value: Int) = when (value) {
        NATIVE, PERFORMANCE, LOW, LIGHT -> value
        else -> REDUCED
    }
    fun spacePro(model: String) = model.equals("B3110", ignoreCase = true)
    fun requested(context: Context, forceLowTarget: Boolean = false): Int {
        val fallback = if (PicoFeatures.spacePro()) LIGHT else REDUCED
        return forSession(PicoFeatures.prefs(context).getInt(KEY, fallback), android.os.Build.MODEL, forceLowTarget)
    }

    fun forSession(saved: Int, model: String, forceLowTarget: Boolean): Int = when {
        forceLowTarget || (saved == LIGHT && !spacePro(model)) -> LOW
        else -> clean(saved)
    }
    fun token(setting: Int) = when (clean(setting)) {
        NATIVE -> "native\n"
        PERFORMANCE -> "1600x1500\n"
        LOW -> "1280x1200\n"
        LIGHT -> "light-1280x1200\n"
        else -> "1920x1800\n"
    }

    private fun directory(context: Context) = File(context.filesDir, ".wayland-rt")
    fun clear(context: Context) { File(directory(context), FILE).delete() }

    fun publish(context: Context, requested: Int): Boolean {
        val dir = directory(context)
        val destination = File(dir, FILE)
        return runCatching {
            check(dir.isDirectory || dir.mkdirs())
            val staging = File.createTempFile("pico-render-", ".tmp", dir)
            try {
                staging.writeText(token(requested))
                check(staging.renameTo(destination))
            } finally {
                staging.delete()
            }
        }.onFailure { destination.delete() }.isSuccess
    }
}
