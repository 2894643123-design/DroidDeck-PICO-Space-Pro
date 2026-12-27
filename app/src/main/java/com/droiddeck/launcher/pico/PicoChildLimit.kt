package com.droiddeck.launcher.pico

internal class PicoChildLimit(
    private val shell: (String) -> String,
    private val journal: (String?) -> Unit,
    private val waitForChange: () -> Unit = { Thread.sleep(100) },
) {
    data class Reading(val override: String, val effective: Int, val monitored: Boolean) {
        val eligible get() = monitored && effective == 32 && (override == "null" || override == "32")
    }

    companion object {
        const val READ = "device_config get activity_manager max_phantom_processes"
        const val MONITOR = "settings get global settings_enable_monitor_phantom_procs"
        const val PROPERTY = "getprop persist.sys.fflag.override.settings_enable_monitor_phantom_procs"
        const val EFFECTIVE = "dumpsys activity settings | grep -w max_phantom_processes"
        const val SET = "device_config put activity_manager max_phantom_processes 64"
        const val RESET = "device_config delete activity_manager max_phantom_processes"
        const val ORIGINAL_32 = "device_config put activity_manager max_phantom_processes 32"
    }

    private fun raw(): String = shell(READ).trim().also { check(it == "null" || it.toIntOrNull() != null) }

    private fun effective(): Int {
        val lines = shell(EFFECTIVE).lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
        return checkNotNull(Regex("""max_phantom_processes\s*=\s*(\d+)""").matchEntire(lines.single()))
            .groupValues[1].toInt()
    }

    fun read(): Reading {
        val monitor = shell(MONITOR).trim().lowercase()
        val property = shell(PROPERTY).trim().lowercase()
        return Reading(raw(), effective(), monitor in listOf("null", "true", "1") && property in listOf("", "true", "1"))
    }

    private fun verify(value: String, count: Int) {
        repeat(10) {
            if (raw() == value && effective() == count) return
            waitForChange()
        }
        error("Unconfirmed child process limit")
    }

    fun apply(allowed: () -> Boolean): Reading {
        val before = read()
        if (!before.eligible || !allowed()) return before
        journal(before.override)
        try {
            if (!allowed() || raw() != before.override) {
                journal(null)
                return read()
            }
            shell(SET)
            verify("64", 64)
            val actual = read()
            check(actual == Reading("64", 64, true))
            if (!allowed()) return restore(before.override)
            return actual
        } catch (failure: Exception) {
            runCatching { restore(before.override) }
            throw failure
        }
    }

    fun restore(previous: String): Reading {
        require(previous == "null" || previous == "32")
        val current = raw()
        if (current == "64") shell(if (previous == "null") RESET else ORIGINAL_32)
        if (current == "64" || current == previous) verify(previous, 32)
        val actual = read()
        if (actual.override != "64") journal(null)
        return actual
    }
}
