package com.example.threadview

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Running commands as root with `su` (LDPlayer / BlueStacks root, Magisk, SuperSU). */
object Root {
    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** Starts a root shell and gives it [command]. The command is sent on stdin, which every su supports. */
    private fun su(command: String): Process {
        val p = ProcessBuilder("su").redirectErrorStream(true).start()
        p.outputStream.bufferedWriter().use { it.write(command + "\n") }
        return p
    }

    /** True when su exists and access was granted (the emulator may show a prompt first). */
    suspend fun available(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val p = su("id")
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            "uid=0" in out
        }.getOrDefault(false)
    }

    suspend fun shell(command: String) = withContext(Dispatchers.IO) {
        runCatching { su(command).waitFor() }
    }

    /** Runs [command] as root and returns its exit code and output. */
    suspend fun run(command: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        try {
            val p = su(command)
            val out = p.inputStream.bufferedReader().readText().trim()
            p.waitFor() to out
        } catch (e: IOException) {
            -1 to (e.message ?: "su failed")
        }
    }

    /** Starts RootHelper as root; read its output from the returned process. */
    fun startHelper(context: Context, vararg args: String): Process {
        val apk = context.applicationInfo.sourceDir
        return su(
            "CLASSPATH=${quote(apk)} exec /system/bin/app_process /system/bin --nice-name=threadview_helper " +
                "com.example.threadview.RootHelper " + args.joinToString(" ", transform = ::quote),
        )
    }

    /** Runs a short RootHelper command and returns its output lines. */
    suspend fun helperLines(context: Context, vararg args: String): List<String> = withContext(Dispatchers.IO) {
        val p = startHelper(context, *args)
        val lines = p.inputStream.bufferedReader().readLines()
        val code = p.waitFor()
        lines.firstOrNull { it.startsWith("E\t") }?.let { throw IOException(it.substring(2)) }
        if (code != 0) {
            val text = lines.takeLast(4).joinToString(" | ").ifEmpty { "exit code $code" }
            throw IOException("Root helper failed: $text")
        }
        lines
    }
}
