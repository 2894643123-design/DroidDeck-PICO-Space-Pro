package com.droiddeck.launcher.pico

import android.content.Context
import com.droiddeck.launcher.core.AddonPack
import com.droiddeck.launcher.core.Hashes
import com.droiddeck.launcher.runtime.LinuxRuntime
import com.droiddeck.launcher.runtime.LinuxRuntimeInstaller
import com.droiddeck.launcher.runtime.RuntimeInstallService
import com.droiddeck.launcher.session.ComponentsManager
import com.droiddeck.launcher.session.ProtonDefault
import com.droiddeck.launcher.session.ProtonExtras
import com.droiddeck.launcher.session.SessionState
import com.droiddeck.launcher.session.SteamClientPrefetch
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

object PicoPackages {
    const val APP_ID = "438100"
    const val PROTON_DIR = "DroidDeck-Proton 11-14.8 x86-64"
    const val PROTON_FILE = "DroidDeck-Proton-11-14.8-x86_64.tar.gz"
    const val ARM_FILE = "DroidDeck-Proton-11-19.5-aarch64.tar.gz"
    const val ARM_BYTES = 672788637L
    const val ARM_HASH = "e72154a6e931128be208cbb490b31fe8b36b647bfa8bfcdf892a89217fa0541a"
    private const val ARM_TAG = "DroidDeck-Proton-11-19.5"
    const val RUNTIME_FILE = "ubuntu-r1-rc7.tar.zst"
    const val RUNTIME_HASH = "f618a68126864707c08bae3e4f1dae49b9335730a39db3d146a746df218aa0a4"
    const val RUNTIME_BYTES = 308229918L
    const val PROTON_HASH = "29a81571975aecca13327c7fdf3b3c1a044c3371a2b36153a3708b4f57984b69"
    private const val PROTON_TAG = "DroidDeck-Proton-11-14.8"
    private const val RUNTIME = "ubuntu-r1-rc7"
    private const val REPO = "https://github.com/Droid-Deck"
    internal val runtime = LinuxRuntimeInstaller.Release(RUNTIME,
        "$REPO/DroidDeck-Components/releases/download/$RUNTIME/$RUNTIME_FILE", RUNTIME_HASH, RUNTIME_BYTES)
    internal val vrc = ProtonExtras.Asset(PROTON_TAG, PROTON_FILE,
        "$REPO/DroidDeck-Proton/releases/download/$PROTON_TAG/$PROTON_FILE",
        null, 560445892L, PROTON_HASH)
    internal val arm = ProtonExtras.Asset(ARM_TAG, ARM_FILE,
        "$REPO/DroidDeck-Proton/releases/download/$ARM_TAG/$ARM_FILE",
        null, ARM_BYTES, ARM_HASH)

    data class Progress(val running: Boolean = false, val stage: String = "", val percent: Int = -1,
                        val failed: Boolean = false, val probing: Boolean = false)
    val progress = MutableStateFlow(Progress())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun offlineDir(context: Context) = context.getExternalFilesDir("pico-import")

    @JvmStatic
    fun copyOffline(context: Context, name: String, sha: String, size: Long, destination: File): Boolean {
        if (name != RUNTIME_FILE && name != PROTON_FILE && name != ARM_FILE) return false
        val root = offlineDir(context) ?: return false
        val file = File(root, name)
        if (!file.isFile || file.length() != size || file.canonicalFile.parentFile != root.canonicalFile) return false
        val temp = File(destination.parentFile, destination.name + ".offline")
        return try {
            file.copyTo(temp, overwrite = true)
            temp.length() == size && Hashes.sha256(temp).equals(sha, true) && temp.renameTo(destination)
        } catch (_: java.io.IOException) {
            false
        } finally { temp.delete() }
    }

    fun selected(context: Context) =
        ProtonDefault.gameChoice(context, APP_ID) == ProtonDefault.GameChoice(false, PROTON_DIR)

    fun installed(context: Context): Boolean = PROTON_DIR in ProtonExtras.installedAll(context,
        ProtonExtras.tools.first { it.id == ProtonExtras.ANTICHEAT })

    fun armInstalled(context: Context): String? =
        ProtonExtras.installed(context,ProtonExtras.tools.first { it.id == ProtonExtras.OWN })

    fun automaticAllowed(context: Context, tool: String): Boolean {
        if (tool != ProtonExtras.OWN && tool != ProtonExtras.ANTICHEAT) return true
        return !PicoFeatures.prefs(context).getBoolean("pin.$tool",false)
    }

    private const val VRCHAT_INITIALIZED = "vrChatProtonInitialized"

