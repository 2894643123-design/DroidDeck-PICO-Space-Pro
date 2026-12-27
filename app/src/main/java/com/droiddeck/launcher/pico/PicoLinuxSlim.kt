package com.droiddeck.launcher.pico

import android.content.Context
import com.droiddeck.launcher.gpu.SteamVr

internal object PicoLinuxSlim {
    const val LEAN_VR = "picoLeanVrStart"
    const val ONE_XWAYLAND = "picoOneXwayland"
    const val DISABLE_CAPTURE = "picoDisableSteamVideoCapture"
    const val HIDE_VR_DASHBOARD = "picoHideVrDashboard"

    fun useMangoApp(pico: Boolean, explicit: Boolean?, deckHud: Boolean): Boolean =
        explicit ?: (!pico || deckHud)

    fun leanVrEnabled(context: Context) =
        PicoFeatures.spacePro() && PicoFeatures.prefs(context).getBoolean(LEAN_VR, true)

    fun environment(context: Context, steamSession: Boolean, steamVr: Boolean, gameId: String?): List<String> {
        val prefs = PicoFeatures.prefs(context)
        val vrStart = steamVr || gameId == SteamVr.APP_ID || gameId == PicoPackages.APP_ID
        return environment(
            PicoFeatures.headset(), steamSession,
            oneXwayland = prefs.getBoolean(ONE_XWAYLAND, false),
            noCapture = prefs.getBoolean(DISABLE_CAPTURE, false),
            slimVr = prefs.getBoolean(HIDE_VR_DASHBOARD, false),
            spacePro = PicoFeatures.spacePro(),
            leanVr = vrStart && leanVrEnabled(context)
        )
    }

    fun environment(pico: Boolean, steamSession: Boolean, oneXwayland: Boolean, noCapture: Boolean,
                    slimVr: Boolean = false, spacePro: Boolean = false, leanVr: Boolean = false): List<String> {
        if (!pico || !steamSession) return emptyList()
        return buildList {
            add("DD_PICO_MANAGED_BUS=1")
            val lean = spacePro && leanVr
            if (lean || oneXwayland) add("DD_XWAYLAND_COUNT=1")
            if (lean || noCapture) add("DD_PICO_NO_STEAM_VIDEO_CAPTURE=1")
            if (lean) {
                add("DD_PICO_NO_STEAM_PINYIN=1")
                add("DD_LAUNCHER_CORES=0")
                add("DD_PICO_LEAN_VR=1")
            }
            if (slimVr) {
                add("DD_PICO_SLIM_VR=1")
                if (spacePro) add("DD_PICO_KEEP_VR_MONITOR=1")
            }
        }
    }
}
