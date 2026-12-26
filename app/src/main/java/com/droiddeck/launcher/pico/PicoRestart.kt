package com.droiddeck.launcher.pico

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.droiddeck.launcher.FrontEndActivity
import com.droiddeck.launcher.session.SessionState
import java.lang.ref.WeakReference

internal object PicoRestart : Application.ActivityLifecycleCallbacks {
    private val handler = Handler(Looper.getMainLooper())
    private var foreground = WeakReference<Activity>(null)
    private var pending = false
    private val restart = Runnable(::restartIfIdle)

    private fun restartIfIdle() {
        val activity = foreground.get() ?: return
        if (!pending || activity.isFinishing || activity.isDestroyed)
            return
        if (PicoPackages.progress.value.running || com.droiddeck.launcher.session.Onboarding.active.value.isNotEmpty()) {
            handler.postDelayed(restart,1000)
            return
        }
        if (activity !is PicoHubActivity && activity !is FrontEndActivity &&
            activity.javaClass.simpleName != "PicoPackageCheckActivity") return
        pending = false
        if (SessionState.running || SessionState.savingSnapshot) return
        val intent = Intent.makeRestartActivityTask(ComponentName(activity,PicoHubActivity::class.java))
            .putExtra("installed",true)
        activity.startActivity(intent)
    }

    fun completed() {
        handler.post {
            pending = true
            handler.removeCallbacks(restart)
            handler.postDelayed(restart,1350)
        }
    }

    override fun onActivityResumed(activity: Activity) {
        foreground = WeakReference(activity)
        if (pending) { handler.removeCallbacks(restart); handler.postDelayed(restart,750) }
    }

    override fun onActivityPaused(activity: Activity) {
        if (foreground.get() === activity) foreground.clear()
    }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
