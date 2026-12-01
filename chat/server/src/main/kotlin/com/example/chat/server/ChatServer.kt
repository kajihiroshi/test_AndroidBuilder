package com.example.chat.server

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/*
 * Chat server: one public room, every client chooses a nickname.
 *
 * Protocol: UTF-8 text, one message per line.
 *   client -> server   NICK <name>         first line: choose a nickname
 *                      MSG <text>          send a message to the room
 *                      QUIT                leave
 *   server -> client   WELCOME <name>      nickname accepted, you are in the room
 *                      ERROR <reason>      nickname rejected (send NICK again)
 *                      MSG <name> <text>   a message (also your own, echoed back)
 *                      JOIN <name>         someone joined
 *                      LEAVE <name>        someone left
 *                      INFO <text>         server information
 */

const val DEFAULT_PORT = 5555
const val MAX_MESSAGE_LENGTH = 500
private val NICK_PATTERN = Regex("[\\p{L}\\p{N}_-]{1,16}")
private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss")

/** Connected clients that have a nickname, keyed by lower-case nickname. */
private val clients = ConcurrentHashMap<String, Client>()

private class Client(val socket: Socket) {
    private val out = PrintWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8), true)
    var nick: String = ""

    @Synchronized
    fun send(line: String) {
        out.println(line)
    }
}

fun main(args: Array<String>) {
    val port = args.firstOrNull()?.toIntOrNull() ?: DEFAULT_PORT
    val server = ServerSocket(port)
    log("Chat server started on port $port. Clients can connect to:")
    localIPv4Addresses().forEach { log("    $it  port $port") }
    log("Press Ctrl+C to stop.")
    while (true) {
        val socket = server.accept()
        thread(isDaemon = true, name = "client-${socket.inetAddress.hostAddress}") { handle(socket) }
    }
}

private fun handle(socket: Socket) {
    val client = Client(socket)
    val from = socket.inetAddress.hostAddress
    try {
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

        // 1. Wait for an acceptable nickname.
        while (client.nick.isEmpty()) {
            val line = reader.readLine() ?: return
            val name = line.removePrefix("NICK ").trim()
            when {
                !line.startsWith("NICK ") || !NICK_PATTERN.matches(name) ->
                    client.send("ERROR Nickname must be 1-16 letters, digits, _ or -")
                clients.putIfAbsent(name.lowercase(), client) != null ->
                    client.send("ERROR Nickname \"$name\" is already in use")
                else -> client.nick = name
            }
        }

        // 2. In the room.
        client.send("WELCOME ${client.nick}")
        client.send("INFO ${clients.size} user(s) online")
        broadcast("JOIN ${client.nick}")
        log("${client.nick} joined from $from (${clients.size} online)")

        while (true) {
            val line = reader.readLine() ?: break
            when {
                line == "QUIT" -> break
                line.startsWith("MSG ") -> {
                    val text = line.removePrefix("MSG ").trim().take(MAX_MESSAGE_LENGTH)
                    if (text.isNotEmpty()) {
                        broadcast("MSG ${client.nick} $text")
                        log("<${client.nick}> $text")
                    }
                }
                else -> client.send("INFO Unknown command")
            }
        }
    } catch (e: IOException) {
        // Connection reset or closed: treated like QUIT.
    } finally {
        if (client.nick.isNotEmpty() && clients.remove(client.nick.lowercase(), client)) {
            broadcast("LEAVE ${client.nick}")
            log("${client.nick} left (${clients.size} online)")
        }
        runCatching { socket.close() }
    }
}

private fun broadcast(line: String) {
    clients.values.forEach { it.send(line) }
}

private fun log(text: String) {
    println("[${LocalTime.now().format(TIME)}] $text")
}

/** The PC's IPv4 addresses, to show which address phones should connect to. */
private fun localIPv4Addresses(): List<String> =
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { nif -> nif.inetAddresses.toList().filterIsInstance<Inet4Address>().map { "${it.hostAddress}  (${nif.displayName})" } }
        .ifEmpty { listOf("127.0.0.1  (this PC only)") }
