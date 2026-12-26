package com.droiddeck.launcher

import android.app.NativeActivity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.widget.Toast
import com.droiddeck.launcher.gpu.SteamVr
import com.droiddeck.launcher.pico.PicoCinemaPresentation
import com.droiddeck.launcher.pico.PicoCinema
import com.droiddeck.launcher.pico.PicoControllerAlignment
import com.droiddeck.launcher.pico.PicoFeatures
import com.droiddeck.launcher.pico.PicoPackages
import com.droiddeck.launcher.pico.PicoSteamVrRenderTarget
import com.droiddeck.launcher.pico.PicoVrChatVrs
import com.droiddeck.launcher.pico.PicoVrChatPerformance
import com.droiddeck.launcher.pico.PicoSessionChecks
import com.droiddeck.launcher.session.QuestExperimental
import com.droiddeck.launcher.session.SessionService
import com.droiddeck.launcher.session.SessionState
import com.droiddeck.launcher.session.SteamGameProcess
import com.droiddeck.launcher.session.xr.XrLayerSource
import com.droiddeck.launcher.session.xr.XrPanels
import com.droiddeck.launcher.wayland.CompositorHost
import com.droiddeck.launcher.wayland.WaylandCompositor

class QuestXrActivity : NativeActivity(), XrLayerSource {
    private var steamVrStarted = false
    @Volatile private var closing = false
    @Volatile private var nativeExitRequested = false
    @Volatile private var vrChatActive = false
    @Volatile private var resumedForTracking = false
    @Volatile private var steamVrStatus = SteamVr.Status.UNAVAILABLE
    private var sessionId: String? = null
    private var cinema: PicoCinema? = null
    private var diagnostic = false
    private var vrsFlags = 0
    private var vrsOnlyTest = false
    private var cinemaMode = false
    private var nextSteamVrCheck = 0L
    @Volatile private var requestedSteamVr = false
    override fun onCreate(savedInstanceState: Bundle?) {
        // NativeActivity opens the library itself, but the layer host's JNI methods resolve only
        // through a System.loadLibrary.
        System.loadLibrary("droiddeckxr")
        sessionId = SessionState.sessionId
        cinemaMode = intent.getBooleanExtra(PicoFeatures.CINEMA, false)
        diagnostic = intent.getBooleanExtra("pico_test", false) &&
            (cinemaMode || (BuildConfig.DEBUG && PicoFeatures.headset() && !SessionState.running))
        if (!cinemaMode && PicoFeatures.headset()) {
            vrsOnlyTest = !diagnostic && PicoSessionChecks.enabled(this, "DD_PICO_VRC_VRS=gaze")
            vrsFlags = when {
                !diagnostic -> PicoVrChatVrs.options(this)
                BuildConfig.DEBUG && intent.getBooleanExtra("pico_vrs_probe", false) -> PicoVrChatVrs.FIXED_FLAG
                else -> 0
            }
            if (vrsFlags != 0) PicoVrChatVrs.last.value = null
        }
        if (cinemaMode && !diagnostic) PicoCinemaPresentation.enter(this)
        if (!diagnostic) SessionService.setXrActivityVisible(this, true)
        super.onCreate(savedInstanceState)
    }

    fun onXrActive(active: Boolean) {
        if (diagnostic) {
            cinema?.attach(active)
            return
        }
        if (cinema == null && QuestExperimental.isSupported()) XrPanels.setDrawing(active)
        if (!active) cinema?.attach(false)
        if (active) {
            check(CompositorHost.isStarted) { "DroidDeck compositor is not running" }
            SessionService.resume(this)
            WaylandCompositor.nativeSetCardboard(false, 1, 0.064f, 3f, 4f, 0f, 0f, 90f, 0f, 0f, false, 0f)
            WaylandCompositor.nativeSetFrameGenArmed(false, 0, 0)
            WaylandCompositor.nativeSetZeroCopy(false)
            cinema?.attach(true) ?: CompositorHost.attachXr(this.takeIf { PicoFeatures.headset() })
            WaylandCompositor.nativeVsync(System.nanoTime())
            if (cinema == null) check(WaylandCompositor.nativeWaitSurface(3000)) { "XR frame GPU handshake timed out" }
        }
        SessionService.setXrActivityVisible(this, active)
        if (active && cinema == null) startSteamVr()
    }

