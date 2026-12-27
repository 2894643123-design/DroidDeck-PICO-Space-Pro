package com.droiddeck.launcher.pico

import android.content.Context
import com.droiddeck.launcher.core.replaceSibling
import com.droiddeck.launcher.session.SteamClientPrefetch
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow

internal object PicoSteamRoute {
    const val KEY = "steamClientRoute"
    val choices = listOf(0 to "自动择优", 1 to "Steam 默认", 2 to "Akamai", 3 to "Fastly")
    private val tokens = listOf("auto", "default", "akamai", "fastly")
    private val sample = Regex("""DDP-ROUTE (default|akamai|fastly) ([1-9][0-9]{0,11})""")
    val result = MutableStateFlow<String?>(null)

    fun choice(context: Context) = PicoFeatures.prefs(context).getInt(KEY, 0).takeIf { it in tokens.indices } ?: 0

    fun publish(context: Context, root: File) {
        if (!PicoFeatures.spacePro()) return
        val home = File(root, "root")
        val file = File(home, ".dd-pico-client-route")
        val data = tokens[choice(context)] + "\n"
        runCatching {
            check(home.canonicalFile == File(root.canonicalFile, "root"))
            val tmp = File.createTempFile(".pico-route-", ".tmp", home)
            try {
                tmp.writeText(data)
                tmp.replaceSibling(file)
            } finally {
                tmp.delete()
            }
        }.onFailure { android.util.Log.w("DroidDeckPico", "Steam client route unavailable") }
    }

    fun label(line: String): String? {
        val token = line.substringAfter("Steam client route: ", "").trim()
        val index = tokens.indexOf(token)
        return choices.getOrNull(index)?.second?.takeIf { index > 0 }
    }

    internal fun summary(lines: Sequence<String>): String? {
        var failure: String? = null
        val speeds = lines.mapNotNull { line ->
            when (line) {
                "DDP-FAIL dns" -> failure = "三条线路都无法解析域名。请检查头显网络或 VPN 后重测。"
                "DDP-FAIL manifest" -> failure = "未取得有效的 Steam 客户端清单。请稍后重测或使用离线包。"
                "DDP-FAIL range" -> failure = "清单已连接，未能在时限内取到完整样本。可尝试正常下载。"
            }
            val (name, speed) = sample.matchEntire(line)?.destructured ?: return@mapNotNull null
            tokens.indexOf(name) to speed.toLong()
        }.distinctBy { it.first }.sortedByDescending { it.second }.toList()
        if (speeds.isEmpty()) return failure
        val readings = speeds.joinToString("  ·  ") { (index, bytes) ->
            val speed = when {
                bytes >= 1_000_000 -> String.format(Locale.ROOT, "%.2f MB/s", bytes / 1_000_000.0)
                else -> String.format(Locale.ROOT, "%.1f KB/s", bytes / 1_000.0)
            }
            "${choices[index].second} $speed"
        }
        return "本次最快 · ${choices[speeds.first().first].second}（${speeds.size}/3 条有效）\n$readings"
    }

    fun measure(context: Context): String? {
        val source = File.createTempFile("steam-route-", ".sh", context.cacheDir)
        try {
            context.assets.open("linuxfs/usr/local/bin/droiddeck-steam-install").use { input ->
                source.outputStream().use { input.copyTo(it) }
            }
            val guest = listOf("/bin/bash", "-s", "--", "--pico-route-test")
            val child = SteamClientPrefetch.clientProcess(context, guest).redirectInput(source).start()
            try {
                if (!child.waitFor(20, TimeUnit.SECONDS) || child.exitValue() != 0) return null
                return child.inputStream.bufferedReader().useLines(::summary)
            } finally {
                if (child.isAlive) child.destroyForcibly()
                child.inputStream.close()
            }
        } finally {
            source.delete()
        }
    }
}
