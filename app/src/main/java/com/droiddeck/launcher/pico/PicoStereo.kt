package com.droiddeck.launcher.pico

import android.content.Context
import android.os.Process
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

internal class DepthRange(private val count: Int) {
    private val histogram = IntArray(256)
    private val previous = FloatArray(count)
    private var first = true

    fun reset() { first = true }

    fun normalize(raw: FloatArray, output: ByteBuffer) {
        require(raw.size == count && output.capacity() >= count)
        var lo = Float.POSITIVE_INFINITY
        var hi = Float.NEGATIVE_INFINITY
        var total = 0
        for (value in raw) if (value.isFinite()) {
            lo = minOf(lo, value)
            hi = maxOf(hi, value)
            ++total
        }
        val span = hi - lo
        if (total < 2 || !span.isFinite() || span < .000001f) {
            output.clear()
            repeat(count) { output.put(128.toByte()) }
            output.flip()
            reset()
            return
        }
        histogram.fill(0)
        for (value in raw) if (value.isFinite())
            histogram[((value - lo) / span * 255).roundToInt().coerceIn(0,255)]++
        fun quantile(rank: Int): Float {
            var cumulative = 0
            for (bin in histogram.indices) {
                cumulative += histogram[bin]
                if (cumulative > rank) return lo + span * (bin / 255f)
            }
            return hi
        }
        val low = quantile(total / 50)
        val high = quantile(total - 1 - total / 50)
        output.clear()
        for (index in raw.indices) {
            val v = raw[index]
            val mapped = if (!v.isFinite() || high <= low) .5f else ((v - low) / (high - low)).coerceIn(0f, 1f)
            val filtered = if (first || !v.isFinite() || kotlin.math.abs(mapped - previous[index]) > .35f)
                mapped else previous[index] * .34f + mapped * .66f
            previous[index] = filtered
            output.put((filtered * 255).roundToInt().toByte())
        }
        output.flip()
        first = false
    }
}

/** One inference in flight. The XR thread never waits for a depth estimate. */
internal class PicoStereo(context: Context) {
    private val assets = context.applicationContext.assets
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "PICO-depth").apply { isDaemon = true }
    }
    private val busy = AtomicBoolean()
    private val rgba = ByteArray(PIXELS * 4)
    private val input = direct(PIXELS * 3 * 4)
    private val output = direct(PIXELS * 4)
    private val floats = FloatArray(PIXELS)
    private val normalized = direct(PIXELS)
    private val range = DepthRange(PIXELS)
    private var runtime: Interpreter? = null
    @Volatile private var ready = false
    @Volatile var failed = false
        private set
    @Volatile private var generation = 0
    private var completed = -1
    private var lastRun = -1

    private fun load(): Interpreter {
        val model = assets.openFd("zipdepth_256_int8dr.tflite").use { afd ->
            FileInputStream(afd.fileDescriptor).channel.use { file ->
                file.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
            }
        }
        val interpreter = Interpreter(model, Interpreter.Options().setNumThreads(2).setUseXNNPACK(true))
        runtime = interpreter
        require(interpreter.getInputTensor(0).shape().contentEquals(intArrayOf(1, 256, 256, 3)))
        require(interpreter.getOutputTensor(0).numBytes() == PIXELS * 4)
        return interpreter
    }

    fun submit(pixels: ByteBuffer): Boolean {
        if (failed || ready || !busy.compareAndSet(false, true)) return false
        val ticket = generation
        pixels.get(rgba)
        worker.execute {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                val tflite = runtime ?: load()
                input.clear()
                // Readback starts at the bottom of the GLES target. The model expects the top row first.
                for (y in 255 downTo 0) {
                    var offset = y * 256 * 4
                    repeat(256) {
                        repeat(3) { input.putFloat((rgba[offset++].toInt() and 255) / 255f) }
                        offset++
                    }
                }
                input.flip()
                output.clear()
                tflite.run(input, output)
                output.rewind()
                output.asFloatBuffer().get(floats)
                if (ticket != lastRun) range.reset()
                lastRun = ticket
                range.normalize(floats, normalized)
                completed = ticket
                ready = true
            } catch (_: Exception) {
                failed = true
            } catch (_: LinkageError) {
                failed = true
            } finally {
                busy.set(false)
            }
        }
        return true
    }

    fun take(): ByteBuffer? {
        if (!ready) return null
        ready = false
        return if (completed == generation) normalized else null
    }

    fun invalidate() { generation++; ready = false }
    fun close() {
        invalidate()
        worker.execute { runtime?.close(); runtime = null }
        worker.shutdown()
    }

    private companion object {
        const val PIXELS = 256 * 256
        fun direct(size: Int): ByteBuffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
    }
}
