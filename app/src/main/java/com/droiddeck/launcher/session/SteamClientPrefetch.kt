package com.droiddeck.launcher.session

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.droiddeck.launcher.runtime.LinuxNetworkLinkComponent
import com.droiddeck.launcher.runtime.LinuxRuntime
import com.droiddeck.launcher.pico.PicoFeatures
import com.droiddeck.launcher.pico.PicoSteamRoute
import java.io.File
import java.util.Locale
import kotlinx.coroutines.flow.update

/**
 * Downloads Valve's Steam client while the session is stopped, so the first Play does not wait on it.
 * It runs the same droiddeck-steam-install the session runs, which keeps what arrived when it is cut
 * short and resumes from there.
 */
object SteamClientPrefetch {
    private const val TAG = "SteamClientPrefetch"
    private val DOWNLOADING = Regex("""downloading Steam: .*, (\d+) of (\d+) MB""")

    private const val CANCELLED = "cancelled"
    private val lock = Any()
    private var process: Process? = null
    private var cancelled = false
    @Volatile private var thread: Thread? = null
    @Volatile private var packageInstall = false
    internal val route = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    internal val transfer = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    internal data class Reading(val done: Int, val total: Int) {
        val percent get() = (done * 100L / total).toInt()
    }

    internal class Meter {
        private var initial: Reading? = null
        private var startedAt = 0L
        private var lastDone = 0
        private var estimate = ""

        fun show(current: Reading, timeMs: Long): String {
            val first = initial
            val elapsed = timeMs - startedAt
            if (first == null || first.total != current.total || current.done < lastDone || elapsed < 0) {
                initial = current
                startedAt = timeMs
                estimate = ""
            } else if (elapsed >= 5000 && current.done > first.done) {
                val rate = (current.done - first.done) * 1000.0 / elapsed
                val left = kotlin.math.ceil((current.total - current.done) / rate).toInt()
                val eta = if (left < 60) "约 $left 秒" else "约 ${(left + 59L) / 60} 分钟"
                estimate = String.format(Locale.ROOT, "  ·  %.2f MB/s  ·  还需%s", rate, eta)
                initial = current
                startedAt = timeMs
            }
            lastDone = current.done
            return "${current.done} / ${current.total} MB" + if (current.done < current.total) estimate else ""
        }
    }

    internal fun reading(line: String): Reading? {
        val match = DOWNLOADING.find(line) ?: return null
        val done = match.groupValues[1].toIntOrNull() ?: return null
        val total = match.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return Reading(done.coerceAtMost(total), total)
    }

    internal fun parse(line: String) = reading(line)?.let { it.percent to it.total }

    fun running(): Boolean = packageInstall || thread?.isAlive == true

    private const val CACHED = "root/.local/share/Steam/package/droiddeck-cached"

    fun installPending(context: Context): Boolean {
        val root = LinuxRuntime.rootDir(context)
        if (SteamDownloadMonitor.clientInstallPending(root)) return true
        if (!PicoFeatures.spacePro()) return false
        val client = File(root, "root/.local/share/Steam")
        return !File(client, "steamrtarm64/steam").canExecute() || File(client, "package/droiddeck-syncing").exists()
    }

    fun pending(context: Context): Boolean =
        installPending(context) || (!PicoFeatures.spacePro() && !File(LinuxRuntime.rootDir(context), CACHED).isFile)

    /** Stops a running download so a session can take over; the script resumes the partial files. */
    fun cancel() {
        synchronized(lock) {
            cancelled = true
            process?.destroy()
        }
    }

    private fun isCancelled() = synchronized(lock) { cancelled }

