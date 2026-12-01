package com.example.threadview

import android.content.Context

/** One thread of a process, from /proc/<pid>/task/<tid>. */
data class ThreadInfo(
    val tid: Int,
    val name: String,
    val state: String,       // R, S, D, Z, T, t, I...
    val cpuSeconds: Double,   // user + system CPU time
    val priority: Int,
    val nice: Int,
    val processor: Int,       // the CPU core it last ran on
)

/** The long name for a thread state letter (from proc(5)). */
fun threadState(code: String): String = when (code.firstOrNull()) {
    'R' -> "Running"
    'S' -> "Sleeping"
    'D' -> "Uninterruptible (I/O)"
    'Z' -> "Zombie"
    'T' -> "Stopped"
    't' -> "Trace stopped"
    'I' -> "Idle"
    'X', 'x' -> "Dead"
    'K' -> "Wakekill"
    'W' -> "Waking"
    'P' -> "Parked"
    else -> code
}

object Threads {
    /** Reads the threads of [pid]. Sorted by CPU time, busiest first. */
    suspend fun load(context: Context, pid: Int): List<ThreadInfo> {
        val lines = Root.helperLines(context, "threads", pid.toString())
        var clk = 100.0
        val out = ArrayList<ThreadInfo>()
        for (line in lines) {
            val f = line.split('\t')
            when (f.getOrNull(0)) {
                "C" -> clk = f[1].toDoubleOrNull()?.takeIf { it > 0 } ?: 100.0
                "T" -> if (f.size >= 9) {
                    val utime = f[4].toLongOrNull() ?: 0
                    val stime = f[5].toLongOrNull() ?: 0
                    out += ThreadInfo(
                        tid = f[1].toInt(),
                        name = f[2],
                        state = f[3],
                        cpuSeconds = (utime + stime) / clk,
                        priority = f[6].toIntOrNull() ?: 0,
                        nice = f[7].toIntOrNull() ?: 0,
                        processor = f[8].toIntOrNull() ?: 0,
                    )
                }
            }
        }
        return out.sortedWith(compareByDescending<ThreadInfo> { it.state.startsWith("R") }.thenByDescending { it.cpuSeconds })
    }
}

fun formatCpu(seconds: Double): String = when {
    seconds >= 3600 -> "%.1f h".format(seconds / 3600)
    seconds >= 60 -> "%.1f min".format(seconds / 60)
    seconds >= 1 -> "%.1f s".format(seconds)
    else -> "%.0f ms".format(seconds * 1000)
}
