package com.droiddeck.launcher.session

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.util.UUID

/** Best-effort cold launch sweep of a previously owned PICO guest, never a UID-wide reap. */
internal object PicoGuestLease {
    private const val TAG = "PicoGuestLease"
    private const val PREFIX = "DD_PICO_GUEST_LEASE="
    private val tokenFormat = Regex("[a-f0-9]{32}")

    data class Lease(val token: String, val owner: Int, val ticks: Long) {
        val marker get() = PREFIX + token
    }

    private fun directory(context: Context) = File(context.noBackupFilesDir, "pico-session-leases")
    private fun record(context: Context, lease: Lease) = File(directory(context), lease.token + ".lease")

    @Synchronized
    fun begin(context: Context): Lease? {
        val owner = Process.myPid()
        val ticks = GuestLeftovers.processStartTicks(owner) ?: return null
        val lease = Lease(UUID.randomUUID().toString().replace("-", ""), owner, ticks)
        return runCatching {
            val folder = directory(context)
            if (!folder.isDirectory && !folder.mkdirs()) return null
            val file = AtomicFile(record(context, lease))
            val stream = file.startWrite()
            try {
                stream.write("$owner $ticks\n".toByteArray(Charsets.US_ASCII))
                file.finishWrite(stream)
            } catch (error: Exception) {
                file.failWrite(stream)
                throw error
            }
            lease
        }.onFailure { Log.w(TAG, "could not persist guest ownership", it) }.getOrNull()
    }

    internal fun staleOwner(recordedTicks: Long, observedTicks: Long?, pidExists: Boolean): Boolean =
        recordedTicks > 0 && if (observedTicks != null) observedTicks != recordedTicks else !pidExists

    private fun decode(file: File): Lease? {
        val token = file.name.removeSuffix(".lease")
        if (!file.name.endsWith(".lease") || !tokenFormat.matches(token) || file.length() !in 3..80) return null
        val fields = runCatching { file.readText(Charsets.US_ASCII).trim().split(' ') }.getOrNull() ?: return null
        if (fields.size != 2) return null
        val pid = fields[0].toIntOrNull()?.takeIf { it > 1 } ?: return null
        val ticks = fields[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
        return Lease(token, pid, ticks)
    }

    @Synchronized
    fun reapOnColdStart(context: Context) {
        // Called only in the main launcher process before its own workers attach.
        if (SessionState.running || SessionState.phase == SessionPhase.STOPPING) return
        val deadline = SystemClock.elapsedRealtime() + 220
        val files = directory(context).listFiles { f -> f.isFile && f.name.endsWith(".lease") }.orEmpty()
        for (file in files.sortedByDescending { it.lastModified() }.take(8)) {
            if (SystemClock.elapsedRealtime() >= deadline) break
            val lease = decode(file) ?: continue
            val observed = GuestLeftovers.processStartTicks(lease.owner)
            if (staleOwner(lease.ticks, observed, File("/proc/${lease.owner}").exists())) {
                if (sweep(lease, deadline)) AtomicFile(file).delete()
            }
        }
    }

    @Synchronized
    fun reapAfterStop(context: Context, lease: Lease) {
        if (lease.owner != Process.myPid() || GuestLeftovers.processStartTicks(lease.owner) != lease.ticks) return
        if (sweep(lease, SystemClock.elapsedRealtime() + 350)) AtomicFile(record(context, lease)).delete()
    }

    private fun sweep(lease: Lease, deadline: Long): Boolean {
        val uid = Process.myUid()
        val skip = OrphanReaper.spared() + Process.myPid()
        val members = GuestLeftovers.findByMarker(lease.marker, uid, skip, deadline) ?: return false
        var signalled = 0
        for ((pid, began) in members) {
            if (SystemClock.elapsedRealtime() >= deadline) return false
            if (!GuestLeftovers.stillSameSessionMember(pid, began, uid)) continue
            Process.killProcess(pid)
            signalled++
        }
        Log.i(TAG, "owned PICO guest sweep matched ${members.size}, signalled $signalled")
        // Keep the lease until a complete check sees no matching tasks; retries remain scoped.
        return members.isEmpty() || GuestLeftovers.findByMarker(lease.marker, uid, skip, deadline)?.isEmpty() == true
    }
}
