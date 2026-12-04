package com.example.autodial

/** Minimal root helper: used only to hang up a call (`input keyevent ENDCALL`) when root is available. */
object Root {
    fun shell(command: String): Boolean = runCatching {
        val p = ProcessBuilder("su").redirectErrorStream(true).start()
        p.outputStream.bufferedWriter().use { it.write(command + "\nexit\n") }
        p.inputStream.readBytes()
        p.waitFor() == 0
    }.getOrDefault(false)
}
