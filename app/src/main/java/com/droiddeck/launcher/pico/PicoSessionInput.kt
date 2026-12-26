package com.droiddeck.launcher.pico

import com.droiddeck.launcher.input.PadState
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.IdentityHashMap
import kotlin.math.abs

/** Big Picture uses evdev keyboard navigation even before Steam Input finishes configuring the pad. */
internal class PicoSessionInput(
    private val steam: Boolean,
    private val writeKey: (Int, Boolean) -> Unit,
    private val writePad: (PadState?) -> Unit,
) {
    enum class Route(val label: String) {
        STEAM("Steam 导航"), XBOX("Xbox 游戏"), DIRECT("锁定 Xbox")
    }
    val route = MutableStateFlow(if (steam) Route.STEAM else Route.XBOX)
    private val sources = IdentityHashMap<Any, PadState>()
    private val report = PadState()
    private val output = PadState()
    private var pressed = 0
    private var game = !steam
    private var direct = false
    private var closed = false
    private var suppressConfirm = false
    private var suppressBack = false
    private var suppressDirections = false

    @Synchronized fun update(owner: Any, input: PadState?) {
        if (closed) return
        if (input == null) {
            if (sources.remove(owner) == null) return
        } else {
            val existing = sources[owner]
            if (existing != null && existing.sameReport(input)) return
            (existing ?: PadState().also { sources[owner] = it }).copyFrom(input)
        }
        report.clear()
        for (source in sources.values) report.merge(source)
        send()
    }

    @Synchronized fun gameFocused(focused: Boolean) {
        if (!steam || closed || game == focused) return
        game = focused
        change()
    }

    @Synchronized fun toggle() {
        if (!steam || closed) return
        direct = !direct
        change()
    }

    private fun change() {
        val next = if (direct) Route.DIRECT else if (game) Route.XBOX else Route.STEAM
        if ((next == Route.STEAM) != (route.value == Route.STEAM)) {
            suppressConfirm = report.isDown(PadState.A)
            suppressBack = report.isDown(PadState.B)
            suppressDirections = directionsHeld()
        }
        route.value = next
        send()
    }

    private fun directionsHeld() = report.up || report.down || report.left || report.right ||
        abs(report.leftX) > .26f || abs(report.leftY) > .26f

    private fun send() {
        output.copyFrom(report)
        if (suppressConfirm) {
            suppressConfirm = report.isDown(PadState.A)
            output.press(PadState.A, false)
        }
        if (suppressBack) {
            suppressBack = report.isDown(PadState.B)
            output.press(PadState.B, false)
        }
        if (suppressDirections) {
            suppressDirections = directionsHeld()
            clearDirections()
        }
        var mask = 0
        if (route.value == Route.STEAM) {
            fun direction(bit: Int, value: Float): Boolean = value >= if (pressed and bit != 0) .26f else .55f
            val x = output.hatX()
            val y = output.hatY()
            val horizontal = abs(output.leftX) > abs(output.leftY)
            if (x < 0 || x == 0 && horizontal && direction(1, -output.leftX)) mask = mask or 1
            if (x > 0 || x == 0 && horizontal && direction(2, output.leftX)) mask = mask or 2
            if (y < 0 || y == 0 && !horizontal && direction(4, -output.leftY)) mask = mask or 4
            if (y > 0 || y == 0 && !horizontal && direction(8, output.leftY)) mask = mask or 8
            if (output.isDown(PadState.A)) mask = mask or 16
            if (output.isDown(PadState.B)) mask = mask or 32
            output.press(PadState.A, false)
            output.press(PadState.B, false)
            clearDirections()
        }
        setKeys(mask)
        writePad(if (sources.isEmpty()) null else output)
    }

    private fun clearDirections() {
        output.leftX = 0f
        output.leftY = 0f
        output.up = false
        output.down = false
        output.left = false
        output.right = false
    }

    private fun setKeys(mask: Int) {
        if (pressed == mask) return
        val changed = pressed xor mask
        for (i in keys.indices) if ((changed and pressed) and (1 shl i) != 0) writeKey(keys[i], false)
        for (i in keys.indices) if ((changed and mask) and (1 shl i) != 0) writeKey(keys[i], true)
        pressed = mask
    }

    @Synchronized fun release() {
        if (closed) return
        sources.clear()
        report.clear()
        send()
    }

    @Synchronized fun close() {
        release()
        closed = true
    }

    companion object {
        private val keys = intArrayOf(105, 106, 103, 108, 28, 1)
        fun isGame(focused: Long?, other: String?) = when {
            focused == 769L -> false
            focused != null && focused > 0 -> true
            else -> other != null
        }
    }
}