    @Synchronized
    fun start(context: Context, label: (Int) -> String, failedLabel: String, afterInstall: (() -> Unit)? = null) {
        if (running() || SessionState.running || !LinuxRuntime.isInstalled(context) || !pending(context) ||
            com.droiddeck.launcher.pico.PicoPackages.progress.value.running) return
        val app = context.applicationContext
        synchronized(lock) { cancelled = false }
        thread = Thread({
            Onboarding.report(Onboarding.Step.STEAM, label(-1), -1)
            val problem = runCatching {
                run(app) { mb, percent -> Onboarding.report(Onboarding.Step.STEAM, label(mb), percent) }
            }.getOrElse { it.message ?: it.javaClass.simpleName }
            synchronized(lock) { process = null }
            route.value = null
            transfer.value = null
            if (problem == null && !pending(app)) Onboarding.finish(Onboarding.Step.STEAM)
            else if (SessionState.running || problem == CANCELLED || isCancelled()) Onboarding.finish(Onboarding.Step.STEAM)
            else Onboarding.fail(Onboarding.Step.STEAM, problem ?: failedLabel)
            val steamReady = !pending(app)
            Onboarding.facts.update { it.copy(steam = steamReady) }
            Onboarding.settle()
            if (steamReady && problem == null && !isCancelled()) afterInstall?.invoke()
        }, "steam-client-prefetch").also { it.start() }
    }

    internal fun installForPackage(context: Context, progress: (Int, Int) -> Unit) {
        synchronized(this) {
            check(!running() && !SessionState.running && LinuxRuntime.isInstalled(context)) { "请等待其他安装任务结束" }
            if (!installPending(context)) return
            synchronized(lock) { cancelled = false }
            packageInstall = true
        }
        try {
            progress(-1, -1)
            val result = run(context, progress)
            check(result == null && !installPending(context)) {
                "Steam 未安装完成。其他组件已保留，可在联网安装中重试下载 Steam 客户端"
            }
        } finally {
            synchronized(lock) { process = null }
            route.value = null
            transfer.value = null
            packageInstall = false
        }
    }

    private fun run(context: Context, progress: (Int, Int) -> Unit): String? {
        if (isCancelled()) return CANCELLED
        val root = LinuxRuntime.rootDir(context)
        LinuxRuntime.writeAccounts(context)
        SessionFiles.stage(context, root)
        val install = installPending(context)
        val cacheProblem = script(context, listOf("--cache"), progress, 0, if (install) 90 else 100)
        // A failed cache transfer can resume. The ZIP installer would download a separate set of files.
        if (cacheProblem == CANCELLED || !install || PicoFeatures.spacePro()) return cacheProblem
        if (!isCancelled()) progress(0, 90)
        return script(context, emptyList(), progress, 90, 100)
    }

    internal fun clientProcess(context: Context, command: List<String>): ProcessBuilder {
        // Before the first session nothing else starts the guest's Android DNS service.
        LinuxNetworkLinkComponent(context, LinuxRuntime.rootDir(context)).prepareResolver()
        val guest = listOf(
            "/usr/bin/env", "-i", "HOME=/root", "USER=root", "PATH=/usr/local/bin:/usr/bin:/bin",
            "LANG=C.UTF-8", "XDG_DATA_HOME=/root/.local/share",
        ) + command
        return ProtonExtras.guestProcess(context, guest)
    }

    private fun script(context: Context, args: List<String>, report: (Int, Int) -> Unit, from: Int, to: Int): String? {
        if (isCancelled()) return CANCELLED
        val child = clientProcess(context, listOf("/usr/local/bin/droiddeck-steam-install") + args).start()
        synchronized(lock) {
            if (cancelled) {
                child.destroy()
                return CANCELLED
            }
            process = child
        }
        val meter = Meter()
        child.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                Log.i(TAG, line)
                PicoSteamRoute.label(line)?.let { route.value = it }
                if (line.endsWith(" applying Steam client packages")) {
                    route.value = null
                    transfer.value = null
                    report(0, 90)
                }
                reading(line)?.let { progress ->
                    transfer.value = meter.show(progress, SystemClock.elapsedRealtime())
                    report(progress.total, from + progress.percent * (to - from) / 100)
                }
            }
        }
        val status = child.waitFor()
        return if (status == 0) null else "droiddeck-steam-install exited $status"
    }
}
