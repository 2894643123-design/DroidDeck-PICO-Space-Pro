package com.droiddeck.launcher.pico

import com.droiddeck.launcher.input.PadState
import kotlin.math.sqrt

internal enum class DeckKey(val label: String, val pad: Int = -1) {
    A("A", PadState.A), B("B", PadState.B), X("X", PadState.X), Y("Y", PadState.Y),
    LB("LB", PadState.LB), RB("RB", PadState.RB), LT("LT"), RT("RT"),
    LS("左摇杆"), RS("右摇杆"), L3("L3", PadState.L3), R3("R3", PadState.R3),
    UP("↑"), DOWN("↓"), LEFT("←"), RIGHT("→"),
    VIEW("视图", PadState.SELECT), START("菜单", PadState.START), GUIDE("主页", PadState.GUIDE),
    SMALLER("−"), LARGER("＋"), CENTER("居中"), LEAVE("回到窗口"),
    STEREO("2D 转 3D"), LESS("深度 −"), MORE("深度 ＋"), PLANE("零视差"), FOCUS("注视范围"), ROUTE("Steam 导航"), STEAMVR("进入 SteamVR"), ZERO_FG("补帧"), CAS("锐化");

    fun applyTo(target: PadState, x: Float = 0f, y: Float = 0f) {
        when (this) {
            LEFT -> target.left = true
            UP -> target.up = true
            RIGHT -> target.right = true
            DOWN -> target.down = true
            LT -> target.leftTrigger = 1f
            RT -> target.rightTrigger = 1f
            LS -> { target.leftX = x; target.leftY = y }
            RS -> { target.rightX = x; target.rightY = y }
            else -> if (pad >= 0) target.press(pad, true)
        }
    }
}

internal data class Tile(val key: DeckKey, val x: Int, val y: Int, val w: Int = 82, val h: Int = 82) {
    fun contains(px: Float, py: Float) = px >= x && py >= y && px < x + w && py < y + h
}

internal object DeckLayout {
    const val WIDTH = 1728
    const val HEIGHT = 312
    const val XR_HEIGHT = 428
    val tiles = listOf(
        Tile(DeckKey.UP, 114, 25), Tile(DeckKey.LEFT, 24, 115),
        Tile(DeckKey.DOWN, 114, 205), Tile(DeckKey.RIGHT, 204, 115),
        Tile(DeckKey.LS, 329, 66, 170, 170),
        Tile(DeckKey.LT, 526, 59), Tile(DeckKey.LB, 618, 59), Tile(DeckKey.L3, 572, 160),
        Tile(DeckKey.VIEW, 737, 59, 102), Tile(DeckKey.START, 849, 59, 102),
        Tile(DeckKey.GUIDE, 737, 160, 214),
        Tile(DeckKey.RB, 988, 59), Tile(DeckKey.RT, 1080, 59), Tile(DeckKey.R3, 1034, 160),
        Tile(DeckKey.RS, 1189, 66, 170, 170),
        Tile(DeckKey.Y, 1471, 25), Tile(DeckKey.X, 1381, 115),
        Tile(DeckKey.A, 1471, 205), Tile(DeckKey.B, 1561, 115),
    )
    // The XR layout leaves room for the separate display controls at its right edge.
    val xrTiles = tiles.map {
        it.copy(x = it.x * 84 / 100, w = it.w * 84 / 100)
    } + listOf(
        Tile(DeckKey.SMALLER, 1425, 25, 125), Tile(DeckKey.LARGER, 1560, 25, 125),
        Tile(DeckKey.CENTER, 1425, 115, 260), Tile(DeckKey.LEAVE, 1425, 205, 260),
        Tile(DeckKey.STEREO, 20, 320, 215), Tile(DeckKey.LESS, 246, 320, 100),
        Tile(DeckKey.MORE, 357, 320, 100), Tile(DeckKey.PLANE, 468, 320, 171),
        Tile(DeckKey.FOCUS, 650, 320, 205), Tile(DeckKey.ROUTE, 866, 320, 194),
        Tile(DeckKey.STEAMVR, 1071, 320, 208), Tile(DeckKey.ZERO_FG, 1290, 320, 222),
        Tile(DeckKey.CAS, 1523, 320, 185),
    )
    fun at(u: Float, v: Float) = xrTiles.firstOrNull { it.contains(u * WIDTH, v * XR_HEIGHT) }
}

internal class HandSample {
    var active = false
    var buttons = 0
    var x = 0f
    var y = 0f
    var trigger = 0f
    var grip = 0f
    var u = -1f
    var v = -1f
}

