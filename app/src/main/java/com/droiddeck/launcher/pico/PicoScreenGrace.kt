package com.droiddeck.launcher.pico

internal class PicoScreenGrace {
    private var offSince: Long? = null

    fun remaining(now: Long, screenOff: Boolean, eligible: Boolean): Long {
        if (!screenOff) {
            reset()
            return 0L
        }
        val start = offSince ?: now.also { offSince = it }
        if (!eligible) return 0L
        return (DURATION - (now - start).coerceAtLeast(0L)).coerceAtLeast(0L)
    }

    fun reset() { offSince = null }

    companion object {
        const val KEY = "picoSteamScreenGrace"
        const val DURATION = 300_000L
    }
}
