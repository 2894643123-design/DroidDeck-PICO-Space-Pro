package com.droiddeck.launcher.pico

import org.junit.Assert.*
import org.junit.Test

class PicoGripEditorTest {
    private var saved: IntArray? = null
    private var allowSave = true
    private var now = 10L
    private val editor = PicoGripEditor(IntArray(12)) { if (allowSave) saved = it; allowSave }

    private fun frame(keys: Int = 0, left: Int = -1, right: Int = -1, x: Float = 0f, y: Float = 0f,
                      r: Float = 0f, delay: Long = 11): Int {
        now += delay
        return editor.tick(now, keys, x, y, r, left, right)
    }

    @Test fun entryAndRefocusIgnoreHeldButtonsUntilNeutral() {
        frame(PicoGripEditor.A)
        frame(PicoGripEditor.RT, right = 6)
        assertNull(saved)
        assertFalse(editor.armed)
        assertEquals(PicoGripEditor.REDRAW, frame())
        assertTrue(editor.armed)
        frame(r = 1f)
        editor.pause()
        assertFalse(editor.armed)
        assertEquals(-1, editor.hover)
        frame(PicoGripEditor.A)
        frame(r = 1f)
        assertNull(saved)
        assertEquals(1, editor.values[0])
        frame()
        assertEquals(PicoGripEditor.SAVED, frame(PicoGripEditor.A))
        assertArrayEquals(editor.values, saved)
    }

    @Test fun thumbsticksControlHandAxisAndHeldRepeat() {
        frame()
        frame(x = 1f)
        frame(y = 1f)
        assertEquals(5, editor.axis)
        frame(PicoGripEditor.X)
        assertEquals(5, editor.step)
        frame(r = -1f)
        assertEquals(-5, editor.values[11])
        frame(r = -1f, delay = 409)
        assertEquals(-5, editor.values[11])
        frame(r = -1f)
        assertEquals(-10, editor.values[11])
        repeat(20) { frame(r = -1f, delay = 200) }
        assertEquals(-60, editor.values[11])
        assertEquals(0, editor.values[5])
        frame()
        frame(x = -1f)
        frame(y = -1f)
        frame(r = 1f)
        assertEquals(5, editor.values[0])
        assertEquals(-60, editor.values[11])
    }

    @Test fun dragAcrossControlsNeverSavesOrAdjustsAnotherAxis() {
        frame()
        frame(PicoGripEditor.RT, right = 12)
        frame(PicoGripEditor.RT, right = 6, delay = 780)
        frame(PicoGripEditor.RT, right = 15)
        assertNull(saved)
        assertEquals(1, editor.values[0])
        assertEquals(0, editor.values[1])
        frame()
        frame(PicoGripEditor.LT, left = 18, right = 6)
        assertEquals(1, editor.values[2])
        assertNull(saved)
        assertEquals(PicoGripEditor.CANCEL, frame(PicoGripEditor.B))
        assertNull(saved)
    }

    @Test fun resetOneHandUndoAndRetryFailedSave() {
        frame()
        frame(PicoGripEditor.RT, right = 12)
        frame()
        frame(PicoGripEditor.LT, left = 1)
        frame()
        frame(PicoGripEditor.RT, right = 15)
        frame()
        frame(PicoGripEditor.RT, right = 3)
        assertEquals(1, editor.values[0])
        assertEquals(0, editor.values[7])
        assertTrue(editor.changed)
        frame(PicoGripEditor.Y)
        assertFalse(editor.changed)
        frame(r = 1f)
        allowSave = false
        frame(PicoGripEditor.A)
        assertTrue(editor.error)
        assertNull(saved)
        frame()
        allowSave = true
        assertTrue(frame(PicoGripEditor.RT, right = 6) and PicoGripEditor.SAVED != 0)
        assertEquals(1, saved!![7])
    }

    @Test fun mirrorOnlyPreviewsSelectedHandUntilConfirmed() {
        val original = intArrayOf(16, -4, -42, 9, 12, -18, 1, 2, 3, 4, 5, 6)
        val test = PicoGripEditor(original) { saved = it; true }
        fun tick(keys: Int = 0, hit: Int = -1) = test.tick(++now, keys, 0f, 0f, 0f, -1, hit)
        tick()
        tick(PicoGripEditor.RT, 1)
        tick()
        assertTrue(tick(PicoGripEditor.RT, 7) and PicoGripEditor.PREVIEW != 0)
        assertArrayEquals(original.take(6).toIntArray(), test.values.copyOfRange(0, 6))
        assertArrayEquals(intArrayOf(-16, -4, -42, 9, -12, 18), test.values.copyOfRange(6, 12))
        assertNull(saved)
        tick(PicoGripEditor.Y)
        assertArrayEquals(original, test.values)
        tick(PicoGripEditor.RT, 0)
        tick()
        tick(PicoGripEditor.RT, 7)
        tick(PicoGripEditor.A)
        assertArrayEquals(intArrayOf(-1, 2, 3, 4, -5, -6, 1, 2, 3, 4, 5, 6), saved)
    }

    @Test fun pspAppliesBothHandsWithUndoFineTuningAndExplicitSave() {
        val expected = intArrayOf(17, -21, -45, -6, 0, 0, -17, -21, -45, -6, 0, 0)
        assertFalse(editor.isPsp)
        frame()
        assertTrue(frame(PicoGripEditor.RT, right = 8) and PicoGripEditor.PREVIEW != 0)
        assertArrayEquals(expected, editor.values)
        assertTrue(editor.isPsp)
        assertNull(saved)
        frame(PicoGripEditor.Y)
        assertFalse(editor.isPsp)
        assertArrayEquals(IntArray(12), editor.values)
        frame(PicoGripEditor.RT, right = 8)
        frame(r = 1f)
        assertFalse(editor.isPsp)
        frame(PicoGripEditor.LT, left = 8)
        assertEquals(PicoGripEditor.SAVED, frame(PicoGripEditor.A))
        assertArrayEquals(expected, saved)
        assertTrue(PicoGripEditor(saved!!) { false }.isPsp)
    }

    @Test fun panelHitTargetsAndLimits() {
        fun hit(x: Int, y: Int) = PicoGripPanel.hit(x / 1440f, y / 720f)
        for (i in 0..5) {
            val x = if (i < 3) 32 else 736
            val y = 209 + i % 3 * 102
            assertEquals(10 + i * 3, hit(x + 70, y))
            assertEquals(11 + i * 3, hit(x + 320, y))
            assertEquals(12 + i * 3, hit(x + 600, y))
            assertEquals(if (i < 3) 120 else 60, PicoControllerAlignment.limit(i, Int.MAX_VALUE))
        }
        assertEquals(-1, PicoGripPanel.hit(Float.NaN, 0f))
        assertEquals(6, hit(1100, 510))
        assertEquals(7, hit(340, 518))
        assertEquals(8, hit(1113, 58))
        assertEquals(-1, hit(750, 518))
    }
}
