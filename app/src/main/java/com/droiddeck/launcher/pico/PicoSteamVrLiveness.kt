package com.droiddeck.launcher.pico

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes

internal object PicoSteamVrLiveness {
    private val focus = Regex("""\{"serverPid":([1-9][0-9]{0,8}),"scenePid":[0-9]{1,10},"dashboard":(?:true|false)\}\n""")

    // A missing or stale focus file is inconclusive. The guest remains the authority on startup and shutdown.
    fun confirmed(files: File, uid: Int, proc: File = File("/proc")): Boolean = runCatching {
        val dir = File(files, ".wayland-rt/droiddeck-steamvr").toPath()
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return false
        val active = Files.readAttributes(dir.resolve("active"), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (!active.isRegularFile || active.size() != 0L) return false
        val state = dir.resolve("scene-focus.json")
        val info = Files.readAttributes(state, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (!info.isRegularFile || info.size() !in 1L..128L || info.lastModifiedTime() < active.lastModifiedTime()) return false
        val bytes = ByteArray(info.size().toInt())
        Files.newInputStream(state, NOFOLLOW_LINKS).use {
            java.io.DataInputStream(it).readFully(bytes)
            if (it.read() != -1) return false
        }
        val pid = focus.matchEntire(String(bytes, Charsets.US_ASCII))?.groupValues?.get(1) ?: return false
        var name = false
        var leader = false
        var live = false
        var owned = false
        File(proc, "$pid/status").useLines { lines ->
            for (line in lines.take(16)) {
                when (line.substringBefore(':')) {
                    "Name" -> name = line.substringAfter(':').trim() == "vrserver"
                    "Tgid" -> leader = line.substringAfter(':').trim() == pid
                    "State" -> live = line.substringAfter(':').trimStart().firstOrNull()?.let { it in "RSDTtI" } == true
                    "Uid" -> owned = line.substringAfter(':').trimStart().takeWhile { it in '0'..'9' }.toIntOrNull() == uid
                }
            }
        }
        name && leader && live && owned && Files.isRegularFile(dir.resolve("active"), NOFOLLOW_LINKS)
    }.getOrDefault(false)
}
