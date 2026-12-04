package com.example.screenmirror

import java.io.BufferedWriter
import java.io.OutputStreamWriter

/**
 * Root access via `su`. Capture uses one `su` process per frame (`screencap -p` → PNG on stdout);
 * control keeps a single long-lived root shell open and feeds it `input ...` lines.
 */
object Root {
    fun available(): Boolean = runCatching {
        val p = ProcessBuilder("su").redirectErrorStream(true).start()
        p.outputStream.bufferedWriter().use { it.write("id\nexit\n") }
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        "uid=0" in out
    }.getOrDefault(false)

    /** Takes a screenshot as PNG bytes. Returns an empty array on failure. */
    fun screencap(): ByteArray = runCatching {
        val p = ProcessBuilder("su").start()  // keep stderr separate from the binary stdout
        p.outputStream.use { it.write("screencap -p\nexit\n".toByteArray()) }
        val bytes = p.inputStream.readBytes()
        p.waitFor()
        bytes
    }.getOrDefault(ByteArray(0))

    /** A persistent root shell that `input` commands are written to, one per line. */
    class ControlShell {
        private val process = ProcessBuilder("su").redirectErrorStream(true).start()
        private val writer: BufferedWriter = OutputStreamWriter(process.outputStream).buffered()

        fun run(command: String) {
            runCatching {
                writer.write(command)
                writer.write("\n")
                writer.flush()
            }
        }

        fun close() {
            runCatching { writer.write("exit\n"); writer.flush() }
            runCatching { writer.close() }
            runCatching { process.destroy() }
        }
    }
}
