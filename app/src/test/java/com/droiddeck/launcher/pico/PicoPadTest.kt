package com.droiddeck.launcher.pico

import com.droiddeck.launcher.input.PadState
import org.junit.Assert.*
import org.junit.Test

class PicoPadTest {
    private val pad = PicoPad()

    private fun aim(key: DeckKey, hand: Int = 0, trigger: Float = 1f) {
        val tile = DeckLayout.xrTiles.single { it.key == key }
        pad.hands[hand].apply {
            active = true
            u = (tile.x + tile.w * .5f) / DeckLayout.WIDTH
            v = (tile.y + tile.h * .5f) / DeckLayout.XR_HEIGHT
            this.trigger = trigger
        }
    }

    private fun tap(key: DeckKey) {
        aim(key)
        pad.frame(true)
        pad.frame(true)
        aim(key,trigger = 0f)
        pad.frame(true)
    }

    @Test fun bothHandsPublishOneXboxReport() {
        pad.hands[0].apply { active = true; buttons = 1 or 2 or 4 or 8; x = 1f; trigger = .42f; grip = .9f }
        pad.hands[1].apply { active = true; buttons = 1 or 2 or 4; y = 1f; trigger = .87f; grip = .7f }
        pad.frame(true)
        for (key in listOf(PadState.A,PadState.B,PadState.X,PadState.Y,PadState.LB,PadState.RB,
            PadState.L3,PadState.R3,PadState.START)) assertTrue(pad.state.isDown(key))
        assertFalse(pad.state.isDown(PadState.SELECT))
        assertEquals(.42f,pad.state.leftTrigger,.001f)
        assertEquals(.87f,pad.state.rightTrigger,.001f)
        assertEquals(1f,pad.state.leftX,.001f)
        assertEquals(-1f,pad.state.rightY,.001f)
        pad.hands[0].active = false
        pad.frame(true)
        assertFalse(pad.state.isDown(PadState.X))
        assertTrue(pad.state.isDown(PadState.A))
        pad.frame(false)
        assertTrue(pad.state.sameReport(PadState()))
    }

    @Test fun capturedMenuDoesNotFireGameTriggers() {
        aim(DeckKey.UP)
        aim(DeckKey.GUIDE,1)
        pad.frame(true)
        assertTrue(pad.state.up)
        assertTrue(pad.state.isDown(PadState.GUIDE))
        assertEquals(0f,pad.state.leftTrigger,0f)
        assertEquals(0f,pad.state.rightTrigger,0f)
        pad.hands[0].trigger = 0f
        pad.hands[1].trigger = 0f
        pad.frame(true)
        assertTrue(pad.state.sameReport(PadState()))
    }

    @Test fun draggingIntoMenuDoesNotHijackADownTrigger() {
        pad.hands[1].apply { active = true; trigger = .9f }
        pad.frame(true)
        aim(DeckKey.LEAVE,1)
        pad.frame(true)
        assertFalse(pad.leave)
        assertEquals(1f,pad.state.rightTrigger,0f)
    }

    @Test fun stereoAndFocusRespectBoundsAndLatch() {
        tap(DeckKey.STEREO)
        assertTrue(pad.stereo)
        tap(DeckKey.FOCUS)
        assertEquals(82,pad.radius)
        tap(DeckKey.FOCUS)
        assertEquals(60,pad.radius)
        tap(DeckKey.PLANE)
        assertEquals(70,pad.plane)
        repeat(10) { tap(DeckKey.MORE) }
        assertEquals(6,pad.depth)
        repeat(10) { tap(DeckKey.LESS) }
        assertEquals(1,pad.depth)
        assertEquals(50,PicoPad(plane = 60).plane)
        assertEquals(72,PicoPad(radius = 0).radius)
    }

    @Test fun noOverlappingOrUnreachableTiles() {
        assertEquals(DeckKey.entries.toSet(),DeckLayout.xrTiles.map { it.key }.toSet())
        for (tile in DeckLayout.xrTiles) {
            assertTrue(tile.x >= 0 && tile.x + tile.w <= DeckLayout.WIDTH)
            assertTrue(tile.y >= 0 && tile.y + tile.h <= DeckLayout.XR_HEIGHT)
            for (other in DeckLayout.xrTiles) if (tile !== other)
                assertTrue("${tile.key} overlaps ${other.key}",tile.x + tile.w <= other.x || other.x + other.w <= tile.x ||
                    tile.y + tile.h <= other.y || other.y + other.h <= tile.y)
        }
    }

    @Test fun circularDeadZoneAndNonFiniteInput() {
        assertEquals(0f,PicoPad.axis(.09f,.09f),0f)
        assertEquals(0f,PicoPad.axis(Float.NaN,1f),0f)
        assertEquals(0f,PicoPad.unit(Float.POSITIVE_INFINITY),0f)
        assertEquals(.7071f,PicoPad.axis(1f,1f),.001f)
        assertEquals(1f,PicoPad.unit(1.7f),0f)
    }

    @Test fun handheldAndHeadsetAreNotConfused() {
        assertTrue(PicoFeatures.isPico("PICO","ByteDance","B3110","swan"))
        assertTrue(PicoFeatures.isPico("","ByteDance","B3110","swan"))
        assertFalse(PicoFeatures.isPico("google","google","Pixel","generic"))
    }
}
