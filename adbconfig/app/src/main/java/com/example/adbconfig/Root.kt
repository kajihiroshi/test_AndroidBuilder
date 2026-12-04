package com.example.adbconfig

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Runs commands as root via `su`. It never tries to obtain root itself. */
object Root {
    /** True if su exists and access was granted (the root manager may prompt). */
    suspend fun available(): Boolean = withContext(Dispatchers.IO) {
        runAsRoot("id").contains("uid=0")
    }

    /** Runs one command as root and returns its combined output (empty if su is missing/denied). */
    suspend fun runAsRoot(command: String): String = withContext(Dispatchers.IO) {
        withTimeoutOrNull(15_000) {
            try {
                val p = ProcessBuilder("su").redirectErrorStream(true).start()
                p.outputStream.bufferedWriter().use { it.write("$command\n") }
                val out = p.inputStream.bufferedReader().readText()
                p.waitFor()
                out
            } catch (e: Exception) {
                ""  // su not present on PATH
            }
        } ?: "(timed out waiting for the root prompt)"
    }
}
