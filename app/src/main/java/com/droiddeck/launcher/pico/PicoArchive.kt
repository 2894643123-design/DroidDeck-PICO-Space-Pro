package com.droiddeck.launcher.pico

import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Only pinned payloads can leave this reader. Entry names never become output paths. */
internal class PicoArchive(private val catalog: List<Payload> = pinned) {
    data class Payload(val file: String, val size: Long, val sha256: String, val header: List<Int>)
    class Rejected(reason: String) : Exception(reason)

    fun unpack(streams: List<() -> InputStream>, folder: File, progress: (String, Int) -> Unit): Set<String> {
        if (streams.size !in 1..4) throw Rejected("选择一个合包，或一到四个原包")
        if (!folder.isDirectory && !folder.mkdirs()) throw Rejected("无法写入组件暂存目录")
        val validated = mutableMapOf<String,File>()
        val tempFiles = mutableListOf<File>()

        fun accept(input: InputStream, candidates: List<Payload>) {
            val name = candidates.singleOrNull()?.file ?: "Proton"
            val limit = candidates.maxOf { it.size }
            if (folder.usableSpace < candidates.minOf { it.size }) throw Rejected("存储空间不足")
            val temp = File.createTempFile("pico-", ".partial", folder)
            tempFiles += temp
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(256 * 1024)
            var length = 0L
            var last = -1
            temp.outputStream().buffered().use { output ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    length += n
                    if (length > limit) throw Rejected("文件大于官方记录，已取消")
                    digest.update(buffer,0,n)
                    output.write(buffer,0,n)
                    val percent = (length * 100 / limit).toInt()
                    if (percent != last) {
                        last = percent
                        progress("校验 $name",percent)
                    }
                }
            }
            val expected = candidates.singleOrNull { it.size == length }
                ?: throw Rejected("$name 大小不匹配，请核对版本并等待下载结束")
            val got = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            if (!got.equals(expected.sha256,true)) throw Rejected("$name 校验失败，请重新下载指定版本")
            if (expected.file in validated) throw Rejected("合包中含重复文件")
            validated[expected.file] = temp
            progress("校验 ${expected.file}",100)
        }

        fun zip(input: InputStream) {
            var entries = 0
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = entry.name.replace('\\','/')
                    if (++entries > 12 || path.startsWith('/') || ':' in path || path.split('/').any { it == ".." })
                        throw Rejected("ZIP 路径或文件数量异常")
                    if (entry.isDirectory) {
                        if (zip.read() >= 0) throw Rejected("ZIP 目录包含额外数据")
                        continue
                    }
                    val payload = catalog.singleOrNull { it.file == path.substringAfterLast('/') }
                        ?: throw Rejected("ZIP 中只能放指定的 Linux、Proton 和个人 Steam 原包")
                    if (entry.size != -1L && entry.size != payload.size) throw Rejected("ZIP 里的原包大小不一致")
                    accept(zip, listOf(payload))
                    zip.closeEntry()
                }
            }
            if (entries == 0) throw Rejected("ZIP 中没有可用的组件")
        }

        try {
            for (source in streams) {
                BufferedInputStream(source(), 256 * 1024).use { input ->
                    input.mark(256)
                    val header = List(4) { input.read() }
                    input.reset()
                    if (header == listOf(0x50,0x4b,3,4)) {
                        val name = "steam_client_steamdeck_publicbeta_linuxarm64".toByteArray()
                        val prefix = ByteArray(30 + name.size)
                        input.mark(prefix.size + 1)
                        var bytes = 0
                        while (bytes < prefix.size) {
                            val n = input.read(prefix,bytes,prefix.size-bytes)
                            if (n < 0) break
                            bytes += n
                        }
                        input.reset()
                        if (bytes == prefix.size && prefix[26].toInt() == name.size && prefix[27].toInt() == 0 &&
                            prefix.copyOfRange(30,prefix.size).contentEquals(name)) {
                            val part = catalog.singleOrNull { it.file == PicoSteam.FILE }
                                ?: throw Rejected("不支持此 Steam 离线包")
                            accept(input,listOf(part))
                        } else zip(input)
                    }
                    else {
                        val matching = catalog.filter { header.take(it.header.size) == it.header }
                        if (matching.isEmpty()) throw Rejected("请选择官方 .tar.zst、.tar.gz 或配套 ZIP")
                        accept(input, matching)
                    }
                }
            }
            if (validated.isEmpty()) throw Rejected("未找到指定的原包")
            for ((name,file) in validated) {
                val target = File(folder,name)
                try {
                    Files.move(file.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    Files.move(file.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING)
                }
            }
            return validated.keys.toSet()
        } finally {
            tempFiles.forEach { it.delete() }
        }
    }

    companion object {
        const val FOUR = "DroidDeck-PICO-Linux-Proton-Steam-4in1-PERSONAL.zip"
        const val BUNDLE = "DroidDeck-PICO-Linux-Proton-x86_64-11-14.8.zip"
        const val TRIPLE = "DroidDeck-PICO-Linux-ARM64-x86_64-3in1.zip"
        val pinned = listOf(
            Payload(PicoSteam.FILE,PicoSteam.SIZE,PicoSteam.SHA,listOf(0x50,0x4b,3,4)),
            Payload(PicoPackages.RUNTIME_FILE, PicoPackages.RUNTIME_BYTES, PicoPackages.RUNTIME_HASH, listOf(0x28,0xb5,0x2f,0xfd)),
            Payload(PicoPackages.PROTON_FILE, 560445892L, PicoPackages.PROTON_HASH, listOf(0x1f,0x8b,0x08)),
            Payload(PicoPackages.ARM_FILE, PicoPackages.ARM_BYTES, PicoPackages.ARM_HASH, listOf(0x1f,0x8b,0x08)),
        )
    }
}
