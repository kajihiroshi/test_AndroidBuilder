package com.example.prockill

import android.system.ErrnoException
import android.system.Os
import java.io.File
import java.io.IOException

/**
 * Runs as root in its own process. Root.startHelper() starts it with
 * `su` + `app_process`, using this APK as the class path, so no native code is needed.
 *
 * Commands and their tab-separated output lines:
 *   list                         P pid uid oomAdj rssKb name   (one line per process)
 *   kill <signal> <pid>...       K pid OK  |  K pid <error>    (one line per pid)
 * Any command can end with:      E message
 */
object RootHelper {
    @JvmStatic
    fun main(args: Array<String>) {
        val code = try {
            when (args.getOrNull(0)) {
                "list" -> list()
                "kill" -> kill(args[1].toInt(), args.drop(2).map { it.toInt() })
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
                // cmdline holds the process name: the package name for apps (e.g. "com.game" or "com.game:remote").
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
            }.getOrNull()?.let(::println)  // a process that ended meanwhile is skipped
        }
    }

    private fun kill(signal: Int, pids: List<Int>) {
        for (pid in pids) {
            val result = try {
                Os.kill(pid, signal)
                "OK"
            } catch (e: ErrnoException) {
                e.message ?: "error ${e.errno}"  // e.g. "kill failed: ESRCH (No such process)"
            }
            println("K\t$pid\t$result")
        }
    }
}
