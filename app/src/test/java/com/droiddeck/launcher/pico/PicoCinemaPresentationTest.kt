package com.droiddeck.launcher.pico

import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class PicoCinemaPresentationTest {
    @After fun reset() { PicoCinemaPresentation.state.value = PicoCinemaPresentation.State() }

    @Test fun hidesWindowUntilTheActualOwnerExits() {
        val first = Any()
        val second = Any()
        PicoCinemaPresentation.enter(first)
        PicoCinemaPresentation.enter(second)
        PicoCinemaPresentation.exit(first, "old")
        assertSame(second, PicoCinemaPresentation.state.value.owner)
        assertFalse(PicoCinemaPresentation.consumeSteamVr("old"))
        PicoCinemaPresentation.exit(second, null)
        assertNull(PicoCinemaPresentation.state.value.owner)
    }

    @Test fun steamVrHandoffIsOneShotAndSessionScoped() {
        val owner = Any()
        PicoCinemaPresentation.enter(owner)
        assertFalse(PicoCinemaPresentation.consumeSteamVr("session"))
        PicoCinemaPresentation.exit(owner, "session")
        assertFalse(PicoCinemaPresentation.consumeSteamVr("different"))
        assertTrue(PicoCinemaPresentation.consumeSteamVr("session"))
        assertFalse(PicoCinemaPresentation.consumeSteamVr("session"))
    }

    @Test fun controllerTileEmitsOneRequestPerPress() {
        val pad = PicoPad()
        val tile = DeckLayout.xrTiles.first { it.key == DeckKey.STEAMVR }
        val hand = pad.hands[0]
        hand.active = true
        hand.u = (tile.x + tile.w / 2f) / DeckLayout.WIDTH
        hand.v = (tile.y + tile.h / 2f) / DeckLayout.XR_HEIGHT
        hand.trigger = .8f
        pad.frame(true)
        assertTrue(pad.startSteamVr)
        pad.frame(true)
        assertFalse(pad.startSteamVr)
        pad.frame(false)
        assertFalse(pad.startSteamVr)
    }
}

