package com.droiddeck.launcher.pico

import android.content.Context

internal object PicoControllerAlignment {
    private val autoOpenUntil = java.util.concurrent.atomic.AtomicLong()
    fun requestPanel(enable: Boolean) {
        autoOpenUntil.set(if (enable) android.os.SystemClock.elapsedRealtime() + 180_000 else 0)
    }
    fun takePanelRequest() = autoOpenUntil.getAndSet(0) > android.os.SystemClock.elapsedRealtime()

    private val names = listOf("x", "y", "z", "rx", "ry", "rz")
    val zero = List(names.size) { 0 }
    fun range(axis: Int) = if (axis < 3) -120..120 else -60..60
    fun limit(axis: Int, value: Int) = value.coerceIn(range(axis))

    data class Setting(val enabled: Boolean = false, val left: List<Int> = zero, val right: List<Int> = zero) {
        fun values() = if (enabled) (left + right).toIntArray() else IntArray(12)
    }

    val psp = Setting(true, listOf(17, -21, -45, -6, 0, 0), listOf(-17, -21, -45, -6, 0, 0))

    fun read(context: Context): Setting {
        val prefs = PicoFeatures.prefs(context)
        if (PicoFeatures.spacePro() && !prefs.contains("align.enabled") &&
            prefs.all.keys.none { it.startsWith("align.") }) return psp
        fun hand(name: String) = names.mapIndexed { i, key -> limit(i, prefs.getInt("align.$name.$key", 0)) }
        return Setting(prefs.getBoolean("align.enabled", false), hand("left"), hand("right"))
    }

    private fun edit(context: Context, setting: Setting): android.content.SharedPreferences.Editor {
        val edit = PicoFeatures.prefs(context).edit().putBoolean("align.enabled", setting.enabled)
        for ((name, hand) in listOf("left" to setting.left, "right" to setting.right))
            names.forEachIndexed { i, key -> edit.putInt("align.$name.$key", limit(i, hand.getOrElse(i) { 0 })) }
        return edit
    }

    fun write(context: Context, setting: Setting) {
        edit(context, setting).apply()
    }

    fun saveLive(context: Context, values: IntArray): Boolean {
        require(values.size == 12)
        val next = Setting(values.any { it != 0 }, values.take(6), values.drop(6))
        val revision = PicoFeatures.prefs(context).getLong("align.liveRevision", 0)
        return edit(context, next).putLong("align.liveRevision", revision + 1).commit()
    }

    fun nativeValues(context: Context): IntArray {
        val saved = if (PicoFeatures.headset()) read(context) else Setting()
        return saved.values()
    }
}
