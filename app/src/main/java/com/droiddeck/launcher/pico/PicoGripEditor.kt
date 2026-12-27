package com.droiddeck.launcher.pico

import kotlin.math.abs

internal class PicoGripEditor(start: IntArray, private val save: (IntArray) -> Boolean) {
    companion object {
        const val REDRAW = 1
        const val PREVIEW = 2
        const val SAVED = 4
        const val CANCEL = 8
        const val A = 1
        const val B = 2
        const val X = 4
        const val Y = 8
        const val LT = 16
        const val RT = 32
    }

    private val initial = start.copyOf().also { require(it.size == 12) }
    private val preset = PicoControllerAlignment.psp.values()
    val values = initial.copyOf()
    val changed get() = !values.contentEquals(initial)
    val isPsp get() = values.contentEquals(preset)
    var side = 0
        private set
    var axis = 0
        private set
    var step = 1
        private set
    var hover = -1
        private set
    var error = false
        private set

    var armed = false
        private set
    private var lastButtons = 0
    private var held = -1
    private var repeatAt = 0L
    private var trigger = 0
    private var pressed = -1

    fun pause() {
        armed = false
        hover = -1
        trigger = 0
        pressed = -1
        held = -1
        lastButtons = 0
    }

    private fun repeat(action: Int, now: Long): Boolean {
        if (action < 0) {
            held = -1
            return false
        }
        if (held != action) {
            held = action
            repeatAt = now + 410
            return true
        }
        if (now < repeatAt) return false
        repeatAt = now + if (step == 5) 135 else 92
        return true
    }

    private fun perform(action: Int): Int {
        when (action) {
            0, 1 -> side = action
            2 -> step = 6 - step
            3 -> values.fill(0, side * 6, side * 6 + 6)
            4 -> initial.copyInto(values)
            5 -> return CANCEL
            6 -> {
                if (save(values.copyOf())) return SAVED
                error = true
                return REDRAW
            }
            7 -> {
                val source = (1 - side) * 6
                for (i in 0..5) {
                    val v = values[source + i]
                    values[side * 6 + i] = if (i == 0 || i == 4 || i == 5) -v else v
                }
            }
            8 -> preset.copyInto(values)
            in 10..27 -> {
                axis = (action - 10) / 3
                val index = side * 6 + axis
                val direction = (action - 10) % 3 - 1
                if (direction == 0) return REDRAW
                values[index] = PicoControllerAlignment.limit(axis, values[index] + step * direction)
            }
            else -> return 0
        }
        error = false
        return REDRAW or if (action == 3 || action == 4 || action >= 7) PREVIEW else 0
    }

    fun tick(now: Long, buttons: Int, lx: Float, ly: Float, rx: Float, left: Int, right: Int): Int {
        if (!armed) {
            armed = buttons == 0 && abs(lx) < .35f && abs(ly) < .35f && abs(rx) < .35f
            return if (armed) REDRAW else 0
        }
        val down = buttons and lastButtons.inv()
        lastButtons = buttons
        if (down and (A or B or X or Y) != 0) {
            held = -1
            trigger = 0
            pressed = -1
            if (down and B != 0) return CANCEL
            if (down and A != 0) return perform(6)
            return perform(if (down and Y != 0) 4 else 2)
        }
        if (buttons and trigger == 0) {
            trigger = when {
                down and RT != 0 -> RT
                down and LT != 0 -> LT
                else -> 0
            }
            pressed = if (trigger == RT) right else if (trigger == LT) left else -1
        }
        val hit = when (trigger) {
            LT -> left
            RT -> right
            else -> if (right >= 0) right else left
        }
        val flags = if (hover == hit) 0 else REDRAW
        hover = hit
        if (buttons and (LT or RT) != 0) {
            if (hit < 0 || pressed != hit || trigger == 0) {
                pressed = -1
                held = -1
                return flags
            }
            val edge = down and trigger != 0
            if (hit in 10..27 && (hit - 10) % 3 != 1) {
                if (repeat(hit, now)) return flags or perform(hit)
            } else {
                held = -1
                if (edge) return flags or perform(hit)
            }
            return flags
        }
        val command = when {
            abs(ly) >= .65f && abs(ly) >= abs(lx) -> if (ly > 0) 30 else 31
            abs(lx) >= .65f -> if (lx < 0) 0 else 1
            abs(rx) >= .65f -> 10 + 3 * axis + if (rx < 0) 0 else 2
            else -> -1
        }
        if (!repeat(command, now)) return flags
        if (command == 30 || command == 31) {
            axis = (axis + if (command == 30) 5 else 1) % 6
            return flags or REDRAW
        }
        return flags or perform(command)
    }
}
