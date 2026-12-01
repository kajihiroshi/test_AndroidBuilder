package com.example.threadview

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException

/**
 * Runs as root in its own process. Root.startHelper() starts it with
 * `su` + `app_process`, using this APK as the class path, so no native code is needed.
 *
 * Commands and their tab-separated output lines:
 *   list                         P pid uid oomAdj rssKb name   (one per process)
 *   threads <pid>                C clkTck                       (clock ticks per second)
 *                                T tid name state utime stime priority nice processor
 *   signal <signal> <pid>        K pid OK | K pid <error>
 * Any command can end with:      E message
 */
object RootHelper {
    @JvmStatic
    fun main(args: Array<String>) {
        val code = try {
            when (args.getOrNull(0)) {
                "list" -> list()
                "threads" -> threads(args[1].toInt())
                "signal" -> signal(args[1].toInt(), args[2].toInt())
                else -> println("E\tUnknown command: ${args.joinToString(" ")}")
            }
            0
        } catch (e: Throwable) {
            println("E\t${e.message ?: e.javaClass.simpleName}")
            1
        }
        System.out.flush()
        System.exit(code)
    }

    private val spaces = Regex("\\s+")

    private fun list() {
        val dirs = File("/proc").listFiles() ?: throw IOException("Cannot read /proc")
        for (dir in dirs) {
            val pid = dir.name.toIntOrNull() ?: continue
            runCatching<String?> {
                val name = String(File(dir, "cmdline").readBytes()).substringBefore('\u0000').trim()
                if (name.isEmpty()) return@runCatching null  // kernel thread
                var uid = -1
                var rssKb = 0L
                File(dir, "status").forEachLine { l ->
                    if (l.startsWith("Uid:")) uid = l.substring(4).trim().split(spaces)[0].toInt()
                    if (l.startsWith("VmRSS:")) rssKb = l.substring(6).trim().split(spaces)[0].toLong()
                }
                val oom = File(dir, "oom_score_adj").readText().trim().toIntOrNull() ?: 0
                "P\t$pid\t$uid\t$oom\t$rssKb\t${name.replace('\t', ' ')}"
            }.getOrNull()?.let(::println)
        }
    }

    private fun threads(pid: Int) {
        val clk = runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(100L).coerceAtLeast(1L)
        println("C\t$clk")
        val tasks = File("/proc/$pid/task").listFiles() ?: throw IOException("No such process, or no permission")
        for (dir in tasks) {
            val tid = dir.name.toIntOrNull() ?: continue
            runCatching<String?> {
                // stat: "tid (comm) state ...". comm may hold spaces or ')', so cut after the last ')'.
                val stat = File(dir, "stat").readText()
                val close = stat.lastIndexOf(')')
                val comm = stat.substring(stat.indexOf('(') + 1, close)
                val rest = stat.substring(close + 2).split(' ')  // fields from "state" on
                // rest[0]=state 11=utime 12=stime 15=priority 16=nice 36=processor (see proc(5))
                fun f(i: Int) = rest.getOrElse(i) { "0" }
                val state = f(0)
                "T\t$tid\t${comm.replace('\t', ' ')}\t$state\t${f(11)}\t${f(12)}\t${f(15)}\t${f(16)}\t${f(36)}"
            }.getOrNull()?.let(::println)  // a thread that ended meanwhile is skipped
        }
    }

    /** Signals the whole process (SIGSTOP / SIGCONT / SIGKILL); there is no per-thread termination. */
    private fun signal(sig: Int, pid: Int) {
        val result = try {
            Os.kill(pid, sig)
            "OK"
        } catch (e: ErrnoException) {
            e.message ?: "error ${e.errno}"
        }
        println("K\t$pid\t$result")
    }
}
