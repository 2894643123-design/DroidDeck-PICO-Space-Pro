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
        val mode: PicoBudgetMode = PicoBudgetMode.SYSTEM,
        val active: Boolean = false,
        val pending: Boolean = false,
        val connectionIssue: Boolean = false,
        val reading: PicoChildLimit.Reading? = null,
        val message: String = "",
    )

    val status = MutableStateFlow(Status())
    val supported get() = Build.VERSION.SDK_INT >= 31 && PicoFeatures.headset()
    private const val AUTO_LIMIT = "picoAutoChildLimit"
    private fun saved(context: Context) = PicoBudgetMode.saved(
        PicoFeatures.spacePro(), PicoFeatures.prefs(context).getBoolean(AUTO_LIMIT, true)
    )
    private fun remember(context: Context, mode: PicoBudgetMode) {
        check(PicoFeatures.prefs(context).edit().putBoolean(AUTO_LIMIT, mode == PicoBudgetMode.AUTO).commit())
    }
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
        var connected = false
        status.value = try {
            WirelessAdbFix.withPairedLoopback(context, port) { shell ->
                connected = true
                action(PicoChildLimit(shell, { save(context, it) }))
            }
        } catch (_: Exception) {
            val recovery = pending(context)
            Status(mode = status.value.mode, pending = recovery, connectionIssue = !connected, message = when {
                recovery -> "原值尚未恢复，请重新连接本机无线调试后点恢复。"
                !WirelessAdbFix.hasPairedLoopback(context) -> "请先完成 DD 本机配对。"
                !connected -> "已保存配对，尚未连通。请检查无线调试主页的连接端口。"
                else -> "本机连接成功，但未能核实上限。请检查系统设置后重试。"
            })
        }
    }

    @Synchronized
    fun select(context: Context, mode: PicoBudgetMode, port: Int? = null) {
        if (!supported || !idle()) return
        if (pending(context)) {
            restore(context, port)
            return
        }
        if (mode == PicoBudgetMode.SYSTEM) {
            remember(context, mode)
            status.value = Status(message = "沿用系统值，DD 不会修改上限。")
            return
        }
        if (mode == PicoBudgetMode.AUTO && !PicoFeatures.spacePro()) return
        runLocal(context, port) { limit ->
            val current = limit.read()
            val allowed = current.eligible && idle()
            if (allowed) remember(context, mode)
            Status(mode = if (allowed) mode else status.value.mode, reading = current, message = when {
                !current.monitored -> "子进程监控已关闭或状态不明，保留现有系统配置。"
                !current.eligible -> "已有不同的系统设置，DD 不会覆盖。"
                !allowed -> "会话已启动，本次未调整。"
                mode == PicoBudgetMode.AUTO -> "自动 64 已开启，每次启动 Steam 会话时重新核验。"
                else -> "已选下次 Steam 会话临时使用 64，启动时将再次核验。"
            })
        }
    }

    @Synchronized
    fun begin(context: Context, generation: Int, stillStarting: () -> Boolean) {
        if (!supported || !stillStarting() || session != null) return
        val preferred = saved(context)
        val mode = if (status.value.mode == PicoBudgetMode.NEXT) PicoBudgetMode.NEXT else preferred
        if (pending(context)) {
            restore(context)
            if (pending(context)) {
                status.value = status.value.copy(mode = preferred)
                session = generation
                return
            }
        }
        if (mode == PicoBudgetMode.SYSTEM || !stillStarting()) return
        if (!WirelessAdbFix.hasPairedLoopback(context)) {
            status.value = Status(mode = preferred, message = "DD 未完成本机配对，本次沿用系统上限。")
            return
        }
        val room = PicoHeadroom.read(context)
        if (room == null || room.issue != null) {
            status.value = Status(mode = preferred,
                message = (room?.issue ?: "无法读取内存状态。") + "本次沿用系统上限。")
            return
        }
        status.value = Status(mode = preferred, message = "正在核验上限…")
        runLocal(context) { limit ->
            check(!pending(context))
            val current = limit.apply(stillStarting)
            val ours = current.effective == 64 && pending(context)
            Status(mode = preferred, active = ours, reading = current, message = if (ours)
                "已核验 64，退出 Steam 会话时恢复原值。"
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

    fun recoverOnStartup(context: Context) {
        if (supported && pending(context)) {
            Thread({ recoverIfIdle(context.applicationContext) }, "pico-limit-recovery").start()
        }
    }

    @Synchronized
    fun recoverIfIdle(context: Context) {
        if (!supported || !idle() || session != null) return
        if (status.value.mode != PicoBudgetMode.NEXT) status.value = status.value.copy(mode = saved(context))
        if (pending(context)) restore(context)
    }

    @Synchronized
    fun retryRecovery(context: Context, port: Int?) {
        if (supported && idle() && session == null && pending(context)) restore(context, port)
    }

    private fun restore(context: Context, port: Int? = null) {
        runLocal(context, port) { limit ->
            val original = journal(context).readFully().decodeToString()
            val actual = limit.restore(original)
            Status(mode = saved(context), pending = pending(context), reading = actual, message = when {
                pending(context) -> "仍待恢复，请检查无线调试连接。"
                actual.override == original && actual.effective == 32 -> "已核验，原上限 32 已恢复。"
                else -> "系统值已由其他操作更改，DD 已保留新值。"
            })
        }
    }
}
