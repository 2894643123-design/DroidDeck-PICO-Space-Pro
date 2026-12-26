package com.droiddeck.launcher.pico

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.droiddeck.launcher.QuestXrActivity

class PicoSensorCheckActivity : ComponentActivity() {
    private var launched = false
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        openCheck()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "本机追踪自检\n\n眼动、面捕和双手追踪可能需要系统授权。拒绝后仍可测试其余功能。\n\n自检只检查有效帧，不保存追踪数值，不向 VRChat 发送。"
            gravity = Gravity.CENTER
            setPadding(48,48,48,48)
            setTextColor(0xffe0f5ff.toInt())
            setBackgroundColor(0xff102536.toInt())
            textSize = 21f
        })
        if (savedInstanceState != null) return
        val needed = listOf(PicoFeatures.EYES,PicoFeatures.FACE,PicoFeatures.HANDS).filter {
            PicoFeatures.permissionKnown(this,it) && !PicoFeatures.granted(this,it)
        }
        if (needed.isEmpty()) openCheck() else permissions.launch(needed.toTypedArray())
    }

    private fun openCheck() {
        if (launched || isFinishing) return
        launched = true
        PicoFeatures.lastTest.value = null
        startActivity(Intent(this,QuestXrActivity::class.java).putExtra(PicoFeatures.CINEMA,true)
            .putExtra("pico_test",true).putExtra("pico_check_sensors",true))
        finish()
    }
}
