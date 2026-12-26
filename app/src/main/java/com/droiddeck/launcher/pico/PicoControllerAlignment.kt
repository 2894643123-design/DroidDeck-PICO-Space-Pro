package com.droiddeck.launcher.pico

import android.content.Context

internal object PicoControllerAlignment {
    private val names = listOf("x", "y", "z", "rx", "ry", "rz")
    val zero = List(names.size) { 0 }
    fun range(axis: Int) = if (axis < 3) -60..60 else -35..35
    fun limit(axis: Int, value: Int) = value.coerceIn(range(axis))

    data class Setting(val enabled: Boolean = false, val left: List<Int> = zero, val right: List<Int> = zero)

    fun read(context: Context): Setting {
        val prefs = PicoFeatures.prefs(context)
        fun hand(name: String) = names.mapIndexed { i, key -> limit(i, prefs.getInt("align.$name.$key", 0)) }
        return Setting(prefs.getBoolean("align.enabled", false), hand("left"), hand("right"))
    }

    fun write(context: Context, setting: Setting) {
        val edit = PicoFeatures.prefs(context).edit().putBoolean("align.enabled", setting.enabled)
        for ((name, hand) in listOf("left" to setting.left, "right" to setting.right))
            names.forEachIndexed { i, key -> edit.putInt("align.$name.$key", limit(i, hand.getOrElse(i) { 0 })) }
        edit.apply()
    }

    fun nativeValues(context: Context): IntArray {
        val saved = if (PicoFeatures.headset()) read(context) else Setting()
        return if (saved.enabled) (saved.left + saved.right).toIntArray() else IntArray(12)
    }
}