    private fun sensorCheck() = diagnostic && intent.getBooleanExtra("pico_check_sensors",false)

    fun onPicoControllerDevice(): Boolean = PicoFeatures.headset()

    fun onPicoControllerAlignment(): IntArray = PicoControllerAlignment.nativeValues(this)
    fun onPicoPeripheralDivisor(): Int = PicoSteamVrRenderTarget.peripheral(
        PicoFeatures.prefs(this).getInt(PicoSteamVrRenderTarget.PERIPHERY_KEY, PicoSteamVrRenderTarget.PERIPHERY_DEFAULT)
    )

    fun onPicoFocusRange(): Int = PicoSteamVrRenderTarget.focusRange(
        PicoFeatures.prefs(this).getInt(PicoSteamVrRenderTarget.FOCUS_RANGE_KEY, PicoSteamVrRenderTarget.FOCUS_REFERENCE)
    )

    fun onPicoRefreshRate(): Int = com.droiddeck.launcher.pico.PicoSteamVrRefreshRate.clean(
        PicoFeatures.prefs(this).getInt(com.droiddeck.launcher.pico.PicoSteamVrRefreshRate.KEY, com.droiddeck.launcher.pico.PicoSteamVrRefreshRate.defaultValue)
    )

    @androidx.annotation.Keep
    fun onPicoLegacyVrcftNames(): String = PicoFeatures.prefs(this)
        .getString(PicoFeatures.LEGACY_NAMES_KEY, "").orEmpty().take(4096)

    fun onPicoOptions(): Int {
        if (diagnostic && !cinemaMode) return 32 or vrsFlags
        if (vrsOnlyTest) return vrsFlags
        if (sensorCheck()) {
            var flags = 32 or PicoFeatures.SEND_BODY or PicoFeatures.MORE_JOINTS
            if (PicoFeatures.available(this,PicoFeatures.EYES)) flags = flags or PicoFeatures.FOVEATE or PicoFeatures.SEND_GAZE
            if (PicoFeatures.available(this,PicoFeatures.FACE)) flags = flags or PicoFeatures.SEND_FACE
            if (PicoFeatures.available(this,PicoFeatures.HANDS)) flags = flags or PicoFeatures.LEFT_HAND or PicoFeatures.RIGHT_HAND
            return flags
        }
        return PicoFeatures.options(this, cinemaMode) or vrsFlags
    }

    @androidx.annotation.Keep
    fun onPicoVrsStatus(verified: Boolean, scene: Int, applied: Int, fresh: Int) {
        if (!diagnostic && vrsFlags != 0) {
            PicoVrChatVrs.last.value = PicoVrChatVrs.Status(
                verified, vrsFlags and PicoVrChatVrs.TRACKED_FLAG != 0, scene, applied, fresh
            )
        }
    }

    fun onPicoCapabilities(requested: Int, ready: Int, live: Int) {
        if (diagnostic && !cinemaMode) return
        if (sensorCheck()) {
            Log.i("DroidDeckPico", "Local probe ready=$ready valid=$live")
            val current = PicoFeatures.lastTest.value ?: PicoFeatures.Test(0,0)
            PicoFeatures.lastTest.value = current.copy(ready=current.ready or ready, live=current.live or live)
            return
        }
        val kind = if (intent.getBooleanExtra(PicoFeatures.CINEMA, false)) "cinema" else "vr"
        PicoFeatures.prefs(this).edit().putInt("$kind.requested", requested)
            .putInt("$kind.ready", ready).putInt("$kind.live", live).apply()
    }

