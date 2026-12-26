package com.droiddeck.launcher.runtime

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class NativeGuestProotDiagnosticTest {
    @get:Rule val scratch = TemporaryFolder()

    private fun context(pkg: String, debug: Boolean): Context {
        val app: Application = RuntimeEnvironment.getApplication()
        return object : ContextWrapper(app) {
            override fun getPackageName() = pkg
            override fun getFilesDir() = scratch.root
            override fun getApplicationInfo() = ApplicationInfo().apply {
                flags = if (debug) ApplicationInfo.FLAG_DEBUGGABLE else 0
            }
        }
    }

    @Test fun optInForcesStandardProotUntilMarkerRemoved() {
        val pico = context("io.github.droiddeckspace.pico", true)
        val driverRoot = LinuxRuntime.rootDir(pico)
        fun create(path: String) = java.io.File(driverRoot, path).apply { parentFile?.mkdirs(); writeText("fixture") }
        create("usr/lib/ld-linux-aarch64.so.1")
        create(NativeGuest.HOOK)
        assertTrue(NativeGuest.enabled(pico))
        assertTrue(NativeGuest.nextSession(pico))
        val marker = scratch.newFile("steamvr-proot-diagnostic")
        assertTrue(NativeGuest.steamVrProotDiagnostic(pico))
        assertFalse(NativeGuest.enabled(pico))
        assertFalse(NativeGuest.nextSession(pico))
        assertFalse(NativeGuest.steamVrProotDiagnostic(context("io.github.droiddeckspace.pico", false)))
        assertFalse(NativeGuest.steamVrProotDiagnostic(context("com.droiddeck.launcher", true)))
        assertTrue(marker.delete())
        assertTrue(NativeGuest.enabled(pico))
        assertTrue(NativeGuest.nextSession(pico))
    }
}
