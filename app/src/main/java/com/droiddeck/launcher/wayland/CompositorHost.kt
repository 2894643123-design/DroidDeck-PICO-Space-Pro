package com.droiddeck.launcher.wayland

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Choreographer
import android.view.Surface
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SessionState

object CompositorHost {
    @Volatile
    private var started = false

    @Volatile
    var displayChoice: String? = null

    @Volatile
    private var vsyncRunning = false

    @Volatile
    private var ownVsyncThread = true

    private val vsyncThread: HandlerThread by lazy {
        HandlerThread("droiddeck-vsync", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    }
    private val vsyncHandler: Handler by lazy { Handler(vsyncThread.looper) }

    @Volatile
    private var vsyncGeneration = 0

    private fun postVsync(generation: Int) {
        val choreographer = Choreographer.getInstance()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            choreographer.postVsyncCallback { data ->
                if (generation != vsyncGeneration) return@postVsyncCallback
                val lines = data.frameTimelines
                val line = data.preferredFrameTimeline
                val period = if (lines.size > 1) {
                    lines[1].expectedPresentationTimeNanos - lines[0].expectedPresentationTimeNanos
                } else {
                    0L
                }
                WaylandCompositor.nativeFrameTimeline(line.expectedPresentationTimeNanos, line.deadlineNanos, period)
                WaylandCompositor.nativeVsync(data.frameTimeNanos)
                if (vsyncRunning) postVsync(generation)
            }
            return
        }
        choreographer.postFrameCallback { frameTimeNanos ->
            if (generation != vsyncGeneration) return@postFrameCallback
            WaylandCompositor.nativeVsync(frameTimeNanos)
            if (vsyncRunning) postVsync(generation)
        }
    }

    @Synchronized
    fun startOrAttach(
        context: android.content.Context,
        surface: Surface,
        xdgRuntimeDir: String,
        driverPath: String?,
        libraryName: String?,
        nativeLibDir: String,
        outputWidth: Int,
        outputHeight: Int,
        refreshHz: Float,
        fpsLimit: Int,
        layerFpsLimit: Int = fpsLimit,
    ): Boolean {
        WaylandCompositor.nativeSetClockControl(java.io.File(context.filesDir, "${com.droiddeck.launcher.runtime.LinuxRuntime.DIR}/tmp/.dd-clock").path)
        ownVsyncThread = SessionPrefs.vsyncThread(context)
        WaylandCompositor.nativeSetRenderOnCommit(SessionPrefs.renderOnCommit(context))
        blackFrameInsertion = SessionPrefs.blackFrameInsertion(context)
        WaylandCompositor.nativeSetBlackFrameInsertion(blackFrameInsertion)
        pace(refreshHz, fpsLimit, layerFpsLimit)
        if (!SessionState.running) WaylandCompositor.nativeSetOutputSize(outputWidth, outputHeight)
        if (started) {
            if (!picoSurface.window(surface)) return false
            attached = surface
            WaylandCompositor.nativeSetSurface(surface)
            resumeVsync()
            return false
        }
        com.droiddeck.launcher.gpu.TpUbwcHint.applyToProcess(context)
        WaylandCompositor.nativeStartWithSurface(
            surface, xdgRuntimeDir, driverPath, libraryName, nativeLibDir,
            SessionPrefs.displayDriverFromAuto(context),
        )
        attached = surface
        started = true
        resumeVsync()
        return true
    }

    private var blackFrameInsertion = false
    private var pictureHolds = 0

    private fun pace(refreshHz: Float, fpsLimit: Int, layerFpsLimit: Int) {
        WaylandCompositor.nativeSetFpsLimit(fpsLimit)
        WaylandCompositor.nativeSetLayerFrameRate(SessionPrefs.layerFrameRate(layerFpsLimit, refreshHz, blackFrameInsertion))
        WaylandCompositor.nativeSetOutputRefreshRate(refreshHz)
        SessionState.refreshHz = refreshHz
    }

    @Synchronized
    fun updatePacing(refreshHz: Float, fpsLimit: Int, layerFpsLimit: Int = fpsLimit) {
        if (started) pace(refreshHz, fpsLimit, layerFpsLimit)
    }

    @Synchronized
    fun setBlackFrameInsertion(on: Boolean, refreshHz: Float, fpsLimit: Int, layerFpsLimit: Int = fpsLimit) {
        blackFrameInsertion = on
        WaylandCompositor.nativeSetBlackFrameInsertion(on)
        if (started) pace(refreshHz, fpsLimit, layerFpsLimit)
    }

    /** Presents only pictures until the matching release; false when nothing is strobing. */
    @Synchronized
    fun holdPicture(): Boolean {
        if (!started || !blackFrameInsertion) return false
        if (pictureHolds++ == 0) WaylandCompositor.nativeSetPictureHold(true)
        return true
    }

    @Synchronized
    fun releasePicture() {
        if (pictureHolds == 0) return
        if (--pictureHolds == 0) WaylandCompositor.nativeSetPictureHold(false)
    }

    @Synchronized
    fun resize(surface: Surface, rearm: () -> Unit) {
        if (!started || !picoSurface.window(surface)) return
        WaylandCompositor.nativeSetFrameGenArmed(false, 0, 0)
        WaylandCompositor.nativeLog("screen", "surface resized: rebinding the window, frame generation re-armed after")
        WaylandCompositor.nativeSetSurface(null)
        attached = surface
        WaylandCompositor.nativeSetSurface(surface)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(rearm, 600)
    }

