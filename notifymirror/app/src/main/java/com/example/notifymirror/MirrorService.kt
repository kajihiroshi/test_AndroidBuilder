package com.example.notifymirror

import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Reads posted notifications (once the user turns on Notification access) and sends
 * each one as a JSON line to the PC, over a loopback socket reached via `adb forward`.
 */
class MirrorService : NotificationListenerService() {
    companion object {
        const val PORT = 8101
    }

    private class Client(val socket: Socket, val writer: BufferedWriter)

    private val main = Handler(Looper.getMainLooper())
    private val clients = CopyOnWriteArrayList<Client>()
    private val backlog = ArrayDeque<String>()  // recent JSON lines, sent to a new PC client
    @Volatile private var server: ServerSocket? = null
    @Volatile private var running = false

    override fun onCreate() {
        super.onCreate()
        startServer()
    }

    override fun onDestroy() {
        running = false
        runCatching { server?.close() }
        clients.forEach { runCatching { it.socket.close() } }
        clients.clear()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val item = toItem(sbn) ?: return
        main.post { NotifState.add(item) }
        val json = JSONObject()
            .put("time", item.time)
            .put("app", item.app)
            .put("title", item.title)
            .put("text", item.text)
            .toString()
        synchronized(backlog) {
            backlog.addLast(json)
            while (backlog.size > 100) backlog.removeFirst()
        }
        broadcast(json)
    }

    private fun toItem(sbn: StatusBarNotification): NotifItem? {
        val extras = sbn.notification.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return null  // group summaries, icons-only
        return NotifItem(time = sbn.postTime, app = appLabel(sbn.packageName), title = title, text = text)
    }

    private fun appLabel(pkg: String): String = try {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg  // package visibility may hide the label on newer Android
    }

    private fun startServer() {
        running = true
        thread(name = "notify-server", isDaemon = true) {
            while (running) {
                try {
                    val s = ServerSocket()
                    s.reuseAddress = true
                    s.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT))
                    server = s
                    while (running) accept(s.accept())
                } catch (e: Exception) {
                    if (running) runCatching { Thread.sleep(1000) }
                } finally {
                    runCatching { server?.close() }
                }
            }
        }
    }

    private fun accept(socket: Socket) {
        val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
        val client = Client(socket, writer)
        // Send the recent backlog so the PC shows what already arrived.
        synchronized(backlog) {
            try {
                backlog.forEach { writer.write(it); writer.write("\n") }
                writer.flush()
            } catch (e: Exception) {
                runCatching { socket.close() }
                return
            }
        }
        clients.add(client)
        main.post { NotifState.clients = clients.size }
        // Reader thread only detects the PC disconnecting.
        thread(isDaemon = true) {
            try {
                val input = socket.getInputStream()
                while (running && input.read() != -1) { /* ignore PC input */ }
            } catch (e: Exception) {
                // dropped
            } finally {
                clients.remove(client)
                runCatching { socket.close() }
                main.post { NotifState.clients = clients.size }
            }
        }
    }

    private fun broadcast(json: String) {
        for (c in clients) {
            try {
                synchronized(c.writer) { c.writer.write(json); c.writer.write("\n"); c.writer.flush() }
            } catch (e: Exception) {
                clients.remove(c)
                runCatching { c.socket.close() }
                main.post { NotifState.clients = clients.size }
            }
        }
    }
}
