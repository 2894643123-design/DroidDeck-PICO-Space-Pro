package com.droiddeck.launcher.pico

/** Opt-in settings for the flat cinema surface, separate from game render profiles. */
internal data class PicoCinemaGraphics(val zeroFg: Boolean = false, val cas: Int = 0) {
    fun nextCas() = copy(cas = when (cas) { 0 -> 25; 25 -> 50; 50 -> 75; else -> 0 })
    fun forSurface(active: Boolean, stereo: Boolean) = if (active && !stereo) this else OFF

    companion object {
        val OFF = PicoCinemaGraphics()
        fun restore(zeroFg: Boolean, cas: Int) = PicoCinemaGraphics(zeroFg, cas.takeIf { it in setOf(0, 25, 50, 75) } ?: 0)
    }
}

/** Count consumer latches independently of the producer's frame statistics. */
internal class PicoCinemaCadence {
    data class Sample(val spanMs: Long, val callbacks: Int, val unique: Int) {
        val uniqueFps get() = unique * 1000f / spanMs
    }

    private var started = 0L
    private var latestTimestamp = 0L
    private var callbackCount = 0
    private var uniqueCount = 0

    fun reset(now: Long) {
        started = now
        latestTimestamp = 0L
        callbackCount = 0
        uniqueCount = 0
    }

    fun frame(timestamp: Long, callbacks: Int): Boolean {
        callbackCount += callbacks.coerceAtLeast(0)
        if (timestamp <= latestTimestamp) return false
        latestTimestamp = timestamp
        uniqueCount++
        return true
    }

    fun sample(now: Long): Sample? {
        val span = now - started
        if (span < 5_000) return null
        return Sample(span, callbackCount, uniqueCount).also {
            started = now
            callbackCount = 0
            uniqueCount = 0
        }
    }
}
