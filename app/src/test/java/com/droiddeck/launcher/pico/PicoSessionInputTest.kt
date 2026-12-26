package com.droiddeck.launcher.pico

import com.droiddeck.launcher.input.HeldInput
import com.droiddeck.launcher.input.PadState
import org.junit.Assert.*
import org.junit.Test

class PicoSessionInputTest {
    private val keys = mutableListOf<Pair<Int, Boolean>>()
    private val pad = PadState()
    private val input = PicoSessionInput(true, { k, pressed -> keys.add(k to pressed) },
        { if (it != null) pad.copyFrom(it) else pad.clear() })

    @Test fun steamHomeOnlySendsOneCommandAndGamesReceiveXboxAxes() {
        val raw = PadState().apply { leftY = -1f; rightY = .65f; press(PadState.A,true); press(PadState.Y,true) }
        input.update(this,raw)
        input.update(this,raw)
        assertEquals(listOf(103 to true, 28 to true), keys)
        assertFalse(pad.isDown(PadState.A))
        assertTrue(pad.isDown(PadState.Y))
        assertEquals(0f,pad.leftY,0f)
        assertEquals(.65f,pad.rightY,0f)
        input.gameFocused(true)
        assertEquals(listOf(103 to false,28 to false),keys.takeLast(2))
        assertFalse(pad.isDown(PadState.A))
        input.update(this,null)
        input.update(this,raw)
        assertTrue(pad.isDown(PadState.A))
        assertEquals(-1f,pad.leftY,0f)
        input.close()
        input.update(this,raw)
        assertTrue(pad.sameReport(PadState()))
    }

    @Test fun combineRayAndStickAndReleaseEveryOwner() {
        val stick = Any()
        val tile = Any()
        val left = PadState().apply { leftX = -.85f; leftTrigger = .5f }
        val right = PadState().apply { this.left = true; press(PadState.B,true) }
        input.update(stick,left)
        input.update(tile,right)
        input.update(stick,null)
        assertEquals(listOf(105 to true, 1 to true), keys)
        assertEquals(0f,pad.leftTrigger,0f)
        input.update(tile,null)
        assertEquals(listOf(105 to false,1 to false),keys.takeLast(2))
        input.release()
        assertEquals(4,keys.size)
    }

    @Test fun switchingModesDoesNotLeakTheConfirmationIntoTheGame() {
        val raw = PadState().apply { press(PadState.A,true) }
        input.update(this,raw)
        input.toggle()
        assertEquals(PicoSessionInput.Route.DIRECT,input.route.value)
        assertFalse(pad.isDown(PadState.A))
        input.update(this,PadState())
        input.update(this,raw)
        assertTrue(pad.isDown(PadState.A))
        assertEquals(listOf(28 to true,28 to false),keys)
        input.gameFocused(true)
        input.gameFocused(false)
        assertTrue(pad.isDown(PadState.A))
        input.toggle()
        assertFalse(pad.isDown(PadState.A))
        assertEquals(2,keys.size)
    }

    @Test fun leftStickUsesHysteresisAndSendsReleaseBeforeDirectionChanges() {
        for (x in listOf(.4f,.6f,.44f,-.83f,-.25f)) input.update(this,PadState().apply { leftX = x })
        assertEquals(listOf(106 to true,106 to false,105 to true,105 to false),keys)
    }

    @Test fun keyboardAndPadHaveIndependentOwnership() {
        val hold = HeldInput { k,v -> keys += k to v }
        val guest = PicoSessionInput(true, { k,v -> hold.set(256,k,v) }, {})
        hold.set(1,28,true)
        guest.update(this,PadState().apply { press(PadState.A,true) })
        guest.release()
        assertEquals(listOf(28 to true),keys)
        hold.release(1)
        assertEquals(28 to false,keys.last())
    }

    @Test fun bigPictureWinsAgainstAStillRunningBackgroundGame() {
        assertFalse(PicoSessionInput.isGame(769L,"438100"))
        assertTrue(PicoSessionInput.isGame(438100L,null))
        assertFalse(PicoSessionInput.isGame(null,null))
        assertTrue(PicoSessionInput.isGame(null,"438100"))
    }

    @Test fun failedHeadsetLaunchRecoversTheLatestValidPanelWithoutSurfaceRecreation() {
        class Window(var valid: Boolean = true)
        val route = PicoSurfaceRoute<Window>()
        val original = Window()
        val resized = Window()
        val headsetOwner = Any()
        route.enter(headsetOwner, original)
        assertFalse(route.windowInputAllowed.value)
        assertFalse(route.window(resized))
        original.valid = false
        route.destroyed(original)
        assertSame(resized, route.exit(headsetOwner) { it.valid })
        assertTrue(route.windowInputAllowed.value)
        assertFalse(route.immersive)
        assertTrue(route.window(resized))
    }

    @Test fun staleHeadsetExitCannotRestoreInputDuringAReplacementSession() {
        val route = PicoSurfaceRoute<Any>()
        val oldOwner = Any()
        val newOwner = Any()
        val retainedWindow = Any()
        route.enter(oldOwner, retainedWindow)
        route.enter(newOwner, null)
        assertNull(route.exit(oldOwner) { true })
        assertFalse(route.windowInputAllowed.value)
        assertSame(retainedWindow, route.exit(newOwner) { true })
        assertTrue(route.windowInputAllowed.value)
    }

    @Test fun restoreLatestWindowAndIgnoreOldXrExit() {
        val route = PicoSurfaceRoute<Any>()
        val original = Any()
        val replacement = Any()
        val cinema = Any()
        val second = Any()
        route.enter(cinema, original)
        assertFalse(route.window(replacement))
        route.destroyed(original)
        route.enter(second, cinema)
        assertNull(route.exit(cinema){ true })
        assertTrue(route.immersive)
        assertSame(replacement,route.exit(second){ true })
        assertFalse(route.immersive)
        route.enter(cinema,original)
        assertSame(original,route.exit(cinema){ true })
        route.enter(cinema,original)
        assertNull(route.exit(cinema){ false })
        route.enter(cinema,original)
        route.destroyed(original)
        assertNull(route.exit(cinema){ true })
        assertTrue(route.window(replacement))
    }
}
