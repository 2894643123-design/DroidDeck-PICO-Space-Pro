package com.droiddeck.launcher.pico

import android.content.Context

internal object PicoLinuxSlim {
    const val ONE_XWAYLAND = "picoOneXwayland"
    const val DISABLE_CAPTURE = "picoDisableSteamVideoCapture"
    const val HIDE_VR_DASHBOARD = "picoHideVrDashboard"

    fun useMangoApp(pico: Boolean, explicit: Boolean?, deckHud: Boolean): Boolean =
        explicit ?: (!pico || deckHud)

    fun environment(context: Context, steamSession: Boolean): List<String> {
        val prefs = PicoFeatures.prefs(context)
        return environment(PicoFeatures.headset(), steamSession,
            prefs.getBoolean(ONE_XWAYLAND,false), prefs.getBoolean(DISABLE_CAPTURE,false),
            slimVr = prefs.getBoolean(HIDE_VR_DASHBOARD,false))
    }

    fun environment(pico: Boolean, steamSession: Boolean, oneXwayland: Boolean, noCapture: Boolean, slimVr: Boolean = false): List<String> {
        if (!pico || !steamSession) return emptyList()
        return buildList {
            add("DD_PICO_MANAGED_BUS=1")
            if (oneXwayland) add("DD_XWAYLAND_COUNT=1")
            if (noCapture) add("DD_PICO_NO_STEAM_VIDEO_CAPTURE=1")
            if (slimVr) add("DD_PICO_SLIM_VR=1")
        }
    }
}
