package com.example.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One line in the chat list. */
data class ChatLine(
    val kind: Kind,
    val text: String,
    val nick: String = "",
    val mine: Boolean = false,
    // SimpleDateFormat instead of java.time, which needs Android 8 (minSdk is 24).
    val time: String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()),
) {
    enum class Kind { MESSAGE, SYSTEM }
}

sealed interface Status {
    data object Disconnected : Status
    data object Connecting : Status
    data class Connected(val nick: String) : Status
}

/**
 * The connection to the chat server (protocol: see server/ChatServer.kt).
 * A single object, so the connection survives screen rotation.
 * State is Compose state and is only changed on the main thread.
 */
object ChatConnection {
    var status: Status by mutableStateOf(Status.Disconnected)
        private set
    var error: String? by mutableStateOf(null)
        private set
    val lines = mutableStateListOf<ChatLine>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var socket: Socket? = null
    private var writer: PrintWriter? = null
    private var readJob: Job? = null

    fun connect(host: String, port: Int, nick: String) {
        if (status != Status.Disconnected) return
        status = Status.Connecting
        error = null
        lines.clear()
        val s = Socket()
        socket = s
        readJob = scope.launch {
            try {
                val reader = withContext(Dispatchers.IO) {
                    s.connect(InetSocketAddress(host, port), 5000)
                    writer = PrintWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8), true)
                    writer!!.println("NICK $nick")
                    BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                }
                while (true) {
                    val line = withContext(Dispatchers.IO) { reader.readLine() } ?: break
                    if (!handle(line)) break
                }
                if (socket === s && status is Status.Connected) error = "The server closed the connection."
            } catch (e: IOException) {
                // Ignore errors caused by the user pressing "Leave" (socket replaced or cleared).
                if (socket === s && status != Status.Disconnected) {
                    error = "Connection failed: ${e.message ?: e.javaClass.simpleName}"
                }
            } finally {
                runCatching { s.close() }
                if (socket === s) {  // a newer connection may already be running
                    socket = null
                    writer = null
                    status = Status.Disconnected
                }
            }
        }
    }

    /** Handles one server line; returns false to stop reading. */
    private fun handle(line: String): Boolean {
        val command = line.substringBefore(' ')
        val rest = line.substringAfter(' ', "")
        when (command) {
            "WELCOME" -> {
                status = Status.Connected(rest)
                lines += ChatLine(ChatLine.Kind.SYSTEM, "You joined the room as $rest")
            }
            "ERROR" -> {
                error = rest
                return false
            }
            "MSG" -> {
                val nick = rest.substringBefore(' ')
                val me = (status as? Status.Connected)?.nick
                lines += ChatLine(ChatLine.Kind.MESSAGE, rest.substringAfter(' ', ""), nick, mine = nick == me)
            }
            "JOIN" -> if (rest != (status as? Status.Connected)?.nick) {
                lines += ChatLine(ChatLine.Kind.SYSTEM, "$rest joined")
            }
            "LEAVE" -> lines += ChatLine(ChatLine.Kind.SYSTEM, "$rest left")
            "INFO" -> lines += ChatLine(ChatLine.Kind.SYSTEM, rest)
        }
        return true
    }

    fun send(text: String) {
        val clean = text.replace('\n', ' ').trim()
        if (clean.isEmpty() || status !is Status.Connected) return
        val w = writer ?: return
        scope.launch(Dispatchers.IO) { w.println("MSG $clean") }
    }

    fun disconnect() {
        val w = writer
        val s = socket
        socket = null
        writer = null
        status = Status.Disconnected
        scope.launch(Dispatchers.IO) {
            w?.println("QUIT")
            runCatching { s?.close() }  // ends the read loop
        }
    }
}
