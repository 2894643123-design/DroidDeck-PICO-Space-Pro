package com.droiddeck.launcher.pico

import com.droiddeck.launcher.BuildConfig

/** Requested headset cadence, independent from any game's frame limit. */
internal object PicoSteamVrRefreshRate {
    const val KEY = "steamVrHeadsetRefreshHz"
    val defaultValue = defaultForVersion(BuildConfig.VERSION_NAME)
    internal fun defaultForVersion(version: String) = if (version in setOf("0.1.11-session-performance-preview", "0.1.12-tracking-bridge-preview", "0.1.13-linux-slim-preview", "0.1.14-quest-alignment-preview")) 72 else 0
    fun clean(value: Int) = if (value == 72 || value == 90) value else 0
}
