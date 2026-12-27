package com.droiddeck.launcher.pico

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager

internal enum class PicoBudgetMode {
    SYSTEM, NEXT, AUTO;

    companion object {
        fun saved(spacePro: Boolean, enabled: Boolean) = if (spacePro && enabled) AUTO else SYSTEM
    }
}

internal data class PicoHeadroom(
    val available: Long,
    val threshold: Long,
    val lowMemory: Boolean,
    val thermal: Int?,
) {
    val low get() = lowMemory || available <= threshold
    val hot get() = thermal != null && thermal >= PowerManager.THERMAL_STATUS_SEVERE
    val issue get() = when {
        hot -> "系统报告严重发热，请等头显降温。"
        low -> "系统可用内存不足，请先退出其他应用。"
        else -> null
    }

    val description: String get() {
        val heat = when (thermal) {
            null -> "热状态未知"
            PowerManager.THERMAL_STATUS_NONE -> "热状态正常"
            PowerManager.THERMAL_STATUS_LIGHT -> "轻度发热"
            PowerManager.THERMAL_STATUS_MODERATE -> "中度发热"
            else -> "严重发热"
        }
        return "可用内存 ${available / 1048576} MiB · $heat"
    }

    companion object {
        fun read(context: Context): PicoHeadroom? = runCatching {
            val info = ActivityManager.MemoryInfo()
            checkNotNull(context.getSystemService(ActivityManager::class.java)).getMemoryInfo(info)
            check(info.availMem > 0 && info.threshold >= 0)
            val thermal = if (Build.VERSION.SDK_INT >= 29) runCatching {
                context.getSystemService(PowerManager::class.java)?.currentThermalStatus
            }.getOrNull() else null
            PicoHeadroom(info.availMem, info.threshold, info.lowMemory, thermal)
        }.getOrNull()
    }
}
