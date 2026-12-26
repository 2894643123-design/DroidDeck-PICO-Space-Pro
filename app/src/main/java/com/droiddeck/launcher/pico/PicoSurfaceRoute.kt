package com.droiddeck.launcher.pico

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** On Space Pro both activities may stay resumed and the window can resize underneath OpenXR. */
internal class PicoSurfaceRoute<T : Any> {
    private var owner: Any? = null
    private var window: T? = null
    private val windowInputState = MutableStateFlow(true)
    val windowInputAllowed = windowInputState.asStateFlow()
    val immersive get() = owner != null

    fun window(target: T): Boolean {
        if (!immersive) return true
        window = target
        return false
    }

    fun destroyed(target: T) {
        if (window === target) window = null
    }

    fun enter(target: Any, previous: T?) {
        if (!immersive) window = previous
        owner = target
        windowInputState.value = false
    }

    fun owns(target: Any) = owner === target

    fun exit(target: Any, valid: (T) -> Boolean): T? {
        if (!owns(target)) return null
        val restore = window?.takeIf(valid)
        reset()
        return restore
    }

    fun reset() {
        window = null
        owner = null
        windowInputState.value = true
    }
}
