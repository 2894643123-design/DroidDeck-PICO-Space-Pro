package com.droiddeck.launcher.pico

import kotlinx.coroutines.flow.MutableStateFlow

internal object PicoCinemaPresentation {
    data class State(val owner: Any? = null, val steamVrSession: String? = null)
    val state = MutableStateFlow(State())

    fun enter(owner: Any) { state.value = State(owner = owner) }

    fun exit(owner: Any, steamVrSession: String?) {
        val previous = state.value
        if (previous.owner === owner) state.compareAndSet(previous, State(steamVrSession = steamVrSession))
    }

    fun consumeSteamVr(session: String?): Boolean {
        val previous = state.value
        if (session == null || previous.owner != null || previous.steamVrSession != session) return false
        return state.compareAndSet(previous, State())
    }
}