    internal fun prepareVrChat(context: Context, newInstall: Boolean = false) {
        val prefs = PicoFeatures.prefs(context)
        val pin = "pin.${ProtonExtras.ANTICHEAT}"
        // Steam removes an applied 'follow default' request from games.json.
        if (!prefs.contains(VRCHAT_INITIALIZED) && !prefs.contains(pin) &&
            !prefs.contains("vrcPrevious") && (newInstall || !ProtonDefault.hasGuestState(context))) {
            ProtonDefault.requestGameIfAbsent(context, APP_ID, ProtonDefault.GameChoice(false, PROTON_DIR))
        }
        check(prefs.edit().putBoolean(VRCHAT_INITIALIZED, true).putBoolean(pin, true).commit()) {
            "无法保存 VRChat 组件状态"
        }
    }

    fun restore(context: Context): String {
        if (SessionState.running || progress.value.running) return "请先结束会话，等待安装完成"
        if (!selected(context)) return "VRChat 已使用其他设置，保留当前选择"
        val prefs = PicoFeatures.prefs(context)
        val dir = prefs.getString("vrcDirectory",null)
        val previous = if (dir == null) null else ComponentsManager.protons(context)
            .firstOrNull { it.dir.name == dir && it.valve == prefs.getBoolean("vrcValve",false) }
        ProtonDefault.requestGame(context, APP_ID, previous)
        prefs.edit().putBoolean(VRCHAT_INITIALIZED, true).remove("vrcPrevious").remove("vrcDirectory").remove("vrcValve").apply()
        return if (previous == null) "VRChat 已恢复跟随默认版本" else "VRChat 已恢复之前的 Proton"
    }

    fun repair(context: Context, withVrChat: Boolean, includeSteam: Boolean = false) =
        execute(context, withVrChat, null, includeSteam)

    @Synchronized
    fun measureClientRoutes(context: Context) {
        if (progress.value.running || !PicoFeatures.spacePro()) return
        val app = context.applicationContext
        val previous = progress.value
        progress.value = Progress(true, "正在比较 Steam 客户端下载线路", probing = true)
        PicoSteamRoute.result.value = null
        scope.launch {
            try {
                PicoSteamRoute.result.value = when {
                    SessionState.running || LinuxRuntimeInstaller.isBusy() || SteamClientPrefetch.running() ||
                        com.droiddeck.launcher.session.Onboarding.active.value.isNotEmpty() -> "请先结束游戏或安装任务"
                    !LinuxRuntime.isInstalled(app) -> "请先安装 Linux"
                    else -> runCatching { PicoSteamRoute.measure(app) }.getOrNull()
                        ?: "本次没有有效测速结果。可稍后重测，下载时仍会自动尝试备用线路。"
                }
            } finally {
                progress.value = previous
            }
        }
    }

    fun importFiles(context: Context, uris: List<android.net.Uri>) {
        val resolver = context.applicationContext.contentResolver
        execute(context, false, uris.map { uri ->
            {
                if (uri.scheme != "content") throw PicoArchive.Rejected("请使用系统文件选择器")
                resolver.openInputStream(uri) ?: throw PicoArchive.Rejected("无法读取文件")
            }
        })
    }

