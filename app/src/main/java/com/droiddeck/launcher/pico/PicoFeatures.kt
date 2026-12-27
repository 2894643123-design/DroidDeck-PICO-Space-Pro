package com.droiddeck.launcher.pico

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.droiddeck.launcher.session.QuestExperimental

internal object PicoFeatures {
    data class Test(val ready: Int, val live: Int, val depth: Boolean = false, val hands: Int = 0)
    val lastTest = kotlinx.coroutines.flow.MutableStateFlow<Test?>(null)
    const val CINEMA = "pico_cinema"
    const val START_CINEMA = "pico_start_cinema"
    const val EYES = "com.picovr.permission.EYE_TRACKING"
    const val FACE = "com.picovr.permission.FACE_TRACKING"
    const val HANDS = "com.picovr.permission.HAND_TRACKING"
    const val LEFT_HAND = 64
    const val RIGHT_HAND = 128
    const val FOVEATE = 1
    const val SEND_GAZE = 2
    const val SEND_FACE = 4
    const val LEGACY_VRCFT = 1024
    const val LEGACY_ENABLED_KEY = "legacyVrcft"
    const val LEGACY_NAMES_KEY = "legacyVrcftNames"
    const val SEND_BODY = 8
    const val MORE_JOINTS = 16
    const val STEAMVR_EYE = 256
    const val LOCAL_VRS_EYE = 2048

    fun prefs(context: Context) = context.getSharedPreferences("pico-space", Context.MODE_PRIVATE)
    fun automaticUpdates(context: Context) = prefs(context).getBoolean("automaticUpdates", false)
    fun setAutomaticUpdates(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("automaticUpdates",on).apply()
        com.droiddeck.launcher.update.UpdateWatch.sync(context,com.droiddeck.launcher.update.AppUpdates.follow(context,null))
    }
    fun isPico(brand: String, maker: String, model: String, code: String): Boolean =
        listOf(brand, maker, model).any { it.contains("pico", true) } ||
            (maker.contains("bytedance", true) && (code.contains("swan", true) || model.equals("B3110", true)))
    fun headset() = isPico(Build.BRAND, Build.MANUFACTURER, Build.MODEL, Build.DEVICE)
    fun spacePro() = headset() && PicoSteamVrRenderTarget.spacePro(Build.MODEL)
    fun nativeVr() = headset() || QuestExperimental.isSupported()

    fun granted(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    fun permissionKnown(context: Context, permission: String): Boolean =
        runCatching { context.packageManager.getPermissionInfo(permission, 0) }.isSuccess
    fun available(context: Context, permission: String) =
        granted(context, permission) || !permissionKnown(context, permission)

    fun options(context: Context, cinema: Boolean): Int {
        val p = prefs(context)
        val eyes = available(context, EYES)
        var flags = 0
        if (eyes && p.getBoolean(if (cinema) "wideFocus" else "vrFocus", false)) flags = flags or FOVEATE
        if (!cinema) {
            if (p.getBoolean("opticalHands", false) && available(context, HANDS))
                flags = flags or LEFT_HAND or RIGHT_HAND
            if (eyes && p.getBoolean("eyeOsc", false)) flags = flags or SEND_GAZE
            if (headset() && granted(context, EYES) && p.getBoolean("steamVrEye", false)) flags = flags or STEAMVR_EYE
            if (headset() && granted(context, EYES) && p.getBoolean("localVrsEye", false)) flags = flags or LOCAL_VRS_EYE
            if (p.getBoolean("faceOsc", false) && available(context, FACE)) flags = flags or SEND_FACE
            if (headset() && (flags and (SEND_GAZE or SEND_FACE)) != 0 && p.getBoolean(LEGACY_ENABLED_KEY, false))
                flags = flags or LEGACY_VRCFT
            if (p.getBoolean("bodyOsc", false)) {
                flags = flags or SEND_BODY
                if (p.getBoolean("extraJoints", false)) flags = flags or MORE_JOINTS
            }
        }
        return flags
    }
}
