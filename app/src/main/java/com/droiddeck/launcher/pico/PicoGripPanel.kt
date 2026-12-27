package com.droiddeck.launcher.pico

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface

internal class PicoGripPanel {
    private class Button(val id: Int, val x: Int, val y: Int, val w: Int, val h: Int) {
        val cx = x + w / 2f
        val cy = y + h / 2f
    }

    companion object {
        const val WIDTH = 1440
        const val HEIGHT = 720

        private val buttons = buildList {
            add(Button(0, 738, 22, 134, 72))
            add(Button(1, 884, 22, 134, 72))
            add(Button(8, 1030, 22, 166, 72))
            add(Button(2, 1208, 22, 200, 72))
            add(Button(3, 32, 484, 184, 78))
            add(Button(7, 228, 484, 228, 78))
            add(Button(4, 468, 484, 276, 78))
            add(Button(5, 756, 484, 298, 78))
            add(Button(6, 1068, 484, 340, 78))
            for (i in 0..5) {
                val x = if (i < 3) 32 else 736
                val y = 164 + i % 3 * 102
                val id = 10 + i * 3
                add(Button(id, x, y, 144, 90))
                add(Button(id + 1, x + 154, y, 364, 90))
                add(Button(id + 2, x + 528, y, 144, 90))
            }
        }

        fun hit(x: Float, y: Float): Int {
            if (x !in 0f..1f || y !in 0f..1f) return -1
            val px = x * WIDTH
            val py = y * HEIGHT
            return buttons.firstOrNull {
                px >= it.x && px < it.x + it.w && py >= it.y && py < it.y + it.h
            }?.id ?: -1
        }

        private val axes = arrayOf("X", "Y", "Z", "RX", "RY", "RZ")
        private val labels = arrayOf("左右", "上下", "前后", "俯仰", "偏航", "翻滚")
        private val minus = arrayOf("左移", "下移", "前移", "下压", "右转", "右倾")
        private val plus = arrayOf("右移", "上移", "后移", "上抬", "左转", "左倾")
        private val white = 0xfff5faff.toInt()
        private val muted = 0xffb7ccde.toInt()
        private val mint = 0xff72ecda.toInt()
        private val lilac = 0xffc5bdff.toInt()
        private val ink = 0xff07242c.toInt()
    }