    fun onPicoCreate(texture: Int): Long = PicoCinema(applicationContext, diagnostic, sensorCheck()).also { cinema = it }.create(texture)

    fun onPicoFrame(input: FloatArray, transform: FloatArray, focused: Boolean, status: Int): Int {
        if (closing || !diagnostic && !sessionAlive()) return 64
        if (diagnostic && focused) {
            val current = PicoFeatures.lastTest.value ?: PicoFeatures.Test(0,0)
            val hands = current.hands or (if (input[0] > 0) 1 else 0) or (if (input[8] > 0) 2 else 0)
            val depth = current.depth || status and 1 != 0
            if (hands != current.hands || depth != current.depth)
                PicoFeatures.lastTest.value = current.copy(depth = depth, hands = hands)
        }
        val deck = checkNotNull(cinema)
        val flags = deck.frame(input, transform, focused, status)
        if (!diagnostic && focused && SessionState.mode == SessionService.MODE_STEAM) {
            val now = SystemClock.elapsedRealtime()
            val guestRequest = if (now < nextSteamVrCheck) false else {
                nextSteamVrCheck = now + 350
                com.droiddeck.launcher.session.QuestSteamVrLaunch.takeRequest(this)
            }
            if ((guestRequest || deck.steamVrRequested) && !closing) {
                closing = true
                requestedSteamVr = true
                Log.i("DroidDeckPico", "Cinema hands off to immersive SteamVR")
                runOnUiThread { finishAfterXrCleanup() }
                return flags or 64
            }
        }
        return flags
    }

    fun onPicoSubmit(frame: java.nio.ByteBuffer): Boolean = cinema?.submit(frame) == true
    fun onPicoDepth(): java.nio.ByteBuffer? = cinema?.depth()

    fun onPicoBitmap(): android.graphics.Bitmap = checkNotNull(cinema).bitmap()

    fun onPicoDestroy() {
        cinema?.close()
        cinema = null
    }

    private fun startSteamVr() {
        if (!steamVrStarted) {
            steamVrStarted = true
            Thread({
                try {
                    val started = synchronized(steamVrLock) {
                        if (closing || !sessionAlive()) false else {
                            steamVrOwner = this
                            if (PicoFeatures.headset()) {
                                if (!PicoVrChatVrs.publish(this, vrsFlags))
                                    Log.w("DroidDeckPico", "VRS scene check unavailable")
                                PicoVrChatPerformance.publish(this)
                                if (!PicoSteamVrRenderTarget.publish(this))
                                    Log.w("DroidDeckPico", "Using native SteamVR render recommendation: could not publish PICO setting")
                            } else PicoSteamVrRenderTarget.clear(this)
                            SteamVr.run(this, "start")
                        }
                    }
                    if (!started) {
                        if (!closing) leaveXr("SteamVR start failed", sessionAlive())
                        return@Thread
                    }
                    val watch = QuestSteamVrWatch(SystemClock.elapsedRealtime())
                    val needsFace = PicoFeatures.headset() && onPicoOptions() and PicoFeatures.SEND_FACE != 0
                    var vrChatPid: String? = null
                    while (!closing) {
                        if (!sessionAlive()) {
                            leaveXr("Steam session ended", false)
                            break
                        }
                        val pausedBefore = guestPaused()
                        val status = SteamVr.status(this)
                        val paused = pausedBefore || guestPaused()
                        if (!paused) steamVrStatus = status
                        if (!paused && PicoFeatures.headset() && status == SteamVr.Status.RUNNING)
                            PicoVrChatPerformance.sample(this)
                        if (needsFace) {
                            vrChatPid = if (!paused && status == SteamVr.Status.RUNNING)
                                SteamGameProcess.runningPid(PicoPackages.APP_ID, vrChatPid) else null
                            vrChatActive = vrChatPid != null
                        }
                        if (watch.stopped(SystemClock.elapsedRealtime(), status, paused)) {
                            leaveXr("SteamVR stopped or did not finish starting", true)
                            break
                        }
                        Thread.sleep(1000)
                    }
                } finally {
                    vrChatActive = false
                    synchronized(steamVrLock) {
                        if (steamVrOwner === this) {
                            if (sessionAlive()) SteamVr.run(this, "stop")
                            PicoSteamVrRenderTarget.clear(this)
                            steamVrOwner = null
                        }
                    }
                }
            }, "quest-steamvr-start").start()
        }
    }

