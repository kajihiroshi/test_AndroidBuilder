package com.example.prockill

import android.content.Context
import android.system.OsConstants

/** Stopping processes. Every function returns a short result message for the user. */
object Killer {
    /** init must never be killed, and killing this app would just close it. */
    fun canKill(p: ProcInfo, ownPackage: String) = p.pid > 1 && p.packageName != ownPackage

    /** Android's own processes (system UIDs) and processes Android protects (negative oom_score_adj). */
    fun isSystem(p: ProcInfo) = p.uid < 10000 || p.oomAdj < 0

    val SIGKILL get() = OsConstants.SIGKILL
    val SIGTERM get() = OsConstants.SIGTERM

    suspend fun signal(context: Context, procs: List<ProcInfo>, signal: Int): String {
        if (procs.isEmpty()) return "Nothing to kill."
        val byPid = procs.associateBy { it.pid }
        val lines = Root.helperLines(context, "kill", signal.toString(), *procs.map { it.pid.toString() }.toTypedArray())
        val failed = lines.filter { it.startsWith("K\t") }.map { it.split('\t', limit = 3) }.filter { it.getOrNull(2) != "OK" }
        val ok = procs.size - failed.size
        val verb = if (signal == SIGKILL) "Killed" else "Sent SIGTERM to"
        val what = if (procs.size == 1) procs[0].label else "$ok process(es)"
        return buildString {
            if (ok > 0) append("$verb $what.")
            failed.forEach { f ->
                val name = f.getOrNull(1)?.toIntOrNull()?.let { byPid[it]?.label } ?: f.getOrNull(1)
                append(" Failed: $name: ${f.getOrNull(2)}.")
            }
        }.trim()
    }

    /** `am force-stop`: ends every process of the app and stops its services from restarting. */
    suspend fun forceStop(packages: Collection<String>, labels: Map<String, String> = emptyMap()): String {
        if (packages.isEmpty()) return "Nothing to stop."
        val cmd = packages.joinToString("; ") { "am force-stop '" + it.replace("'", "") + "'" }
        val (code, out) = Root.run(cmd)
        val what = if (packages.size == 1) labels[packages.first()] ?: packages.first() else "${packages.size} apps"
        return if (code == 0) "Force stopped $what." else "Force stop failed (exit $code): $out"
    }
}
