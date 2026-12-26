package com.droiddeck.launcher.pico

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PicoArchiveTest {
    @get:Rule val temp = TemporaryFolder()
    private val linux = byteArrayOf(40,-75,47,-3,1,2,3,4)
    private val arm = byteArrayOf(31,-117,8,20,21,22)
    private val x64 = byteArrayOf(31,-117,8,31,32,33,34)
    private val client = zip("steam_client_steamdeck_publicbeta_linuxarm64" to "dummy".toByteArray(),
        "part" to "test".toByteArray())

    private fun payload(name: String, data: ByteArray, header: List<Int>) =
        PicoArchive.Payload(name,data.size.toLong(),
            MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) },header)
    private val catalog = listOf(payload("linux",linux,listOf(40,181,47,253)),
        payload("arm",arm,listOf(31,139,8)),payload("x64",x64,listOf(31,139,8)),
        payload(PicoSteam.FILE,client,listOf(80,75,3,4)))
    private fun zip(vararg entries: Pair<String,ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            entries.forEach { (name,contents) ->
                z.putNextEntry(ZipEntry(name))
                z.write(contents)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }
    private fun load(vararg data: ByteArray): Set<String> = PicoArchive(catalog).unpack(
        data.map { bytes -> { bytes.inputStream() } },temp.root) { _,progress -> assertTrue(progress in 0..100) }

    @Test fun threeRawFilesAreIdentifiedWithoutTrustingFileNames() {
        assertEquals(setOf("linux","arm","x64"),load(x64,linux,arm))
        assertArrayEquals(arm,File(temp.root,"arm").readBytes())
    }

    @Test fun supportsFourInOneAndClientOnly() {
        assertEquals(catalog.map { it.file }.toSet(),load(zip("dir/linux" to linux,"dir/arm" to arm,
            "dir/x64" to x64,PicoSteam.FILE to client)))
        assertEquals(setOf(PicoSteam.FILE),load(client))
        assertArrayEquals(client,File(temp.root,PicoSteam.FILE).readBytes())
    }

    @Test fun refusesTraversalUnknownEntriesAndDuplicates() {
        for (name in listOf("../linux","dir/../linux","/linux","dir\\..\\linux","D:\\linux","unknown","file.exe")) {
            assertThrows(PicoArchive.Rejected::class.java) { load(zip(name to linux)) }
        }
        assertThrows(PicoArchive.Rejected::class.java) { load(zip("a/linux" to linux,"b/linux" to linux)) }
        assertThrows(PicoArchive.Rejected::class.java) { load(arm,arm) }
        assertTrue(temp.root.list().orEmpty().isEmpty())
    }

    @Test fun corruptSecondFileNeverPublishesFirstOrReplacesACache() {
        val old = File(temp.root,"arm").apply { writeText("original") }
        val corrupt = x64.copyOf().apply { this[lastIndex] = 77 }
        assertThrows(PicoArchive.Rejected::class.java) { load(zip("arm" to arm,"x64" to corrupt)) }
        assertEquals("original",old.readText())
        assertEquals(listOf("arm"),temp.root.list()!!.toList())
    }

    @Test fun stopsUnexpectedDecompressionAndRejectsTruncation() {
        assertThrows(PicoArchive.Rejected::class.java) { load(zip("arm" to ByteArray(400000))) }
        assertThrows(PicoArchive.Rejected::class.java) { load(linux.copyOf(5)) }
        assertThrows(PicoArchive.Rejected::class.java) { load(byteArrayOf(1,2,3,4,5)) }
        assertThrows(PicoArchive.Rejected::class.java) { load() }
        assertThrows(PicoArchive.Rejected::class.java) { load(arm,x64,linux,client,client) }
        assertTrue(temp.root.list().orEmpty().isEmpty())
    }

    @Test fun validatesOriginalBundleIfProvided() {
        val source = System.getenv("DD_PICO_PERSONAL_TEST") ?: return
        val file = File(source)
        check(file.isFile)
        val entries = PicoArchive().unpack(listOf({file.inputStream()}),temp.root) { _,_ -> }
        assertEquals(PicoArchive.pinned.map { it.file }.toSet(),entries)
    }
}
