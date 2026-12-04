package com.example.netcap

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

/** The packet-capture job. Global, so it keeps running when the screen rotates or the user goes back. */
object Capture {
    var running by mutableStateOf(false)
        private set
    var target by mutableStateOf<ProcInfo?>(null)  // null = all processes
        private set
    var ifaceName by mutableStateOf("")
        private set
    var bindInfo by mutableStateOf("")
        private set
    var packets by mutableStateOf(0L)
        private set
    var bytes by mutableStateOf(0L)
        private set
    var seen by mutableStateOf(0L)
        private set
    var outPath by mutableStateOf("")
        private set
    var startedAt by mutableStateOf(0L)
        private set
    var result by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var process: Process? = null
    @Volatile private var helperPid = 0
    @Volatile private var stopping = false

    fun start(context: Context, proc: ProcInfo?, iface: IfaceInfo?, snaplen: Int) {
        if (running) return
        running = true
        target = proc
        ifaceName = iface?.name ?: "ALL"
        bindInfo = ""
        packets = 0; bytes = 0; seen = 0
        result = null; error = null
        helperPid = 0; stopping = false
        startedAt = System.currentTimeMillis()

        val time = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val who = proc?.let { it.name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]+"), "_").take(40) + "_${it.pid}" } ?: "all"
        val dir = "/sdcard/Download/NetCap"
        val fileName = "netcap_${who}_$time.pcap"
        outPath = "$dir/$fileName"
        val app = context.applicationContext
        val targetArg = proc?.pid?.toString() ?: "ALL"
        val ifaceArg = iface?.name ?: "ALL"

        scope.launch {
            try {
                val p = Root.startHelper(app, "capture", targetArg, ifaceArg, snaplen.toString(), dir, fileName)
                process = p
                val other = ArrayDeque<String>()
                var finished = false
                p.inputStream.bufferedReader().forEachLine { line ->
                    val f = line.split('\t')
                    when (f[0]) {
                        "S" -> helperPid = f[1].toInt()
                        "O" -> outPath = f[1]
                        "F" -> bindInfo = f.getOrElse(1) { "" }
                        "B" -> { packets = f[1].toLong(); bytes = f[2].toLong(); seen = f[3].toLong() }
                        "D" -> {
                            finished = true
                            packets = f[1].toLong(); bytes = f[2].toLong(); seen = f[3].toLong()
                            result = "$packets packet(s), ${formatBytes(bytes)} written" +
                                (if (target != null) " (of ${formatCount(seen)} frames seen)" else "") + "."
                        }
                        "E" -> error = f.drop(1).joinToString(" ")
                        else -> { other.addLast(line); if (other.size > 4) other.removeFirst() }
                    }
                }
                val code = p.waitFor()
                if (!finished && error == null && !stopping) {
                    error = "The root helper stopped: " + other.joinToString(" | ").ifEmpty { "exit code $code" }
                }
                if (stopping && result == null && error == null) {
                    result = "$packets packet(s), ${formatBytes(bytes)} written."
                }
            } catch (e: Exception) {
                if (!stopping) error = e.message ?: e.toString()
            } finally {
                process = null
                running = false
            }
        }
    }

    fun stop() {
        if (!running) return
        stopping = true
        val helper = helperPid
        scope.launch {
            // SIGTERM lets the helper's shutdown hook flush and close the .pcap cleanly.
            if (helper > 0) Root.shell("kill $helper")
        }
    }
}
