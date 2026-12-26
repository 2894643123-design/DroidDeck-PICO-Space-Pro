package com.droiddeck.launcher.pico

import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.droiddeck.launcher.runtime.LinuxRuntime
import kotlinx.coroutines.launch

/** Debug-only, DUMP protected. The only allowed input is the fixed, pinned offline bundle. */
class PicoPackageCheckActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val label = TextView(this).apply {
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(0xffddf8ff.toInt())
            setBackgroundColor(0xff0b1d2c.toInt())
            setPadding(42,42,42,42)
        }
        setContentView(label)
        if (savedInstanceState == null) PicoPackages.scan(this)
        lifecycleScope.launch {
            var last = ""
            PicoPackages.progress.collect { progress ->
                val percent = if (progress.percent < 0) "" else "  ${progress.percent}%"
                label.text = "DroidDeck    /    本地组件检查\n\n${progress.stage}$percent"
                if (last != progress.stage || !progress.running) {
                    last = progress.stage
                    Log.i("DroidDeckPico", "Import step=${progress.stage} busy=${progress.running} failed=${progress.failed}")
                }
                if (!progress.running) {
                    val c = applicationContext
                    Log.i("DroidDeckPico", "Import verified linux=${LinuxRuntime.isInstalled(c)} " +
                        "x64=${PicoPackages.installed(c)} perGame=${PicoPackages.selected(c)} " +
                        "arm=${PicoPackages.armInstalled(c)!=null} steam=${!com.droiddeck.launcher.session.SteamClientPrefetch.installPending(c)} " +
                        "updates=${PicoFeatures.automaticUpdates(c)}")
                }
            }
        }
    }
}
