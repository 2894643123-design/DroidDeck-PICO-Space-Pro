package com.droiddeck.launcher.pico

import android.content.Context
import com.droiddeck.launcher.core.Hashes
import com.droiddeck.launcher.runtime.LinuxRuntime
import com.droiddeck.launcher.session.ProtonExtras
import com.droiddeck.launcher.session.SessionFiles
import com.droiddeck.launcher.session.SessionState
import com.droiddeck.launcher.session.SteamClientPrefetch
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

internal object PicoSteam {
    const val FILE = "Steam-Linux-ARM64-1793740892-personal.zip"
    const val SIZE = 684768065L
    const val SHA = "54f62bfa90667a96e8578bcef3d4d5050cb5307d8aa94104b53395bf03a33523"

    fun install(context: Context, progress: (String,Int) -> Unit): Boolean {
        if (!SteamClientPrefetch.installPending(context)) return false
        check(!SessionState.running && !SteamClientPrefetch.running()) { "请退出 Steam 并等待正在进行的下载完成" }
        val root = LinuxRuntime.rootDir(context)
        val home = File(root,"root")
        val client = File(home,".local/share/Steam")
        val pkg = File(client,"package")
        check(!File(home,".dd-steam-repair").exists() && !File(pkg,"droiddeck-syncing").exists()) {
            "Steam 正在修复或同步，请先完成原有任务"
        }
        check(!File(pkg,"droiddeck-installed").exists() && !File(pkg,"bannerlator-installed").exists() &&
            (!File(client,"steamrtarm64/steam").exists() || File(pkg,".dd-pico-installing").isFile)) {
            "检测到另一个 Steam 安装，已保留现有文件。可通过 Steam 自身修复"
        }
        check(root.usableSpace > 5L * 1024 * 1024 * 1024) { "安装 Steam 需要至少 5 GiB 可用空间" }
        LinuxRuntime.writeAccounts(context)
        SessionFiles.stage(context,root)
        val staging = File(home,".dd-pico-client-" + UUID.randomUUID())
        check(staging.mkdir()) { "无法创建 Steam 暂存目录" }
        try {
            progress("复核 Steam 官方分包",0)
            val local = File(staging,"parts.zip")
            val source = File(requireNotNull(PicoPackages.offlineDir(context)),FILE)
            source.inputStream().buffered().use { input ->
                local.outputStream().buffered().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var bytes = 0L
                    while (true) {
                        val length = input.read(buffer)
                        if (length < 0) break
                        bytes += length
                        check(bytes <= SIZE) { "Steam 分包大小有误" }
                        output.write(buffer,0,length)
                    }
                }
            }
            check(local.length() == SIZE && Hashes.sha256(local).equals(SHA,true)) { "Steam 分包校验失败，请重新导入" }
            context.assets.open("pico/steam-preapply.py").use { sourceScript ->
                File(staging,"preapply.py").outputStream().use { sourceScript.copyTo(it) }
            }
            val script = context.assets.open("pico/steam-offline.sh").bufferedReader().use { it.readText() }.replace("\r\n","\n")
            val guest = listOf("/usr/bin/env","-i","HOME=/root","USER=root",
                "PATH=/usr/local/bin:/usr/bin:/bin","LANG=C.UTF-8","XDG_DATA_HOME=/root/.local/share",
                "/bin/bash","-eu","-c",script,"pico-steam","/root/" + staging.name)
            check(!SessionState.running && !SteamClientPrefetch.running()) { "会话已启动，稍后可重新导入" }
            val child = ProtonExtras.guestProcess(context,guest).start()
            var step = "启动 Linux"
            var good = false
            try {
                child.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (line.startsWith("DDP-PART ")) {
                            val part = line.split(' ')
                            val index = part.getOrNull(1)?.toIntOrNull() ?: 0
                            val total = part.getOrNull(2)?.toIntOrNull() ?: 0
                            if (total == 34 && index in 1..total) {
                                step = "解压 Steam 第 $index / $total 个分包"
                                progress("正在$step",35 + (index-1) * 56 / total)
                            }
                        }
                        when (line) {
                            "DDP-STEP archives" -> { step = "读取 34 个分包"; progress("正在$step",15) }
                            "DDP-STEP client" -> { step = "解压 Steam 客户端"; progress("正在$step",35) }
                            "DDP-STEP check" -> { step = "检查 Steam 启动文件"; progress("正在$step",92) }
                            "DDP-STEP ready" -> good = true
                        }
                    }
                }
                check(child.waitFor(30,TimeUnit.SECONDS) && child.exitValue() == 0 && good &&
                    !SteamClientPrefetch.pending(context) && File(client,"steamrtarm64/steam").canExecute() &&
                    File(pkg, "droiddeck-cached").readText().trim() == "1793740892") {
                    "Steam 在「$step」时未完成，请检查空间后重新导入"
                }
            } finally {
                if (child.isAlive) child.destroy()
            }
            return true
        } finally {
            staging.deleteRecursively()
        }
    }
}