    private val image = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(image)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val gradient = LinearGradient(
        0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), 0xf1112637.toInt(), 0xed0c1224.toInt(), Shader.TileMode.CLAMP
    )

    fun draw(
        values: IntArray, side: Int, axis: Int, step: Int, hover: Int, changed: Boolean, error: Boolean,
        armed: Boolean, isPsp: Boolean
    ): Bitmap {
        image.eraseColor(Color.TRANSPARENT)
        paint.shader = gradient
        paint.color = Color.WHITE
        canvas.drawRoundRect(2f, 2f, 1438f, 718f, 36f, 36f, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = 0xff42617b.toInt()
        canvas.drawRoundRect(2f, 2f, 1438f, 718f, 36f, 36f, paint)
        paint.color = mint
        paint.strokeWidth = 4f
        canvas.drawCircle(60f, 58f, 20f, paint)
        canvas.drawLine(32f, 58f, 48f, 58f, paint)
        canvas.drawLine(72f, 58f, 88f, 58f, paint)
        canvas.drawLine(60f, 30f, 60f, 46f, paint)
        canvas.drawLine(60f, 70f, 60f, 86f, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(60f, 58f, 4f, paint)
        text("Quest 手柄校准", 104f, 58f, 44f, white, Paint.Align.LEFT, true)
        val status = when {
            !armed -> "请松开按键和摇杆"
            error -> "保存失败，请重试"
            changed -> "未保存"
            else -> "未修改"
        }
        val statusColor = when {
            !armed -> 0xffffd37c.toInt()
            error -> 0xffffa59e.toInt()
            changed -> 0xffffd37c.toInt()
            else -> muted
        }
        paint.color = statusColor
        canvas.drawCircle(451f, 58f, 6f, paint)
        text(status, 470f, 58f, 28f, statusColor, Paint.Align.LEFT)
        section(32f, "位置", "±120 mm", mint)
        section(736f, "角度", "±60°", lilac)
        val hand = side.coerceIn(0, 1)
        for (button in buttons) {
            val over = hover == button.id
            when (button.id) {
                0, 1 -> {
                    val active = hand == button.id
                    tile(button, over, if (active) mint else 0xff22374d.toInt())
                    text(if (button.id == 0) "左手" else "右手", button.cx, button.cy, 34f,
                        if (active) ink else white, bold = true)
                }
                2 -> action(button, over, "X", "步长 ${if (step == 5) 5 else 1}")
                3 -> action(button, over, null, if (hand == 0) "左手归零" else "右手归零")
                4 -> action(button, over, "Y", "撤销本次")
                5 -> action(button, over, "B", "取消并退出")
                6 -> action(button, over, "A", "保存并退出")
                7 -> action(button, over, null, if (hand == 0) "套用右手镜像" else "套用左手镜像")
                8 -> {
                    tile(button, over, if (isPsp) mint else 0xff22374d.toInt())
                    text("PSP 预设", button.cx, button.cy, 31f, if (isPsp) ink else white, bold = true)
                }
                else -> {
                    val i = (button.id - 10) / 3
                    val limit = if (i < 3) 120 else 60
                    val value = values.getOrElse(hand * 6 + i) { 0 }.coerceIn(-limit, limit)
                    axisButton(button, i, value, axis == i, over)
                }
            }
        }
        paint.color = 0xff3a5068.toInt()
        paint.strokeWidth = 2f
        canvas.drawLine(32f, 586f, 1408f, 586f, paint)
        for (x in 368..1072 step 352) canvas.drawLine(x.toFloat(), 608f, x.toFloat(), 687f, paint)
        hint(192f, "指向按钮按扳机", "长按加减连续调整")
        hint(544f, "左摇杆", "上下选轴  ·  左右换手")
        hint(896f, "右摇杆", "左右调整数值")
        hint(1248f, "X 切换步长", "A 保存  ·  B 取消")
        return image
    }

    private fun section(x: Float, title: String, range: String, color: Int) {
        text(title, x, 130f, 32f, color, Paint.Align.LEFT, true)
        paint.color = 0xff42617b.toInt()
        paint.strokeWidth = 2f
        canvas.drawLine(x + 84f, 130f, x + 498f, 130f, paint)
        text(range, x + 672f, 130f, 28f, muted, Paint.Align.RIGHT)
    }

    private fun hint(x: Float, title: String, help: String) {
        text(title, x, 627f, 30f, white, bold = true)
        text(help, x, 670f, 28f, muted)
    }

    private fun axisButton(b: Button, i: Int, value: Int, selected: Boolean, over: Boolean) {
        val role = (b.id - 10) % 3
        val accent = if (i < 3) mint else lilac
        val base = when {
            selected && i < 3 -> 0xff164848.toInt()
            selected -> 0xff393862.toInt()
            role == 1 -> 0xff16293e.toInt()
            else -> 0xff243b52.toInt()
        }
        tile(b, over, base, if (selected && role == 1) accent else null)
        if (role == 1) {
            val sign = if (value > 0) "+" else if (value < 0) "−" else ""
            val unit = if (i < 3) " mm" else "°"
            text(axes[i], b.x + 48f, b.cy, 32f, accent, bold = true)
            text(labels[i], b.x + 119f, b.cy, 31f, white)
            val magnitude = kotlin.math.abs(value)
            text(sign + magnitude + unit, b.x + 343f, b.cy, if (magnitude >= 100) 34f else 38f,
                white, Paint.Align.RIGHT, true)
        } else {
            val increment = role == 2
            val x = if (increment) b.cx + 41f else b.cx - 41f
            paint.color = accent
            paint.strokeWidth = 5f
            canvas.drawLine(x - 11f, b.cy, x + 11f, b.cy, paint)
            if (increment) canvas.drawLine(x, b.cy - 11f, x, b.cy + 11f, paint)
            text(if (increment) plus[i] else minus[i], if (increment) b.cx - 18f else b.cx + 18f,
                b.cy, 32f, white, bold = true)
        }
    }

    private fun action(b: Button, over: Boolean, key: String?, title: String) {
        val primary = b.id == 6
        tile(b, over, if (primary) mint else 0xff22374d.toInt())
        val fg = if (primary) ink else white
        if (key != null) {
            val x = b.x + if (b.id == 2) 49f else 45f
            paint.color = when (key) {
                "A" -> ink
                "B" -> 0xffffb4aa.toInt()
                "Y" -> 0xffffd37c.toInt()
                else -> 0xff9fcfff.toInt()
            }
            canvas.drawCircle(x, b.cy, 22f, paint)
            text(key, x, b.cy, 28f, if (primary) mint else ink, bold = true)
        }
        text(title, b.cx + if (key == null) 0f else 27f, b.cy, 32f, fg, bold = true)
    }

    private fun tile(b: Button, over: Boolean, fill: Int, outline: Int? = null) {
        val x = b.x.toFloat()
        val y = b.y.toFloat()
        paint.color = when {
            over && fill == mint -> 0xffacfced.toInt()
            over -> 0xff305976.toInt()
            else -> fill
        }
        canvas.drawRoundRect(x, y, x + b.w, y + b.h, 18f, 18f, paint)
        if (over || outline != null) {
            paint.color = if (over) Color.WHITE else outline ?: white
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (over) 5f else 3f
            canvas.drawRoundRect(x + 2f, y + 2f, x + b.w - 2f, y + b.h - 2f, 16f, 16f, paint)
            paint.style = Paint.Style.FILL
        }
    }

    private fun text(
        value: String, x: Float, y: Float, size: Float, color: Int,
        align: Paint.Align = Paint.Align.CENTER, bold: Boolean = false
    ) {
        paint.color = color
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else medium
        paint.textSize = size
        paint.textAlign = align
        canvas.drawText(value, x, y - (paint.ascent() + paint.descent()) * 0.5f, paint)
    }

    fun close() {
        if (!image.isRecycled) {
            canvas.setBitmap(null)
            image.recycle()
        }
    }
}
