package com.droiddeck.launcher.pico

import android.app.Application
import android.graphics.Bitmap
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicoGripPersistenceTest {
    @Test fun reenterSelectRightKeepsLeftAndCancelDoesNotAdvanceRevision() {
        val context = RuntimeEnvironment.getApplication()
        ShadowBuild.setManufacturer("ByteDance")
        ShadowBuild.setModel("B3110")
        val prefs = PicoFeatures.prefs(context)
        fun revision() = prefs.getLong("align.liveRevision", 0)
        val original = intArrayOf(14, -18, -39, 7, 11, 5, -20, 4, -5, -10, -8, 6)
        assertTrue(PicoControllerAlignment.saveLive(context, original))
        assertEquals(1L, revision())
        fun reopen() = PicoGripEditor(PicoControllerAlignment.nativeValues(context)) {
            PicoControllerAlignment.saveLive(context, it)
        }
        fun editRight(key: Int): Int {
            val editor = reopen()
            assertArrayEquals(original, editor.values)
            editor.tick(10, 0, 0f, 0f, 0f, -1, -1)
            editor.tick(21, 0, 1f, 0f, 0f, -1, -1)
            editor.tick(32, 0, 0f, 0f, -1f, -1, -1)
            return editor.tick(43, key, 0f, 0f, 0f, -1, -1)
        }
        assertEquals(PicoGripEditor.CANCEL, editRight(PicoGripEditor.B))
        assertEquals(1L, revision())
        assertEquals(PicoGripEditor.SAVED, editRight(PicoGripEditor.A))
        assertEquals(2L, revision())
        assertArrayEquals(original.copyOf().apply { this[6]-- }, reopen().values)
        assertTrue(PicoControllerAlignment.saveLive(context, IntArray(12)))
        assertFalse(PicoControllerAlignment.read(context).enabled)
        assertArrayEquals(IntArray(12), reopen().values)
        assertEquals(3L, revision())
    }

    @Test fun panelRendersBothHandsWithoutRecordingUserSettings() {
        val panel = PicoGripPanel()
        val demo = intArrayOf(-120, 16, -44, 60, -60, 15, 100, -120, -60, -5, 2, 0)
        try {
            for (i in 0..1) {
                val editor = PicoGripEditor(if (i == 0) demo else PicoControllerAlignment.psp.values()) { false }
                val bmp = panel.draw(editor.values, i, 3 * i, 5, if (i == 0) 7 else 6, true, false, i == 1, editor.isPsp)
                assertEquals(1440, bmp.width)
                assertEquals(720, bmp.height)
                assertNotEquals(bmp.getPixel(808, 53), bmp.getPixel(1000, 53))
                assertEquals(0, bmp.getPixel(0, 0))
                if (System.getenv("PICO_GRIP_PREVIEW") == "1") {
                    val path = File("build/preview-renders/quest/grip-$i.png")
                    checkNotNull(path.parentFile).mkdirs()
                    path.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                }
            }
        } finally {
            panel.close()
        }
    }
}
