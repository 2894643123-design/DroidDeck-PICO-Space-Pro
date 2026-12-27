package com.droiddeck.launcher.audio

import com.droiddeck.launcher.core.HostProcess
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.util.function.Consumer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DirectAudioMicrophoneTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun toggleOnlyChangesTheSessionCaptureControl() {
        val fifo = File(folder.root, "mic.fifo")
        val relay = DirectAudioRelayComponent(File(folder.root, "relay.sock"), fifo)
        val changes = mutableListOf<Boolean>()
        relay.onMicEnabled = Consumer { changes.add(it) }
        val control = File(folder.root, "mic-enabled")
        assertTrue(relay.setMicEnabled(false))
        assertEquals("0", control.readText())
        assertTrue(changes.isEmpty())
        log(relay, "DA-Relay: mic enabled=0")
        assertEquals(listOf(false), changes)
        assertTrue(relay.setMicEnabled(true))
        assertEquals("1", control.readText())
        assertFalse(File(folder.root, "mic-enabled.new").exists())
        log(relay, "DA-Relay: mic enabled=1")
        assertEquals(listOf(false, true), changes)
        assertFalse(fifo.exists())
    }

    @Test fun failedStagingKeepsTheLastPublishedControl() {
        val relay = DirectAudioRelayComponent(File(folder.root, "relay.sock"), File(folder.root, "mic.fifo"))
        assertTrue(relay.setMicEnabled(false))
        folder.newFolder("mic-enabled.new")
        assertFalse(relay.setMicEnabled(true))
        assertEquals("0", File(folder.root, "mic-enabled").readText())
    }

    @Test fun failedAtomicMoveLeavesTheExistingTargetIntact() {
        val relay = DirectAudioRelayComponent(File(folder.root, "relay.sock"), File(folder.root, "mic.fifo"))
        val target = folder.newFolder("mic-enabled")
        val existing = File(target, "keep").apply { writeText("untouched") }
        assertFalse(relay.setMicEnabled(true))
        assertEquals("untouched", existing.readText())
        assertFalse(File(folder.root, "mic.fifo").exists())
    }

    @Test fun sessionWithoutCaptureCannotEnableIt() {
        val relay = DirectAudioRelayComponent(File(folder.root, "relay.sock"), null)
        assertFalse(relay.setMicEnabled(true))
        assertFalse(File(folder.root, "mic-enabled").exists())
    }

    @Test fun captureDemandDoesNotOverrideTheAcknowledgedToggle() {
        val relay = DirectAudioRelayComponent(File(folder.root, "relay.sock"), File(folder.root, "mic.fifo"))
        val changes = mutableListOf<Boolean>()
        relay.onMicEnabled = Consumer { changes.add(it) }
        log(relay, "DA-Relay: mic enabled=0")
        log(relay, "DA-Relay: mic start (game wants it, 1 consumer(s))")
        log(relay, "DA-Relay: mic stop (game)")
        assertEquals(listOf(false), changes)
        assertTrue(relay.awaitMicReleased(0))
    }

    @Test
    @Config(instrumentedPackages = ["com.droiddeck.launcher.core.HostProcess"], shadows = [RelayHost::class])
    fun controlWriteFailureStillStartsPlaybackWithCaptureDisabled() {
        val context = RuntimeEnvironment.getApplication()
        val info = context.applicationInfo
        val previous = info.nativeLibraryDir
        val nativeDir = folder.newFolder("native")
        val args = File(folder.root, "arguments")
        if (File.separatorChar == '\\') {
            File(folder.root, "relay.cmd").writeText(
                "@echo off\r\nsetlocal EnableDelayedExpansion\r\n" +
                    ">arguments.new (for /L %%i in (0,1,%DD_LAST_ARG%) do echo(!DD_ARG_%%i!)\r\n" +
                    "ren arguments.new arguments\r\n"
            )
        }
        File(nativeDir, DirectAudioRelayComponent.BINARY).apply {
            writeText("#!/bin/sh\nprintf '%s\\n' \"\$@\" > '${args.path}.new'\nmv '${args.path}.new' '${args.path}'\n")
            setExecutable(true)
        }
        val fifo = folder.newFile("mic.fifo")
        File(folder.root, "mic-enabled.new").mkdir()
        val relay = DirectAudioRelayComponent(File(folder.root, "relay.sock"), fifo)
        relay.attach(context)
        try {
            info.nativeLibraryDir = nativeDir.path
            relay.start()
            val deadline = System.nanoTime() + 3_000_000_000L
            while (!args.isFile && System.nanoTime() < deadline) Thread.sleep(10)
            assertTrue("Playback helper did not start", args.isFile)
            val command = args.readLines(if (File.separatorChar == '\\') Charsets.UTF_16LE else Charsets.UTF_8)
            assertTrue(command.contains("--socket"))
            assertFalse(command.contains("--mic-fifo"))
            assertEquals(listOf("--mic-control", "/dev/null"), command.takeLast(2))
            assertEquals(listOf("--socket", File(folder.root, "relay.sock").absolutePath,
                "--log", "--mic-control", "/dev/null"), command)
        } finally {
            info.nativeLibraryDir = previous
        }
    }

    @Implements(value = HostProcess::class, isInAndroidSdk = false)
    class RelayHost {
        companion object {
            @JvmStatic @Implementation
            fun startUncounted(command: String, env: Array<String>?, dir: File?,
                               onExit: Consumer<Int>?, onLine: Consumer<String>?): Int {
                if (File.separatorChar != '\\') {
                    return HostProcess.startUncounted(command, env, dir, onExit, onLine, null, null)
                }
                val binary = File(command.substringBefore(" --socket "))
                check(binary.name == DirectAudioRelayComponent.BINARY && binary.isFile)
                val root = checkNotNull(binary.parentFile?.parentFile)
                val prefix = root.path + File.separator
                val escaped = prefix.replace("\\", "\\\\").replace(" ", "\\ ")
                val argv = HostProcess.split(command.removePrefix(binary.path).replace(prefix, escaped))
                val vars = env.orEmpty().toList() + argv.mapIndexed { i, arg -> "DD_ARG_$i=$arg" } +
                    "DD_LAST_ARG=${argv.lastIndex}"
                return HostProcess.startUncounted("cmd.exe /u /d /c relay.cmd", vars.toTypedArray(), root,
                    onExit, onLine, null, null)
            }
        }
    }

    private fun log(relay: DirectAudioRelayComponent, line: String) =
        ReflectionHelpers.callInstanceMethod<Unit>(relay, "trackMic", ReflectionHelpers.ClassParameter.from(String::class.java, line))
}