    private fun guestPaused() = SessionState.suspending || SessionState.suspended || SessionState.resuming

    private fun sessionAlive() = SessionState.running && !SessionState.stopRequested &&
        sessionId != null && SessionState.sessionId == sessionId

    private fun leaveXr(reason: String, failed: Boolean) {
        Log.w("DroidDeckXR", reason)
        closing = true
        runOnUiThread {
            if (failed) Toast.makeText(this, R.string.cardboard_steamvr_failed, Toast.LENGTH_LONG).show()
            finishAfterXrCleanup()
        }
    }

    @androidx.annotation.Keep
    fun onPicoRuntimeFlags(): Int =
        (if (nativeExitRequested) 1 else 0) or (if (resumedForTracking && vrChatActive && !closing) 2 else 0) or
            (if (vrsFlags != 0 && resumedForTracking && !closing && steamVrStatus == SteamVr.Status.RUNNING) 4 else 0)

    @androidx.annotation.Keep
    fun onPicoFaceTeardownAllowed(): Boolean = !isDestroyed

    override fun onResume() {
        super.onResume()
        resumedForTracking = true
    }

    override fun onPause() {
        resumedForTracking = false
        super.onPause()
    }

    private fun finishAfterXrCleanup() {
        if (isFinishing || isDestroyed) return
        if (!PicoFeatures.headset()) {
            finish()
            return
        }
        if (nativeExitRequested) return
        nativeExitRequested = true
        Handler(Looper.getMainLooper()).postDelayed({
            if (!isFinishing && !isDestroyed) finish()
        }, 2500L)
    }

    fun onXrFrame(frameTimeNanos: Long) {
        if (diagnostic) return
        WaylandCompositor.nativeVsync(frameTimeNanos)
    }

    fun onXrStatus(): Int = steamVrStatus.ordinal

    fun onXrHostBuffers(state: java.nio.ByteBuffer, control: java.nio.ByteBuffer) {
        runOnUiThread { if (!closing) XrPanels.attach(this, state, control) }
    }

    fun onXrHostFrame() = XrPanels.frame()

    override val context: android.content.Context get() = this
    override fun createLayer(width: Int, height: Int) = nativeCreateLayer(width, height)
    override fun layerSurface(id: Int) = nativeLayerSurface(id)
    override fun destroyLayer(id: Int) = nativeDestroyLayer(id)
    override fun setOrbImage(image: android.graphics.Bitmap) = nativeSetOrbImage(image)
    override fun leave() {
        closing = true
        runOnUiThread { finishAfterXrCleanup() }
    }

    private external fun nativeCreateLayer(width: Int, height: Int): Int
    private external fun nativeLayerSurface(id: Int): Surface?
    private external fun nativeDestroyLayer(id: Int)
    private external fun nativeSetOrbImage(image: android.graphics.Bitmap)

    override fun onDestroy() {
        closing = true
        if (!diagnostic) XrPanels.detach()
        if (!diagnostic) SessionService.setXrActivityVisible(this, false)
        super.onDestroy()
        if (!cinemaMode && !diagnostic && PicoFeatures.headset()) CompositorHost.detachPicoXr(this)
        if (cinemaMode && !diagnostic) PicoCinemaPresentation.exit(this, sessionId.takeIf { requestedSteamVr && sessionAlive() })
    }

    override fun onStop() {
        if (!diagnostic) SessionService.setXrActivityVisible(this, false)
        super.onStop()
    }

    companion object {
        private val steamVrLock = Any()
        private var steamVrOwner: QuestXrActivity? = null
    }
}
