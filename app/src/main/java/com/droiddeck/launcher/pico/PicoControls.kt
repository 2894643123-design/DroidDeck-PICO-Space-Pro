package com.droiddeck.launcher.pico

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import com.droiddeck.launcher.input.PadState

internal class DeckPainter {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun draw(canvas: Canvas, tiles: List<Tile>, pressed: (DeckKey) -> Boolean, hover: (DeckKey) -> Boolean,
             label: (DeckKey) -> String = { it.label }) {
        canvas.drawColor(0xff09141f.toInt())
        ink.style = Paint.Style.FILL
        for (tile in tiles) {
            val (key, x, y, w, h) = tile
            val action = key.ordinal >= DeckKey.SMALLER.ordinal
            val active = pressed(key)
            val over = hover(key)
            val accent = when (key) {
                DeckKey.A -> 0xff78efa6.toInt()
                DeckKey.B -> 0xffff8880.toInt()
                DeckKey.X -> 0xff8bc3ff.toInt()
                DeckKey.Y -> 0xffffcf71.toInt()
                DeckKey.LEAVE -> 0xffffb1aa.toInt()
                else -> if (action) 0xffb0d7ff.toInt() else 0xffe6eefb.toInt()
            }
            val r = if (key == DeckKey.LS || key == DeckKey.RS || key.ordinal <= DeckKey.Y.ordinal)
                w / 2f else 18f
            ink.color = when {
                active -> 0xff65e2d1.toInt()
                over -> 0xff275b75.toInt()
                action -> 0xff172f47.toInt()
                else -> 0xff1b3042.toInt()
            }
            canvas.drawRoundRect(x.toFloat(), y.toFloat(), (x+w).toFloat(), (y+h).toFloat(), r, r, ink)
            if (over) {
                ink.style = Paint.Style.STROKE
                ink.color = Color.WHITE
                ink.strokeWidth = 3f
                canvas.drawRoundRect(x.toFloat(), y.toFloat(), (x+w).toFloat(), (y+h).toFloat(), r, r, ink)
                ink.style = Paint.Style.FILL
            }
            ink.color = if (active) 0xff06232b.toInt() else accent
            val text = label(key)
            ink.textSize = if (text.length == 1) 44f else 30f
            val measured = ink.measureText(text)
            if (measured > w - 12) ink.textSize *= (w - 12) / measured
            canvas.drawText(text, x + w * 0.5f, y + h * 0.5f - (ink.ascent() + ink.descent()) * 0.5f, ink)
        }
    }
}

internal class PicoControls(context: Context, private val pad: PicoSessionInput) : View(context) {
    private val painter = DeckPainter()
    private val presses = mutableMapOf<Int, Tile>()
    private val state = PadState()
    private val scratch = PadState()

    init {
        contentDescription = "Xbox 手柄补键，拖动左、右摇杆，点按或按住其他按钮"
        isClickable = true
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.scale(width.toFloat() / DeckLayout.WIDTH, height.toFloat() / DeckLayout.HEIGHT)
        painter.draw(canvas, DeckLayout.tiles, { key -> presses.values.any { it.key == key } }, { false })
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width == 0 || height == 0) return false
        fun x(i: Int) = event.getX(i) / width * DeckLayout.WIDTH
        fun y(i: Int) = event.getY(i) / height * DeckLayout.HEIGHT
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                release()
                return true
            }
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val tile = DeckLayout.tiles.firstOrNull { it.contains(x(index), y(index)) }
                if (tile != null) presses[event.getPointerId(index)] = tile
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_UP -> presses.remove(event.getPointerId(index))
        }
        state.clear()
        for ((id, tile) in presses) {
            val i = event.findPointerIndex(id)
            if (i == -1) continue
            val dx = (x(i) - tile.x) * 2f / tile.w - 1f
            val dy = (y(i) - tile.y) * 2f / tile.h - 1f
            scratch.clear()
            tile.key.applyTo(scratch, PicoPad.axis(dx, dy), PicoPad.axis(dy, dx))
            state.merge(scratch)
        }
        pad.update(this, state)
        invalidate()
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
    fun release() {
        presses.clear()
        pad.update(this, null)
        invalidate()
    }
    override fun onDetachedFromWindow() { release(); super.onDetachedFromWindow() }
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        if (!hasWindowFocus) release()
        super.onWindowFocusChanged(hasWindowFocus)
    }
}
