package com.droiddeck.launcher.pico

import org.junit.Assert.*
import org.junit.Test

class PicoCinemaGraphicsTest {
    @Test fun optionsAreOptInAndEffectivelyFlatOnly() {
        assertEquals(PicoCinemaGraphics(false, 0), PicoCinemaGraphics.OFF)
        assertEquals(PicoCinemaGraphics.OFF, PicoCinemaGraphics.restore(false, 88))
        val requested = PicoCinemaGraphics(true, 50)
        assertEquals(requested, requested.forSurface(true, false))
        assertEquals(PicoCinemaGraphics.OFF, requested.forSurface(true, true))
        assertEquals(PicoCinemaGraphics.OFF, requested.forSurface(false, false))
        val levels = generateSequence(PicoCinemaGraphics.OFF) { it.nextCas() }.take(5).map { it.cas }.toList()
        assertEquals(listOf(0, 25, 50, 75, 0), levels)
    }

    @Test fun countsUniqueTextureFramesNotCallbacks() {
        val clock = PicoCinemaCadence()
        clock.reset(1_000)
        assertTrue(clock.frame(100L, 2))
        assertFalse(clock.frame(100L, 1))
        assertFalse(clock.frame(80L, 1))
        assertTrue(clock.frame(120L, 1))
        assertNull(clock.sample(5_999))
        assertEquals(PicoCinemaCadence.Sample(5_000, 5, 2), clock.sample(6_000))
        assertFalse(clock.frame(120L, 1))
        assertEquals(0, clock.sample(11_000)?.unique)
    }

    @Test fun cinemaButtonsToggleOnceAndAreNotGamepadInputs() {
        val pad = PicoPad()
        assertTrue("pressed and hover masks must never overlap", DeckKey.entries.size <= 32)
        fun choose(key: DeckKey) {
            val tile = DeckLayout.xrTiles.single { it.key == key }
            val hand = pad.hands[0]
            hand.active = true
            hand.u = (tile.x + tile.w * .5f) / DeckLayout.WIDTH
            hand.v = (tile.y + tile.h * .5f) / DeckLayout.XR_HEIGHT
            hand.trigger = 1f
            pad.frame(true)
            pad.frame(true)
            assertEquals(0f, pad.state.leftTrigger, 0f)
            hand.trigger = 0f
            pad.frame(true)
        }
        choose(DeckKey.ZERO_FG)
        assertTrue(pad.graphics.zeroFg)
        choose(DeckKey.CAS)
        assertEquals(25, pad.graphics.cas)
        assertTrue(pad.graphics.zeroFg)
        choose(DeckKey.ZERO_FG)
        assertFalse(pad.graphics.zeroFg)
        assertEquals(25, pad.graphics.cas)
    }
}
