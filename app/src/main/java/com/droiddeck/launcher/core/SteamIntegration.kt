package com.droiddeck.launcher.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.droiddeck.launcher.HomeApp
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.shortcuts.Relay

object SteamIntegration {
    const val ACTION_SETUP = "com.droiddeck.launcher.STEAM_INTEGRATION"
    const val EXTRA_FEATURE = "integration_feature"
    enum class Feature { WIFI, BRIGHTNESS, HOME, SHORTCUTS, BLUETOOTH }

    data class State(
        val wifi: Boolean = false,
        val locationPermission: Boolean = false,
        val locationOn: Boolean = false,
        val locationBlocked: Boolean = false,
        val brightness: Boolean = false,
        val home: Boolean = false,
        val shortcuts: Boolean = false,
        val shortcutsRestricted: Boolean = false,
        val shortcutsTried: Boolean = false,
        val bluetooth: Boolean = false,
        val suggested: Boolean = true,
    )

    fun read(context: Context) = State(
        wifi = SessionPrefs.wifiDiscoveryEnabled(context),
        locationPermission = WifiDiscovery.permissionGranted(context),
        locationOn = WifiDiscovery.locationEnabled(context),
        brightness = Settings.System.canWrite(context),
        home = HomeApp.isDefault(context),
        bluetooth = bluetoothAllowed(context),
        suggested = !SessionPrefs.sessionPrefs(context).getBoolean("steam_integration_seen", false),
    )

    fun bluetoothAllowed(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S ||
            context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun appInfo(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    private fun restrictedSettings(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return false
        val mode = runCatching {
            val uid = context.packageManager.getApplicationInfo(Relay.PACKAGE, 0).uid
            context.getSystemService(android.app.AppOpsManager::class.java)
                .unsafeCheckOpNoThrow("android:access_restricted_settings", uid, Relay.PACKAGE)
        }.getOrDefault(android.app.AppOpsManager.MODE_ALLOWED)
        return mode == android.app.AppOpsManager.MODE_ERRORED || mode == android.app.AppOpsManager.MODE_IGNORED
    }

    private val shortcutsComponent = ComponentName(Relay.PACKAGE, Relay.SERVICE)

    fun shortcutsEnabled(context: Context): Boolean {
        val enabled = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        return enabled.split(':').any { ComponentName.unflattenFromString(it.trim()) == shortcutsComponent }
    }

    @Suppress("DEPRECATION")
    fun shortcutsCurrent(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(Relay.PACKAGE, 0).versionCode }.getOrDefault(0) >= Relay.VERSION

    fun shortcutsListed(context: Context): Boolean =
        context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            ?.installedAccessibilityServiceList.orEmpty()
            .any { ComponentName(it.resolveInfo.serviceInfo.packageName, it.resolveInfo.serviceInfo.name) == shortcutsComponent }

    fun dismissSuggestion(context: Context) {
        SessionPrefs.sessionPrefs(context).edit().putBoolean("steam_integration_seen", true).apply()
    }

    fun shortcutsAppInfo() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${Relay.PACKAGE}"))

    fun brightnessSettings(context: Context) = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
        Uri.parse("package:${context.packageName}"))

    fun shortcutSettings(context: Context): Intent {
        val service = shortcutsComponent.flattenToString()
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(":settings:fragment_args_key", service)
            .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", service) })
    }
}
