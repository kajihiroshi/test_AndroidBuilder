package com.example.memdump

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The memory dump job. Global, so it keeps running when the screen rotates or the user goes back. */
object Dumper {
    var running by mutableStateOf(false)
        private set
    var target by mutableStateOf<ProcInfo?>(null)
        private set
    var regionCount by mutableStateOf(0)
        private set
    var regionIndex by mutableStateOf(0)
        private set
    var regionName by mutableStateOf("")
        private set
    var total by mutableStateOf(0L)
        private set
    var done by mutableStateOf(0L)
        private set
    var outDir by mutableStateOf("")
        private set
    var result by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var process: Process? = null
    @Volatile private var helperPid = 0
    @Volatile private var cancelled = false

    fun start(context: Context, proc: ProcInfo, mode: DumpMode, pause: Boolean, copyApk: Boolean) {
        if (running) return
        running = true
        target = proc
        regionCount = 0; regionIndex = 0; regionName = ""
        total = 0; done = 0
        result = null; error = null
        helperPid = 0; cancelled = false

        val time = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeName = proc.name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]+"), "_").take(60)
        val dir = "/sdcard/Download/MemDump/${safeName}_${proc.pid}_$time"
        outDir = dir
        val app = context.applicationContext

        scope.launch {
            try {
                val args = listOf("dump", proc.pid.toString(), dir, mode.name, if (pause) "1" else "0") +
                    (if (copyApk) proc.apks else emptyList())
                val p = Root.startHelper(app, *args.toTypedArray())
                process = p
                val other = ArrayDeque<String>()
                var finished = false
                p.inputStream.bufferedReader().forEachLine { line ->
                    val f = line.split('\t')
                    when (f[0]) {
                        "S" -> helperPid = f[1].toInt()
                        "T" -> { regionCount = f[1].toInt(); total = f[2].toLong() }
                        "R" -> { regionIndex = f[1].toInt(); regionName = f.getOrElse(2) { "" } }
                        "B" -> done = f[1].toLong()
                        "D" -> {
                            finished = true
                            done = f[2].toLong()
                            val bad = f[3].toLong()
                            val apks = f[4].toInt()
                            result = "${f[1]} regions, ${formatBytes(done)}" +
                                (if (apks > 0) ", $apks APK file(s)" else "") +
                                (if (bad > 0) ". $bad unreadable pages were saved as zeros." else ".")
                        }
                        "E" -> error = f.drop(1).joinToString(" ")
                        "O" -> Unit
                        else -> { other.addLast(line); if (other.size > 4) other.removeFirst() }
                    }
                }
                val code = p.waitFor()
                when {
                    cancelled -> error = "Cancelled. The files saved so far are in the folder."
                    !finished && error == null ->
                        error = "The root helper stopped: " + other.joinToString(" | ").ifEmpty { "exit code $code" }
                }
            } catch (e: Exception) {
                error = if (cancelled) "Cancelled." else (e.message ?: e.toString())
            } finally {
                process = null
                running = false
            }
        }
    }

    fun cancel() {
        if (!running) return
        cancelled = true
        val helper = helperPid
        val pid = target?.pid
        process?.destroy()
        scope.launch {
            // Stop the helper, and resume the process in case it was paused for the dump.
            Root.shell(buildString {
                if (helper > 0) append("kill $helper; ")
                if (pid != null) append("kill -CONT $pid")
            })
        }
    }
}
