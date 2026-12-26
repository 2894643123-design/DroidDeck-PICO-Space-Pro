package com.droiddeck.launcher.pico

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Surface
import com.droiddeck.launcher.input.PadState

internal class PadTestScreen(private val probe: Boolean) {
    private var previousProbe: PicoFeatures.Test? = null
    private var next = 0L
    private val last = PadState()
    private var lastHands = -1
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val background = LinearGradient(0f,0f,1920f,1080f,0xff122841.toInt(),0xff071321.toInt(),Shader.TileMode.CLAMP)
    private val bold = Typeface.create("sans-serif-medium", Typeface.BOLD)

    fun draw(surface: Surface, pad: PicoPad, force: Boolean) {
        val now = SystemClock.uptimeMillis()
        val hands = (if (pad.hands[0].active) 1 else 0) or (if (pad.hands[1].active) 2 else 0)
        val state = pad.state
        val test = if (probe) PicoFeatures.lastTest.value else null
        if (!force && (now < next || hands == lastHands && last.sameReport(state) && test == previousProbe)) return
        previousProbe = test
        last.copyFrom(state); lastHands = hands
        next = now + 50
        val c = surface.lockCanvas(null)
        try {
            paint.shader = background
            c.drawRect(0f,0f,1920f,1080f,paint)
            paint.shader = null
            paint.typeface = bold
            fun text(value: String, x: Float, y: Float, size: Float, color: Long = 0xfff2f7ff) {
                paint.color = color.toInt()
                paint.textSize = size
                c.drawText(value,x,y,paint)
            }
            text("DROIDDECK    /    PICO SPACE",100f,102f,35f,0xff6be4d3)
            text(if (probe) "追踪自检" else "双手柄测试",96f,217f,82f)
            text(if (probe) "放下手柄，举起双手，张开手指后依次捏合、握拳。拿回手柄可退出。"
                else "不需要启动 Steam   ·   使用扳机点选下方按键",100f,295f,37f,0xffb8cede)
            for (i in 0..1) {
                val x = 98f + i*884f
                val ok = pad.hands[i].active
                paint.color = 0xff162f45.toInt()
                c.drawRoundRect(x,356f,x+845,818f,40f,40f,paint)
                text(if (i==0) "左手柄" else "右手柄",x+56f,448f,44f)
                text(if (ok) "已追踪" else "等待追踪",x+602f,444f,34f, if (ok) 0xff78efbc else 0xfff0c984)
                paint.color = 0xff091b2a.toInt()
                c.drawCircle(x+192f,626f,119f,paint)
                paint.color = 0xff6be4d3.toInt()
                val dx = if (i==0) state.leftX else state.rightX
                val dy = if (i==0) state.leftY else state.rightY
                c.drawCircle(x+192f+dx*88,626f+dy*88,29f,paint)
                val held = if (i==0) state.leftTrigger else state.rightTrigger
                text(if (i==0) "LT  左扳机" else "RT  右扳机",x+375,567f,34f)
                paint.color = 0xff081b2a.toInt()
                c.drawRoundRect(x+375,592f,x+780,623f,15f,15f,paint)
                paint.color = 0xff6be4d3.toInt()
                c.drawRoundRect(x+375,592f,x+375+held*405f,623f,15f,15f,paint)
                val keys = if (i==0) listOf(DeckKey.X, DeckKey.Y, DeckKey.LB, DeckKey.L3)
                           else listOf(DeckKey.A,DeckKey.B,DeckKey.RB,DeckKey.R3)
                for ((index,key) in keys.withIndex()) {
                    text(key.label,x+375+index*102f,724f,44f, if (pad.active(key)) 0xff6be4d3 else 0xff7894ab)
                }
            }
            val names = DeckKey.entries.filter { pad.active(it) && it.ordinal <= DeckKey.GUIDE.ordinal }.joinToString("   ") { it.label }
            if (probe) {
                val tiles = listOf("左手" to 64,"右手" to 128,"捏合" to 256,"握拳" to 512,
                    "眼动" to 2,"面捕" to 4,"腿环" to 8,"立体" to 0)
                for ((i,tile) in tiles.withIndex()) {
                    val ok = if (tile.second == 0) test?.depth == true else (test?.live ?: 0) and tile.second != 0
                    text(tile.first + if (ok) "  ✓" else "  …",100f + i*216f,928f,39f,if (ok) 0xff78efbc else 0xffa3b6c9)
                }
            } else text(if (names.isEmpty()) "等待输入" else names.take(50),100f,940f,42f,0xff6be4d3)
            text("右下方选「退出大屏」返回   ·   系统主页键由头显保留",100f,1012f,29f,0xffb8cede)
        } finally {
            surface.unlockCanvasAndPost(c)
        }
    }
}
