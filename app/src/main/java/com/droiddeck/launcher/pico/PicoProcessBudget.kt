package com.droiddeck.launcher.pico

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import com.droiddeck.launcher.core.WirelessAdbFix
import com.droiddeck.launcher.session.SessionPhase
import com.droiddeck.launcher.session.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

internal object PicoProcessBudget {
    data class Status(
        val armed: Boolean = false,
        val active: Boolean = false,
        val pending: Boolean = false,
        val reading: PicoChildLimit.Reading? = null,
        val message: String = "",
    )

    val status = MutableStateFlow(Status())
    val supported get() = Build.VERSION.SDK_INT >= 31 && PicoFeatures.headset()
    private var session: Int? = null

    private fun idle() = !SessionState.running && SessionState.phase != SessionPhase.STOPPING
    private fun journal(context: Context) = AtomicFile(File(context.noBackupFilesDir, "pico-child-limit"))
    private fun pending(context: Context) = journal(context).baseFile.exists()

    private fun save(context: Context, value: String?) {
        val file = journal(context)
        if (value == null) {
            file.delete()
            check(!file.baseFile.exists())
            return
        }
        require(value == "null" || value == "32")
        val stream = file.startWrite()
        try {
            stream.write(value.toByteArray())
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        check(file.readFully().decodeToString() == value)
    }

    private fun runLocal(context: Context, port: Int? = null, action: (PicoChildLimit) -> Status) {
        status.value = try {
            WirelessAdbFix.withPairedLoopback(context, port) { shell ->
                action(PicoChildLimit(shell, { save(context, it) }))
            }
        } catch (_: Exception) {
            val recovery = pending(context)
            Status(pending = recovery, message = if (recovery) "原值尚未恢复，请重新连接本机无线调试后点恢复。"
                else "未能核实上限。请检查本机无线调试配对和连接端口，或使用电脑 USB 工具。")
        }
    }

    @Synchronized
    fun select(context: Context, arm: Boolean, port: Int? = null) {
        if (!supported || !idle()) return
        if (pending(context)) {
            restore(context, port)
            return
        }
        if (!arm) {
            status.value = Status(message = "沿用系统值，DD 不会修改上限。")
            return
        }
        runLocal(context, port) { limit ->
            val current = limit.read()
            val canArm = current.eligible && idle()
            Status(armed = canArm, reading = current, message = when {
                !current.monitored -> "子进程监控已关闭或状态不明，保留现有系统配置。"
                !current.eligible -> "已有不同的系统设置，DD 不会覆盖。"
                !canArm -> "会话已启动，本次未调整。"
                else -> "已选下次 Steam 会话临时使用 64，启动时将再次核验。"
            })
        }
    }

    @Synchronized
    fun begin(context: Context, generation: Int, stillStarting: () -> Boolean) {
        if (!supported || !status.value.armed || !stillStarting()) return
        status.value = Status(message = "正在核验上限…")
        runLocal(context) { limit ->
            check(!pending(context))
            val current = limit.apply(stillStarting)
            val ours = current.effective == 64 && pending(context)
            if (ours) session = generation
            Status(active = ours, reading = current, message = if (ours) "已核验 64，退出 Steam 会话时恢复原值。"
                else "没有应用临时上限，沿用系统设置。")
        }
        if (pending(context)) session = generation
    }

    @Synchronized
    fun end(context: Context, generation: Int) {
        if (session != generation) return
        session = null
        if (pending(context)) restore(context)
    }

    @Synchronized
    fun recoverIfIdle(context: Context) {
        if (supported && idle() && session == null && pending(context)) restore(context)
    }

    private fun restore(context: Context, port: Int? = null) {
        runLocal(context, port) { limit ->
            val original = journal(context).readFully().decodeToString()
            val actual = limit.restore(original)
            Status(pending = pending(context), reading = actual, message = when {
                pending(context) -> "仍待恢复，请检查无线调试连接。"
                actual.override == original && actual.effective == 32 -> "已核验，原上限 32 已恢复。"
                else -> "系统值已由其他操作更改，DD 已保留新值。"
            })
        }
    }
}
