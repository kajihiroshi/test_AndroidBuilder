package com.example.threadview

import android.content.Context
import android.system.OsConstants

/**
 * Process-level control. There is no way to terminate a single thread of another
 * process (a fatal signal ends the whole process, and forcing a thread to exit
 * leaves its locks held and deadlocks the app), so these act on the whole process.
 */
object ProcControl {
    val SIGSTOP get() = OsConstants.SIGSTOP
    val SIGCONT get() = OsConstants.SIGCONT
    val SIGKILL get() = OsConstants.SIGKILL

    fun canControl(p: ProcInfo, ownPackage: String) = p.pid > 1 && p.packageName != ownPackage
    fun isSystem(p: ProcInfo) = p.uid < 10000 || p.oomAdj < 0

    suspend fun signal(context: Context, p: ProcInfo, sig: Int): String {
        val verb = when (sig) {
            SIGSTOP -> "Paused"
            SIGCONT -> "Resumed"
            SIGKILL -> "Killed"
            else -> "Signalled"
        }
        val lines = Root.helperLines(context, "signal", sig.toString(), p.pid.toString())
        val k = lines.firstOrNull { it.startsWith("K\t") }?.split('\t', limit = 3)
        return if (k?.getOrNull(2) == "OK") "$verb ${p.label}." else "Failed: ${k?.getOrNull(2) ?: "no response"}"
    }
}
