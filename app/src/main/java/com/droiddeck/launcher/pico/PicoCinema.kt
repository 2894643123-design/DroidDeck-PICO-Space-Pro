package com.droiddeck.launcher.pico

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.droiddeck.launcher.session.SessionState
import com.droiddeck.launcher.wayland.CompositorHost
import com.droiddeck.launcher.wayland.WaylandCompositor
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/** All methods run on the native OpenXR thread that owns the external GL texture. */
internal class PicoCinema(private val context: android.content.Context, private val diagnostic: Boolean, private val probe: Boolean) {
    private val tester = if (diagnostic) PadTestScreen(probe) else null
    private val pendingFrames = AtomicInteger()
    private val cadence = PicoCinemaCadence()
    private val settings = PicoFeatures.prefs(context)
    private var savedGraphics = PicoCinemaGraphics.restore(settings.getBoolean("cinema_zero_fg", false), settings.getInt("cinema_cas", 0))
    private var appliedGraphics: PicoCinemaGraphics? = null
    private var frameGenProblem = 0
    private var lastGraphicsVisual = -1
    private val pad = PicoPad(probe || settings.getBoolean("stereo", false), settings.getInt("depth", 3),
        settings.getInt("plane", 50), settings.getInt("radius", 72), savedGraphics)
    private var model: PicoStereo? = null
    private var previousMode = -1
    private var focusLive = false
    private var stereoLive = false
    private var inference = false
    private var error = false
    private val painter = DeckPainter()
    private val image = Bitmap.createBitmap(DeckLayout.WIDTH, DeckLayout.XR_HEIGHT, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(image)
    private var last = -1L
    private var texture: SurfaceTexture? = null
    private var screen: Surface? = null
    private var attached = false
    private var bridge: PicoSessionInput? = null

    fun create(name: Int): Long {
        val (w, h) = SessionState.outputSize.takeIf { !diagnostic && it.first > 0 && it.second > 0 } ?: (1920 to 1080)
        val factor = minOf(1f, 3840f / w, 2160f / h)
        val width = (w * factor).roundToInt().coerceAtLeast(1)
        val height = (h * factor).roundToInt().coerceAtLeast(1)
        val sink = SurfaceTexture(name)
        texture = sink
        sink.setDefaultBufferSize(width, height)
        sink.setOnFrameAvailableListener({ pendingFrames.incrementAndGet() }, Handler(Looper.getMainLooper()))
        screen = Surface(sink)
        return (width.toLong() shl 32) or height.toLong()
    }

    fun attach(on: Boolean) {
        val target = screen ?: return
        if (on) {
            if (diagnostic) tester?.draw(target, pad, true) else CompositorHost.attachPicoCinema(target)
            appliedGraphics = null
            cadence.reset(SystemClock.elapsedRealtime())
            attached = true
        } else {
            pad.release()
            bridge?.update(this, null)
            bridge = null
            if (attached && !diagnostic) CompositorHost.detachPicoCinema(target)
            appliedGraphics = null
            attached = false
        }
    }

    fun frame(input: FloatArray, transform: FloatArray, focused: Boolean, status: Int): Int {
        val active = focused && attached && !SessionState.suspended && !SessionState.suspending
        for (i in 0..1) {
            val off = i * 8
            with(pad.hands[i]) {
                this.active = input[off] > 0
                buttons = input[off + 1].toInt()
                x = input[off + 2]
                y = input[off + 3]
                trigger = input[off + 4]
                grip = input[off + 5]
                u = input[off + 6]
                v = input[off + 7]
            }
        }
        pad.frame(active)
        if (model?.failed == true || status and 4 != 0) {
            pad.stereo = false
            error = true
        }
        stereoLive = status and 1 != 0
        focusLive = status and 2 != 0
        if (inference && (!pad.stereo || !active)) model?.invalidate()
        inference = pad.stereo && active
        val current = if (active && !diagnostic) SessionState.picoInput else null
        if (current !== bridge) {
            bridge?.update(this, null)
            bridge = current
        }
        if (pad.toggleRoute) bridge?.toggle()
        bridge?.update(this, pad.state)
        val mode = (if (pad.stereo) 128 else 0) or (pad.depth shl 8) or
            (pad.plane shl 12) or (pad.radius shl 20)
        if (mode != previousMode) {
            if (!probe && previousMode != -1) settings.edit().putBoolean("stereo", pad.stereo)
                .putInt("depth", pad.depth).putInt("plane", pad.plane).putInt("radius", pad.radius).apply()
            previousMode = mode
        }
        var flags = pad.size or (if (inference) mode else mode and 128.inv())
        if (pad.center) flags = flags or 8
        if (attached) {
            if (diagnostic) screen?.let { tester?.draw(it, pad, false) }
            else {
                updateGraphics(active)
                WaylandCompositor.nativeVsync(System.nanoTime())
            }
            val callbacks = pendingFrames.getAndSet(0)
            if (callbacks > 0) {
                texture?.let { source ->
                    source.updateTexImage()
                    source.getTransformMatrix(transform)
                    cadence.frame(source.timestamp, callbacks)
                    flags = flags or 16
                }
            }
            if (!diagnostic) sampleGraphics()
        }
        val graphicsVisual = pad.graphics.cas * 16 + (if (pad.graphics.zeroFg) 1 else 0) +
            frameGenProblem.coerceIn(0, 3) * 2 + (if (pad.stereo) 8 else 0)
        val visual = pad.visualBits
        val indicators = status or (if (error) 8 else 0) or (((bridge?.route?.value?.ordinal ?: -1) + 1) shl 4)
        if (last != visual || lastMode != mode || lastIndicators != indicators || lastGraphicsVisual != graphicsVisual) {
            lastGraphicsVisual = graphicsVisual
            last = visual
            lastMode = mode
            lastIndicators = indicators
            flags = flags or 32
        }
        if (pad.leave) flags = flags or 64
        return flags
    }

    private fun updateGraphics(active: Boolean) {
        if (savedGraphics != pad.graphics) {
            savedGraphics = pad.graphics
            settings.edit().putBoolean("cinema_zero_fg", savedGraphics.zeroFg).putInt("cinema_cas", savedGraphics.cas).apply()
        }
        val desired = savedGraphics.forSurface(active, pad.stereo)
        if (appliedGraphics == desired) return
        val surface = screen ?: return
        if (!CompositorHost.applyPicoCinemaGraphics(surface, desired)) return
        appliedGraphics = desired
        frameGenProblem = 0
        cadence.reset(SystemClock.elapsedRealtime())
        Log.i("DroidDeckPico", "Cinema effects ZeroFG=" + (if (desired.zeroFg) "2x-experimental" else "off") + " CAS=" + desired.cas)
    }

    private fun sampleGraphics() {
        val sample = cadence.sample(SystemClock.elapsedRealtime()) ?: return
        val applied = appliedGraphics ?: return
        if (applied == PicoCinemaGraphics.OFF) return
        val stats = if (applied.zeroFg) WaylandCompositor.nativeFrameGenStats() else null
        frameGenProblem = if (applied.zeroFg) WaylandCompositor.nativeFrameGenProblem() else 0
        // Producer window is independent. These are not guaranteed displayed/source game FPS.
        Log.i("DroidDeckPico", "Cinema cadence %dms callbacks=%d uniqueTexture=%d uniqueTextureFps=%.1f ".format(
            java.util.Locale.ROOT, sample.spanMs, sample.callbacks, sample.unique, sample.uniqueFps) +
            "producerSourceFps=" + (stats?.getOrNull(2) ?: 0f) + " producerTotalFps=" + (stats?.getOrNull(3) ?: 0f) +
            " fgProblem=" + frameGenProblem + " CAS=" + applied.cas)
    }

    private var lastMode = -1
    private var lastIndicators = -1

    val steamVrRequested get() = !diagnostic && pad.startSteamVr

    fun bitmap(): Bitmap {
        painter.draw(canvas, DeckLayout.xrTiles, pad::active, pad::hover) { key ->
            when (key) {
                DeckKey.STEREO -> when {
                    error -> "3D 不可用 · 已转 2D"
                    !pad.stereo -> "开启 2D 转 3D"
                    !stereoLive -> "3D 准备中 · 关闭"
                    else -> "3D 深度 ${pad.depth} / 6 · 关闭"
                }
                DeckKey.PLANE -> "零视差  ${pad.plane}%"
                DeckKey.STEAMVR -> if (diagnostic) "SteamVR（测试不可用）" else key.label
                DeckKey.ZERO_FG -> when {
                    diagnostic || pad.stereo -> "补帧：仅平面"
                    !pad.graphics.zeroFg -> "补帧：关"
                    frameGenProblem > 0 -> "补帧：不可用"
                    else -> "ZeroFG 2× 试验"
                }
                DeckKey.CAS -> when {
                    diagnostic || pad.stereo -> "锐化：仅平面"
                    pad.graphics.cas == 0 -> "锐化：关"
                    else -> "CAS " + pad.graphics.cas + "%"
                }
                DeckKey.ROUTE -> if (diagnostic) "手柄自检" else bridge?.route?.value?.label ?: "等待手柄"
                DeckKey.FOCUS -> if (focusLive) "注视高清区  ${pad.radius}%  ·  切换"
                    else "全清晰  ·  预设宽度 ${pad.radius}%"
                else -> key.label
            }
        }
        return image
    }

    fun submit(pixels: java.nio.ByteBuffer): Boolean {
        if (!inference) return false
        val engine = model ?: PicoStereo(context).also { model = it }
        return engine.submit(pixels)
    }

    fun depth(): java.nio.ByteBuffer? = if (inference) model?.take() else null

    fun close() {
        attach(false)
        model?.close()
        screen?.release()
        texture?.setOnFrameAvailableListener(null)
        texture?.release()
        screen = null
        texture = null
        image.recycle()
    }
}