    @Suppress("DEPRECATION")
    fun scan(context: Context) {
        val roots = listOfNotNull(offlineDir(context),
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS))
        val bundle = listOf(PicoArchive.FOUR,PicoArchive.TRIPLE,PicoArchive.BUNDLE).firstNotNullOfOrNull { name ->
            roots.map { File(it,name) }.firstOrNull { it.isFile && it.canRead() }
        }
        val files = if (bundle != null) listOf(bundle) else listOf(RUNTIME_FILE, ARM_FILE, PROTON_FILE,PicoSteam.FILE).mapNotNull { name ->
            roots.map { File(it,name) }.firstOrNull { it.isFile && it.canRead() }
        }
        if (files.isEmpty()) {
            if (!progress.value.running) progress.value = Progress(stage =
                "未找到原名文件。请尝试选择文件，或将 ZIP 放进应用的 files/pico-import 文件夹。", failed = true)
            return
        }
        execute(context, false, files.map { file -> { file.inputStream() } })
    }

    @Synchronized
    private fun execute(context: Context, includeProton: Boolean, sources: List<() -> java.io.InputStream>?,
                        includeSteam: Boolean = false) {
        require(!includeSteam || sources == null)
        if (progress.value.running) return
        val app = context.applicationContext
        progress.value = Progress(true,"正在检查环境")
        scope.launch {
            val finish = RuntimeInstallService.holdForPackage(app, "DroidDeck 组件")
            fun report(stage: String, percent: Int) {
                val next = Progress(true,stage,percent)
                if (next == progress.value) return
                progress.value = next
                RuntimeInstallService.packageProgress(stage,percent)
            }
            try {
                check(!SessionState.running && !LinuxRuntimeInstaller.isBusy() &&
                    !SteamClientPrefetch.running() &&
                    com.droiddeck.launcher.session.Onboarding.active.value.isEmpty()) { "请先结束游戏会话或其他安装任务" }
                val imported = sources?.let {
                    val directory = offlineDir(app) ?: throw PicoArchive.Rejected("无法打开应用专用目录")
                    PicoArchive().unpack(it, directory, ::report)
                }
                val withVrChat = includeProton || imported?.contains(PROTON_FILE) == true
                val withArm = imported == null || ARM_FILE in imported
                val newInstall = !LinuxRuntime.isInstalled(app) && !ProtonDefault.hasGuestState(app)
                if (imported != null && RUNTIME_FILE !in imported && !LinuxRuntime.isInstalled(app)) {
                    progress.value = Progress(stage = "组件已暂存，请先安装 Linux，再选择安装包")
                    return@launch
                }
                report("检查 PRoot 和 DirectAudio",-1)
                for (pack in listOf(AddonPack.PROOT, AddonPack.DIRECTAUDIO)) {
                    check(pack.installed(app) || pack.await(app)) { "缺少 ${pack.name}，请检查网络后重试" }
                }
                if (!LinuxRuntime.isInstalled(app)) {
                    check(app.filesDir.usableSpace > 5L*1024*1024*1024) { "可用存储不足 5 GB" }
                    report("准备 Linux 运行环境",-1)
                    val release = if (imported == null) runtime else LinuxRuntimeInstaller.Release(
                        runtime.version,runtime.url,runtime.sha256,runtime.size,true)
                    check(LinuxRuntimeInstaller.install(app,release) { stage, percent ->
                        if (release.offlineOnly && stage == app.getString(com.droiddeck.launcher.R.string.rtinst_downloading))
                            report("正在读取本地 Linux 原包",-1)
                        else report(stage,percent)
                    }) {
                        "Linux 运行环境安装失败，请检查剩余空间、网络或离线文件"
                    }
                }
                if (withArm) {
                    val tool = ProtonExtras.tools.first { it.id == ProtonExtras.OWN }
                    if (armInstalled(app) == null) {
                        report("准备通用 ARM64 Proton",-1)
                        val error = ProtonExtras.install(app,tool,picoPinned = true,offlineOnly = sources != null,onProgress = ::report)
                        check(error == null) { error.orEmpty() }
                    }
                    check(armInstalled(app) != null) { "ARM64 Proton 尚不可用，请重试" }
                    PicoFeatures.prefs(app).edit().putBoolean("pin.${tool.id}",true).apply()
                }
                if (withVrChat) {
                    if (!installed(app)) {
                        report("准备 VRChat 的 x86_64 Proton",-1)
                        val tool = ProtonExtras.tools.first { it.id == ProtonExtras.ANTICHEAT }
                        val error = ProtonExtras.install(app,tool,picoPinned = true,offlineOnly = sources != null,onProgress = ::report)
                        check(error == null) { error.orEmpty() }
                    }
                    val proton = ComponentsManager.protons(app).firstOrNull { !it.valve && it.dir.name == PROTON_DIR }
                    check(proton != null && installed(app)) { "未找到可用的 11-14.8 x86_64，未更改 VRChat 设置" }
                    check(!SessionState.running) { "已安装，请结束游戏后再选择 VRChat 配置" }
                    prepareVrChat(app, newInstall)
                }
                if (imported?.contains(PicoSteam.FILE) == true) PicoSteam.install(app,::report)
                if (includeSteam) SteamClientPrefetch.installForPackage(app) { mb, percent ->
                    report(when {
                        mb > 0 -> "从 Valve 下载 Steam · $mb MB"
                        mb == 0 -> "正在安装 Steam 客户端"
                        else -> "正在连接 Valve"
                    }, percent)
                }
                val steam = !SteamClientPrefetch.installPending(app)
                val result = when {
                    steam && installed(app) && armInstalled(app) != null -> "Linux、双版本 Proton 和 Steam 已就绪"
                    withVrChat && armInstalled(app) != null -> "Linux 和双版本 Proton 已就绪"
                    withVrChat -> "VRChat 专用版本已就绪，通用 ARM64 Proton 仍可单独安装"
                    steam -> "Steam 客户端已就绪"
                    withArm -> "Linux 与 ARM64 Proton 已就绪"
                    else -> "Linux 运行环境已就绪"
                }
                val onboard = com.droiddeck.launcher.session.Onboarding
                if (LinuxRuntime.isInstalled(app)) onboard.finish(com.droiddeck.launcher.session.Onboarding.Step.RUNTIME)
                if (armInstalled(app) != null) onboard.finish(com.droiddeck.launcher.session.Onboarding.Step.PROTON)
                if (steam) onboard.finish(com.droiddeck.launcher.session.Onboarding.Step.STEAM)
                onboard.recheck(app)
                progress.value = Progress(stage = "$result · 正在重新打开应用", percent = 100)
                PicoRestart.completed()
            } catch (e: Exception) {
                val reason = when (e) {
                    is PicoArchive.Rejected, is IllegalStateException -> e.message ?: "组件检查失败"
                    is java.util.zip.ZipException -> "ZIP 已损坏或已加密，请重新下载未加密的原包"
                    is SecurityException -> "没有读取权限，请重新选择文件"
                    else -> "安装未完成，请检查存储和网络后重试"
                }
                progress.value = Progress(stage = reason,failed = true)
            } finally { finish() }
        }
    }
}
