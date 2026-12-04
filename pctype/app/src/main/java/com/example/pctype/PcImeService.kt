package com.example.pctype

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * The PcType keyboard. While it is the active keyboard it listens on 127.0.0.1:PORT.
 * The PC reaches that port with `adb forward tcp:PORT tcp:PORT` and sends lines; each
 * line is committed at the cursor of whatever text field is focused.
 *
 * Line protocol (first character is the command):
 *   T<text>   commit <text> at the cursor
 *   N         commit a newline
 *   B[n]      delete n characters before the cursor (default 1)
 *   C         clear the whole field
 */
class PcImeService : InputMethodService() {
    companion object {
        const val PORT = 8099
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var server: ServerSocket? = null
    @Volatile private var running = false
    private var statusView: TextView? = null
    @Volatile private var connected = false

    override fun onCreate() {
        super.onCreate()
        startServer()
    }

    override fun onDestroy() {
        running = false
        runCatching { server?.close() }
        super.onDestroy()
    }

    // A minimal keyboard panel: this keyboard has no keys of its own; text comes from the PC.
    override fun onCreateInputView(): View {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val title = TextView(this).apply {
            text = "PcType keyboard"
            textSize = 18f
        }
        val status = TextView(this).apply {
            text = statusText()
            textSize = 14f
            setPadding(0, pad / 2, 0, pad / 2)
        }
        statusView = status
        val switch = Button(this).apply {
            text = "Switch keyboard"
            setOnClickListener {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            }
        }
        val hint = TextView(this).apply {
            text = "On the PC:  adb forward tcp:$PORT tcp:$PORT  then run pctype.py and type."
            textSize = 12f
            gravity = Gravity.START
        }
        root.addView(title)
        root.addView(status)
        root.addView(hint)
        root.addView(switch)
        return root
    }

    private fun statusText(): String =
        if (connected) "PC connected. Type on the PC; it appears at the cursor."
        else "Waiting for the PC (port $PORT)."

    private fun refreshStatus() = main.post { statusView?.text = statusText() }

    private fun startServer() {
        running = true
        thread(name = "pctype-server", isDaemon = true) {
            while (running) {
                try {
                    val s = ServerSocket()
                    s.reuseAddress = true
                    s.bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT))
                    server = s
                    while (running) {
                        val client = s.accept()
                        handleClient(client)
                    }
                } catch (e: Exception) {
                    if (running) {
                        // Port busy or closed: wait and retry so the keyboard stays usable.
                        runCatching { Thread.sleep(1000) }
                    }
                } finally {
                    runCatching { server?.close() }
                }
            }
        }
    }

    private fun handleClient(client: Socket) {
        connected = true
        refreshStatus()
        try {
            client.use { c ->
                val reader = BufferedReader(InputStreamReader(c.getInputStream(), Charsets.UTF_8))
                while (running) {
                    val line = reader.readLine() ?: break
                    dispatch(line)
                }
            }
        } catch (e: Exception) {
            // client dropped
        } finally {
            connected = false
            refreshStatus()
        }
    }

    /** Runs one command on the main thread, against the focused field. */
    private fun dispatch(line: String) {
        if (line.isEmpty()) return
        val arg = line.substring(1)
        main.post {
            val ic = currentInputConnection ?: return@post
            when (line[0]) {
                'T' -> ic.commitText(arg, 1)
                'N' -> ic.commitText("\n", 1)
                'B' -> ic.deleteSurroundingText(arg.trim().toIntOrNull() ?: 1, 0)
                'C' -> {
                    val before = ic.getTextBeforeCursor(100000, 0)?.length ?: 0
                    val after = ic.getTextAfterCursor(100000, 0)?.length ?: 0
                    ic.deleteSurroundingText(before, after)
                }
            }
        }
    }
}