internal class PicoPad(
    var stereo: Boolean = false,
    depth: Int = 3,
    plane: Int = 50,
    radius: Int = 72,
    graphics: PicoCinemaGraphics = PicoCinemaGraphics.OFF,
) {
    var graphics = graphics
        private set
    var depth = depth.coerceIn(1, 6)
        private set
    var plane = if (plane in setOf(30, 50, 70)) plane else 50
        private set
    var radius = if (radius in setOf(60, 72, 82)) radius else 72
        private set

    private fun press(key: DeckKey) {
        when (key) {
            DeckKey.SMALLER -> size = (size - 1).coerceAtLeast(0)
            DeckKey.LARGER -> size = (size + 1).coerceAtMost(4)
            DeckKey.CENTER -> center = true
            DeckKey.LEAVE -> leave = true
            DeckKey.ROUTE -> toggleRoute = true
            DeckKey.STEAMVR -> startSteamVr = true
            DeckKey.ZERO_FG -> graphics = graphics.copy(zeroFg = !graphics.zeroFg)
            DeckKey.CAS -> graphics = graphics.nextCas()
            DeckKey.STEREO -> stereo = !stereo
            DeckKey.LESS -> depth = maxOf(1, depth - 1)
            DeckKey.MORE -> depth = minOf(6, depth + 1)
            DeckKey.PLANE -> plane = if (plane >= 70) 30 else plane + 20
            DeckKey.FOCUS -> radius = when (radius) { 60 -> 72; 72 -> 82; else -> 60 }
            else -> Unit
        }
    }
    val hands = arrayOf(HandSample(), HandSample())
    val state = PadState()
    private val captures = arrayOfNulls<Tile>(2)
    private val pulling = BooleanArray(2)
    private val latched = BooleanArray(2)
    private val squeezed = BooleanArray(2)
    private val scratch = PadState()
    var visualBits = 0L
        private set
    var size = 1
        private set
    var toggleRoute = false
        private set
    var startSteamVr = false
        private set
    var center = false
        private set
    var leave = false
        private set

    fun active(key: DeckKey) = visualBits and (1L shl key.ordinal) != 0L
    fun hover(key: DeckKey) = visualBits and (1L shl (32 + key.ordinal)) != 0L

    fun release() {
        toggleRoute = false
        startSteamVr = false
        state.clear()
        captures.fill(null)
        latched.fill(false)
        pulling.fill(false)
        squeezed.fill(false)
        visualBits = 0
        center = false
        leave = false
    }

    fun frame(focused: Boolean) {
        toggleRoute = false
        startSteamVr = false
        if (!focused) { release(); return }
        state.clear()
        visualBits = 0
        center = false
        leave = false
        for (index in 0..1) {
            val hand = hands[index]
            if (!hand.active) {
                captures[index] = null
                pulling[index] = false
                squeezed[index] = false
                latched[index] = false
                continue
            }
            val hit = DeckLayout.at(hand.u, hand.v)
            if (hit != null) visualBits = visualBits or (1L shl (32 + hit.key.ordinal))
            val t = unit(hand.trigger)
            if (!pulling[index] && t >= 0.08f) {
                pulling[index] = true
                captures[index] = hit
            } else if (t <= 0.035f) {
                pulling[index] = false
                captures[index] = null
                latched[index] = false
            }
            val tile = captures[index]
            val inside = hand.u in 0f..1f && hand.v in 0f..1f
            val click = inside && tile != null && t >= if (latched[index]) 0.34f else 0.58f
            if (click && tile != null) {
                if (!latched[index] && hit === tile) press(tile.key)
                val x = (hand.u * DeckLayout.WIDTH - tile.x) * 2f / tile.w - 1f
                val y = (hand.v * DeckLayout.XR_HEIGHT - tile.y) * 2f / tile.h - 1f
                scratch.clear()
                tile.key.applyTo(scratch, axis(x, y), axis(y, x))
                state.merge(scratch)
                visualBits = visualBits or (1L shl tile.key.ordinal)
            }
            latched[index] = click
            squeezed[index] = unit(hand.grip) >= if (squeezed[index]) 0.38f else 0.58f
            scratch.clear()
            val left = index == 0
            if (hand.buttons and 1 != 0) scratch.press(if (left) PadState.L3 else PadState.R3, true)
            if (hand.buttons and 2 != 0) scratch.press(if (left) PadState.X else PadState.A, true)
            if (hand.buttons and 4 != 0) scratch.press(if (left) PadState.Y else PadState.B, true)
            if (hand.buttons and 8 != 0) scratch.press(if (left) PadState.START else PadState.SELECT, true)
            if (squeezed[index]) scratch.press(if (left) PadState.LB else PadState.RB, true)
            val trigger = if (tile != null || hit != null && !pulling[index]) 0f else t
            val x = axis(hand.x, hand.y)
            val y = -axis(hand.y, hand.x)
            if (left) {
                scratch.leftX = x
                scratch.leftY = y
                scratch.leftTrigger = trigger
            } else {
                scratch.rightX = x
                scratch.rightY = y
                scratch.rightTrigger = trigger
            }
            state.merge(scratch)
        }
        for (key in DeckKey.entries) {
            val down = when (key) {
                DeckKey.LT -> state.leftTrigger > 0.08f
                DeckKey.RT -> state.rightTrigger > 0.08f
                DeckKey.LS -> state.leftX != 0f || state.leftY != 0f
                DeckKey.RS -> state.rightX != 0f || state.rightY != 0f
                else -> key.pad >= 0 && state.isDown(key.pad)
            }
            if (down) visualBits = visualBits or (1L shl key.ordinal)
        }
    }

    companion object {
        fun unit(v: Float) = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
        fun axis(value: Float, other: Float): Float {
            if (!value.isFinite() || !other.isFinite()) return 0f
            val length = sqrt(value * value + other * other)
            if (length <= 0.14f || !length.isFinite()) return 0f
            return value / length * ((length - 0.14f) / 0.86f).coerceAtMost(1f)
        }
    }
}
