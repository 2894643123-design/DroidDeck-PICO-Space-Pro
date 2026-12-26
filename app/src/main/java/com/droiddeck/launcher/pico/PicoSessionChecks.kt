package com.droiddeck.launcher.pico

import android.content.Context
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.agent.AgentEnv

internal object PicoSessionChecks {
    fun enabled(context: Context, entry: String): Boolean {
        if (!BuildConfig.DEBUG || !PicoFeatures.headset()) return false
        return runCatching {
            val values = AgentEnv.list(context).optJSONArray("active") ?: return@runCatching false
            (0 until values.length()).any { values.optString(it) == entry }
        }.getOrDefault(false)
    }

    enum class Picture { DARK, SOLID, VARIED }

    fun picture(count: Int, pixel: (Int) -> Int): Picture {
        var lit = 0
        var low = 255
        var high = 0
        for (i in 0 until count) {
            val color = pixel(i)
            val r = color ushr 16 and 255
            val g = color ushr 8 and 255
            val b = color and 255
            val level = (r + g * 2 + b) / 4
            if (level > 10) lit++
            low = minOf(low, level)
            high = maxOf(high, level)
        }
        return when {
            lit < maxOf(3, count / 100) -> Picture.DARK
            high - low < 16 -> Picture.SOLID
            else -> Picture.VARIED
        }
    }
}
