package com.example.btchat

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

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

sealed interface BtStatus {
    data object Idle : BtStatus          // choosing host or join
    data object Listening : BtStatus     // host, waiting for the other phone
    data object Connecting : BtStatus    // guest, connecting
    data class Connected(val peer: String) : BtStatus
}

/** A paired Bluetooth device shown in the join list. */
data class PairedDevice(val name: String, val address: String)

/**
 * A 1-to-1 Bluetooth Classic (RFCOMM) chat. One phone hosts (server socket), the
 * other joins (client socket). Both must be paired in Android's Bluetooth settings first.
 * A single object, so the connection survives screen rotation.
 */
object BtChat {
    // A private service id; both phones use the same one (they run the same app).
    private val APP_UUID: UUID = UUID.fromString("7f3e9c20-5b1a-4d8e-9a6f-2c4b8e0d1a33")
    private const val SERVICE_NAME = "BtChat"

    var status: BtStatus by mutableStateOf(BtStatus.Idle)
        private set
    var error: String? by mutableStateOf(null)
        private set
    var myNick: String by mutableStateOf("")
        private set
    val lines = mutableStateListOf<ChatLine>()

    private val scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
    private var serverSocket: BluetoothServerSocket? = null
    private var socket: BluetoothSocket? = null
    private var writer: PrintWriter? = null
    private var job: Job? = null

    private fun adapter(context: Context): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun isOn(context: Context): Boolean = adapter(context)?.isEnabled == true

    @SuppressLint("MissingPermission")  // the caller requests BLUETOOTH_CONNECT first
    fun pairedDevices(context: Context): List<PairedDevice> = try {
        adapter(context)?.bondedDevices.orEmpty().map { PairedDevice(it.name ?: "(unknown)", it.address) }
            .sortedBy { it.name.lowercase() }
    } catch (e: SecurityException) {
        emptyList()
    }

    /** Host: open a server socket and wait for the other phone to connect. */
    @SuppressLint("MissingPermission")
    fun host(context: Context, nick: String) {
        if (status != BtStatus.Idle) return
        val adapter = adapter(context) ?: run { fail("Bluetooth is not available on this device."); return }
        start(nick, BtStatus.Listening)
        job = scope.launch {
            try {
                val server = withContext(Dispatchers.IO) {
                    adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, APP_UUID)
                }
                serverSocket = server
                val s = withContext(Dispatchers.IO) { server.accept() }  // waits for the guest
                runCatching { server.close() }  // one guest only
                serverSocket = null
                runSession(s)
            } catch (e: Exception) {
                endWith(e)
            }
        }
    }

    /** Guest: connect to a paired device that is hosting. */
    @SuppressLint("MissingPermission")
    fun join(context: Context, address: String, nick: String) {
        if (status != BtStatus.Idle) return
        val adapter = adapter(context) ?: run { fail("Bluetooth is not available on this device."); return }
        start(nick, BtStatus.Connecting)
        job = scope.launch {
            try {
                val s = withContext(Dispatchers.IO) {
                    val device = adapter.getRemoteDevice(address)
                    adapter.cancelDiscovery()  // discovery slows down a connect
                    val sock = device.createRfcommSocketToServiceRecord(APP_UUID)
                    sock.connect()  // waits until the host accepts (or fails)
                    sock
                }
                runSession(s)
            } catch (e: Exception) {
                endWith(e)
            }
        }
    }

    /** Shared read loop once the socket is open. */
    private suspend fun runSession(s: BluetoothSocket) {
        socket = s
        val reader = withContext(Dispatchers.IO) {
            writer = PrintWriter(OutputStreamWriter(s.outputStream, Charsets.UTF_8), true)
            writer!!.println("NICK $myNick")
            BufferedReader(InputStreamReader(s.inputStream, Charsets.UTF_8))
        }
        try {
            while (true) {
                val line = withContext(Dispatchers.IO) { reader.readLine() } ?: break
                if (socket === s) handle(line)
            }
            if (socket === s && status is BtStatus.Connected) error = "The other phone closed the chat."
        } finally {
            withContext(Dispatchers.IO) { runCatching { s.close() } }
            if (socket === s) {
                socket = null
                writer = null
                status = BtStatus.Idle
            }
        }
    }

    private fun handle(line: String) {
        val command = line.substringBefore(' ')
        val rest = line.substringAfter(' ', "")
        when (command) {
            "NICK" -> {
                val peer = rest.ifBlank { "Peer" }
                status = BtStatus.Connected(peer)
                lines += ChatLine(ChatLine.Kind.SYSTEM, "Connected to $peer")
            }
            "MSG" -> {
                val peer = (status as? BtStatus.Connected)?.peer ?: "Peer"
                lines += ChatLine(ChatLine.Kind.MESSAGE, rest, peer, mine = false)
            }
        }
    }

    fun send(text: String) {
        val clean = text.replace('\n', ' ').trim()
        if (clean.isEmpty() || status !is BtStatus.Connected) return
        val w = writer ?: return
        lines += ChatLine(ChatLine.Kind.MESSAGE, clean, myNick, mine = true)
        scope.launch(Dispatchers.IO) { runCatching { w.println("MSG $clean") } }
    }

    /** Leave the chat, or cancel hosting/connecting. */
    fun stop() {
        val s = socket
        val server = serverSocket
        socket = null
        serverSocket = null
        writer = null
        status = BtStatus.Idle
        job?.cancel()
        scope.launch(Dispatchers.IO) {
            runCatching { s?.close() }
            runCatching { server?.close() }  // unblocks accept()
        }
    }

    private fun start(nick: String, next: BtStatus) {
        error = null
        lines.clear()
        myNick = nick
        status = next
    }

    private fun fail(message: String) {
        error = message
        status = BtStatus.Idle
    }

    private fun endWith(e: Exception) {
        if (status != BtStatus.Idle || socket != null) {
            error = when (e) {
                is SecurityException -> "Bluetooth permission was denied."
                is IOException -> "Bluetooth connection failed: ${e.message ?: "could not connect"}"
                else -> e.message ?: e.javaClass.simpleName
            }
        }
        runCatching { serverSocket?.close() }
        runCatching { socket?.close() }
        serverSocket = null
        socket = null
        writer = null
        status = BtStatus.Idle
    }
}
