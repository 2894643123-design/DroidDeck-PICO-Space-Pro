package com.droiddeck.launcher.pico

import android.content.Context
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.frontend.SteamLaunchOptions
import com.droiddeck.launcher.session.SessionState

/** The official VRChat launch argument is added only when an active VR session exists.
 * Keep Steam's own command, no injection, no game-file changes, no custom options overwritten.
 */
internal object PicoVrChatFps {
    const val KEY = "picoVrChatFps"
    private const val APP_ID = 438100
    val defaultValue: Int get() = if (BuildConfig.VERSION_NAME in setOf("0.1.11-session-performance-preview", "0.1.12-tracking-bridge-preview", "0.1.13-linux-slim-preview", "0.1.14-quest-alignment-preview")) 36 else 0
    fun clean(value: Int) = if (value == 36 || value == 45) value else 0

    fun command(fps: Int): String {
        val cap = clean(fps)
        if (cap == 0) return ""
        return "sh -c 'for a in \"\$@\"; do case \"\$a\" in --no-vr|--no-vr=*|--fps=*) exec \"\$@\";; esac; done; if pgrep -x vrserver >/dev/null 2>&1; then exec \"\$@\" --fps=$cap; fi; exec \"\$@\"' sh %command%"
    }

    /** Refuse to replace a user's non-owned launch options. */
    fun planned(current: String, fps: Int): String? {
        val value = current.trim()
        if (value.isNotEmpty() && value != command(36) && value != command(45)) return null
        return command(fps)
    }

    enum class Result { SAVED, UNCHANGED, CUSTOM, UNAVAILABLE, RUNNING }

    fun apply(context: Context): Result {
        if (SessionState.running) return Result.RUNNING
        val current = SteamLaunchOptions.current(context, APP_ID) ?: return Result.UNAVAILABLE
        val wanted = clean(PicoFeatures.prefs(context).getInt(KEY, defaultValue))
        val next = planned(current, wanted) ?: return Result.CUSTOM
        if (current.trim() == next) return Result.UNCHANGED
        return if (SteamLaunchOptions.set(context, APP_ID, next, current) == SteamLaunchOptions.Saved.YES)
            Result.SAVED else Result.UNAVAILABLE
    }
}
