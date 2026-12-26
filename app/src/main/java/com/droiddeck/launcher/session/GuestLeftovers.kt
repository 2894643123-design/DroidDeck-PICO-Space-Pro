package com.droiddeck.launcher.session

import java.io.File

/** Finds the processes a session left running, also once proot is gone and they belong to init. */
object GuestLeftovers {
    private const val MARKER = "DD_DEBUG_DIR="

    fun find(rootfs: String, ended: File?, skip: Set<Int>): Set<Int> {
        val marker = ended?.let { MARKER + it.path }
        val parents = HashMap<Int, Int>()
        val matched = HashSet<Int>()
        File("/proc").listFiles { f -> f.name.all { it.isDigit() } }?.forEach { proc ->
            val pid = proc.name.toIntOrNull() ?: return@forEach
            parentOf(proc)?.let { parents[pid] = it }
            if (pid in skip) return@forEach
            val exe = runCatching { File(proc, "exe").canonicalPath }.getOrNull()
            // proot runs a guest through its loader, which is then the process's executable
            if (exe?.startsWith(rootfs) == true ||
                marker != null && carries(runCatching { File(proc, "environ").readBytes() }.getOrNull(), marker)) {
                matched.add(pid)
            }
        }
        return withDescendants(matched, parents) - skip
    }

    internal data class SessionMember(val pid: Int, val parent: Int, val started: Long, val uid: Int, val marked: Boolean)

    /** No rootfs/name fallback: on a stop without a live root, only the ending session can authorize cleanup. */
    fun findMarkedSession(ended: File?, uid: Int, skip: Set<Int>): Map<Int, Long> {
        val marker = ended?.let { MARKER + it.path } ?: return emptyMap()
        return findByMarker(marker, uid, skip, android.os.SystemClock.elapsedRealtime() + 350).orEmpty()
    }

    internal fun findByMarker(marker: String, uid: Int, skip: Set<Int>, deadline: Long): Map<Int, Long>? {
        val procs = File("/proc").listFiles() ?: return null
        val members = ArrayList<SessionMember>()
        for (proc in procs) {
            if (android.os.SystemClock.elapsedRealtime() >= deadline) return null
            val pid = proc.name.toIntOrNull()?.takeIf { it > 1 && it !in skip } ?: continue
            val taskUid = uidOf(proc)
            if (taskUid != uid) continue
            val (parent, started) = statOf(proc) ?: continue
            val marked = carries(runCatching { File(proc, "environ").readBytes() }.getOrNull(), marker)
            members += SessionMember(pid, parent, started, taskUid, marked)
        }
        return markedSessionMembers(members, uid, skip)
    }

    internal fun processStartTicks(pid: Int): Long? = statOf(File("/proc/$pid"))?.second

    internal fun markedSessionMembers(members: List<SessionMember>, uid: Int, skip: Set<Int>): Map<Int, Long> {
        val own = members.filter { it.uid == uid && it.pid > 1 && it.pid !in skip }
        val selected = withDescendants(own.filter { it.marked }.mapTo(HashSet()) { it.pid },
            own.associate { it.pid to it.parent })
        return own.filter { it.pid in selected }.associate { it.pid to it.started }
    }

    fun stillSameSessionMember(pid: Int, began: Long, uid: Int): Boolean {
        val proc = File("/proc/$pid")
        return uidOf(proc) == uid && statOf(proc)?.second == began
    }

    private fun uidOf(proc: File): Int? = runCatching {
        File(proc, "status").useLines { lines ->
            lines.firstOrNull { it.startsWith("Uid:") }?.substringAfter("Uid:")?.trim()
                ?.split(Regex("\\s+"))?.firstOrNull()?.toIntOrNull()
        }
    }.getOrNull()

    private fun statOf(proc: File): Pair<Int, Long>? {
        val text = runCatching { File(proc, "stat").readText() }.getOrNull() ?: return null
        val fields = text.substringAfterLast(") ").trim().split(Regex("\\s+"))
        val parent = fields.getOrNull(1)?.toIntOrNull() ?: return null
        val started = fields.getOrNull(19)?.toLongOrNull() ?: return null
        return parent to started
    }

    internal fun carries(environ: ByteArray?, marker: String): Boolean {
        if (environ == null) return false
        val wanted = marker.toByteArray()
        var start = 0
        while (start < environ.size) {
            var end = start
            while (end < environ.size && environ[end] != 0.toByte()) end++
            if (end - start == wanted.size && (0 until wanted.size).all { environ[start + it] == wanted[it] }) return true
            start = end + 1
        }
        return false
    }

    internal fun withDescendants(roots: Set<Int>, parents: Map<Int, Int>): Set<Int> {
        val out = HashSet(roots)
        var grew = true
        while (grew) {
            grew = false
            for ((pid, ppid) in parents) if (pid > 1 && ppid in out && out.add(pid)) grew = true
        }
        return out
    }

    private fun parentOf(proc: File): Int? {
        val stat = runCatching { File(proc, "stat").readText() }.getOrNull() ?: return null
        return stat.substringAfterLast(") ").split(' ').getOrNull(1)?.toIntOrNull()
    }
}
