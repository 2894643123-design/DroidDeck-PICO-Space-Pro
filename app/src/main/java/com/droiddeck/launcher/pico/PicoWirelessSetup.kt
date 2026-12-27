package com.droiddeck.launcher.pico

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import com.droiddeck.launcher.core.GlobalSettings
import com.droiddeck.launcher.core.WirelessAdbFix
import kotlinx.coroutines.delay

internal object PicoWirelessSetup {
    enum class State(val title: String) {
        ON("已开启"), OFF("已关闭"), NO_DEVELOPER("开发者选项未打开"),
        NO_WIFI("未连接 Wi-Fi"), NO_PERMISSION("需在系统中开启"), UNKNOWN("未能读取开关")
    }

    fun state(enabled: String?, developer: Boolean, wifi: Boolean, canWrite: Boolean): State = when {
        enabled == "1" -> State.ON
        enabled != "0" -> State.UNKNOWN
        !developer -> State.NO_DEVELOPER
        !wifi -> State.NO_WIFI
        !canWrite -> State.NO_PERMISSION
        else -> State.OFF
    }

    fun read(context: Context): State {
        if (!PicoFeatures.spacePro()) return State.UNKNOWN
        return runCatching {
            val active = GlobalSettings.read(context, "adb_wifi_enabled")
            if (active == "1") return State.ON
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val wifi = cm?.allNetworks?.any {
                cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            } == true
            state(active, GlobalSettings.developerOptionsOn(context), wifi,
                context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED)
        }.getOrDefault(State.UNKNOWN)
    }

    suspend fun enableAfterConfirmation(context: Context): State {
        val before = read(context)
        if (before != State.OFF) return before
        val written = runCatching { Settings.Global.putInt(context.contentResolver, "adb_wifi_enabled", 1) }
            .getOrDefault(false)
        if (!written) return read(context)
        delay(1500)
        val first = read(context)
        if (first != State.ON) return first
        delay(1000)
        return read(context)
    }

    fun validPort(value: String): Int? = value.takeIf {
        it.length in 1..5 && it.all { digit -> digit in '0'..'9' }
    }?.toIntOrNull()?.takeIf { it in 1..65535 && it != 5555 }

    fun validEntry(connect: String, pairing: String, code: String, newPair: Boolean, hasPairing: Boolean): Boolean {
        val connection = validPort(connect)
        if (connect.isNotEmpty() && connection == null) return false
        if (!newPair) return hasPairing
        val port = validPort(pairing)
        if (pairing.isNotEmpty() && (port == null || port == connection)) return false
        return code.length == 6 && code.all { it in '0'..'9' }
    }

    fun findConnectionPort(context: Context): Int? {
        check(PicoFeatures.spacePro())
        return runCatching { WirelessAdbFix.localConnectPort(context) }.getOrNull()
    }

    suspend fun pair(context: Context, connection: Int?, pairing: Int?, code: String): Boolean {
        val app = context.applicationContext
        require(validEntry(connection?.toString().orEmpty(), pairing?.toString().orEmpty(), code, newPair = true, hasPairing = false))
        check(!WirelessAdbFix.hasSavedPairing(app) || WirelessAdbFix.hasPairedLoopback(app))
        val port = pairing ?: WirelessAdbFix.localPairingPort(app, connection) ?: return false
        WirelessAdbFix.pair(app, WirelessAdbFix.LOOPBACK, port, code)
        return true
    }
}
