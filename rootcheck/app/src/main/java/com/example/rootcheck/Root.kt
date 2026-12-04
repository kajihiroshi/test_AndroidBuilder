package com.example.rootcheck

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** The result of asking for root. */
data class RootResult(
    val granted: Boolean,
    val summary: String,          // short status line
    val id: String,               // output of `id`
    val suPath: String,           // where the su binary is, or ""
    val manager: String,          // Magisk / KernelSU / emulator / unknown
    val details: String,          // extra lines for the report
)

/** Runs `su` and reports whether root was granted. It never tries to obtain root itself. */
object Root {
    /** Common locations for the su binary, for reporting (an absent entry is not an error). */
    private val suPaths = listOf(
        "/system/bin/su", "/system/xbin/su", "/sbin/su",
        "/su/bin/su", "/debug_ramdisk/su", "/vendor/bin/su",
    )

    /**
     * Asks for root by running `su -c id`. The user's root manager (Magisk, SuperSU,
     * the emulator's root toggle) decides whether to grant it, and may show a prompt.
     */
    suspend fun request(): RootResult = withContext(Dispatchers.IO) {
        val foundSu = suPaths.filter { File(it).exists() }
        val id = runAsRoot("id")
        val granted = id.contains("uid=0")

        if (!granted && foundSu.isEmpty()) {
            return@withContext RootResult(
                granted = false,
                summary = "No root on this device",
                id = "",
                suPath = "",
                manager = "none",
                details = "No `su` program was found. This device is not rooted. On an emulator, turn on " +
                    "root in its settings (LDPlayer: Settings > Other settings > Root permission); " +
                    "otherwise install a root manager such as Magisk.",
            )
        }
        if (!granted) {
            return@withContext RootResult(
                granted = false,
                summary = "Root was not granted",
                id = id,
                suPath = foundSu.firstOrNull().orEmpty(),
                manager = detectManager(),
                details = "`su` exists but access was denied or no prompt was answered. Open your root " +
                    "manager and allow RootCheck, then try again.",
            )
        }

        // Granted: gather a small report.
        val unameLine = runAsRoot("uname -a").trim()
        val whoami = runAsRoot("whoami").trim()
        RootResult(
            granted = true,
            summary = "Root granted",
            id = id.trim(),
            suPath = foundSu.firstOrNull().orEmpty(),
            manager = detectManager(),
            details = buildString {
                if (whoami.isNotEmpty()) appendLine("whoami: $whoami")
                if (unameLine.isNotEmpty()) appendLine("uname: $unameLine")
                appendLine("su found at: ${foundSu.joinToString(", ")}")
            }.trim(),
        )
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

    private fun detectManager(): String = when {
        File("/sbin/.magisk").exists() || suPaths.any { it.contains("magisk") } -> "Magisk"
        File("/data/adb/magisk").exists() -> "Magisk"
        File("/data/adb/ksu").exists() || File("/data/adb/ksud").exists() -> "KernelSU"
        File("/system/bin/su").exists() -> "built-in su (emulator or custom ROM)"
        else -> "unknown"
    }
}