    @Synchronized
    fun rearmFrameGen(rearm: () -> Unit) {
        if (!started || picoSurface.immersive) return
        WaylandCompositor.nativeSetFrameGenArmed(false, 0, 0)
        WaylandCompositor.nativeLog("screen", "presenting window changed: frame generation re-armed")
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(rearm, 600)
    }

    private var attached: Surface? = null
    private val picoSurface = com.droiddeck.launcher.pico.PicoSurfaceRoute<Surface>()
    val picoWindowInputAllowed get() = picoSurface.windowInputAllowed

    @Synchronized
    fun attachPicoCinema(surface: Surface) {
        check(started && surface.isValid) { "PICO screen unavailable" }
        WaylandCompositor.nativeSetPicoSteamVr(false)
        picoSurface.enter(surface, attached)
        pauseVsync()
        attached = surface
        WaylandCompositor.nativeSetSurface(surface)
    }

    @Synchronized
    internal fun applyPicoCinemaGraphics(surface: Surface, graphics: com.droiddeck.launcher.pico.PicoCinemaGraphics): Boolean {
        if (!started || attached !== surface || !picoSurface.owns(surface)) return false
        WaylandCompositor.nativeSetCas(graphics.cas > 0, graphics.cas)
        if (graphics.zeroFg) {
            WaylandCompositor.nativeSetFrameGenEngine(WaylandCompositor.FG_ENGINE_ZEROFG)
            // This SurfaceTexture uses the window swapchain, not the native layer pacer.
            WaylandCompositor.nativeSetFrameGenPacer(false)
            WaylandCompositor.nativeSetFrameGenTuning(1f, SessionState.refreshHz.coerceAtLeast(60f))
            WaylandCompositor.nativeSetFrameGenArmed(true, 2, 0)
        } else {
            WaylandCompositor.nativeSetFrameGenArmed(false, 0, 0)
        }
        return true
    }

    @Synchronized
    internal fun withWindowGraphics(apply: () -> Unit): Boolean {
        if (picoSurface.immersive) return false
        apply()
        return true
    }

    @Synchronized
    fun detachPicoCinema(surface: Surface) {
        if (!picoSurface.owns(surface)) return
        if (started && attached === surface) {
            WaylandCompositor.nativeSetFrameGenArmed(false, 0, 0)
            WaylandCompositor.nativeSetCas(false, 0)
        }
        val original = picoSurface.exit(surface) { it.isValid }
        if (!started || attached !== surface) return
        attached = original
        WaylandCompositor.nativeSetSurface(original)
        if (original == null) return
        WaylandCompositor.nativeVsync(System.nanoTime())
        resumeVsync()
        android.util.Log.i("DroidDeckPico", "Window surface restored")
    }

    @Synchronized
    fun attachXr(picoOwner: Any? = null) {
        check(started) { "DroidDeck compositor is not running" }
        if (picoOwner == null) picoSurface.reset() else picoSurface.enter(picoOwner, attached)
        WaylandCompositor.nativeSetPicoSteamVr(picoOwner != null)
        pauseVsync()
        attached = null
        WaylandCompositor.nativeSetSurface(null)
    }

    @Synchronized
    fun detachPicoXr(owner: Any) {
        if (!picoSurface.owns(owner)) return
        val window = picoSurface.exit(owner) { it.isValid }
        WaylandCompositor.nativeSetPicoSteamVr(false)
        if (!started || window == null) return
        attached = window
        WaylandCompositor.nativeSetSurface(window)
        WaylandCompositor.nativeVsync(System.nanoTime())
        resumeVsync()
        android.util.Log.i("DroidDeckPico", "Window surface restored after SteamVR")
    }

    @Synchronized
    fun detach(surface: Surface?) {
        if (!started) return
        if (surface == null) {
            picoSurface.reset()
            WaylandCompositor.nativeSetPicoSteamVr(false)
        } else picoSurface.destroyed(surface)
        if (surface != null && attached != null && attached !== surface) return
        attached = null
        pauseVsync()
        WaylandCompositor.nativeSetSurface(null)
    }

    private fun resumeVsync() {
        if (vsyncRunning) return
        val generation = ++vsyncGeneration
        vsyncRunning = true
        WaylandCompositor.nativeLog("screen", if (ownVsyncThread) "screen tick runs on its own display-priority thread" else "screen tick runs on the main thread")
        if (!ownVsyncThread) {
            val main = android.os.Looper.getMainLooper()
            if (android.os.Looper.myLooper() == main) postVsync(generation)
            else Handler(main).post { if (generation == vsyncGeneration && vsyncRunning) postVsync(generation) }
            return
        }
        vsyncHandler.post { postVsync(generation) }
    }

    private fun pauseVsync() {
        vsyncRunning = false
    }

    @Synchronized
    fun newSession() {
        picoSurface.reset()
        WaylandCompositor.nativeSetPicoSteamVr(false)
        WaylandCompositor.nativeSetClockControl(null)
        if (started) WaylandCompositor.nativeResetFirstFrame()
    }

    val isStarted: Boolean get() = started
}
