package com.example.sendsms

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Runs while the gateway is on. Listens on 127.0.0.1:PORT (reached from the PC via
 * `adb forward` over USB) and sends each requested SMS. Foreground service so it
 * keeps listening and the user can see it is running.
 *
 * Request  (one JSON object per line): {"to":"+15551234","text":"hello"}
 * Response (one JSON object per line):  {"ok":true,"info":"Sent to ..."}
 */
class GatewayService : Service() {
    companion object {
        const val PORT = 8100
        private const val CHANNEL = "gateway"
        private const val NOTIF_ID = 1
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var server: ServerSocket? = null
    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        if (!running) {
            running = true
            main.post { GatewayState.running = true; GatewayState.addLog("Gateway started on 127.0.0.1:$PORT") }
            startServer()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        runCatching { server?.close() }
        main.post { GatewayState.running = false; GatewayState.addLog("Gateway stopped") }
        super.onDestroy()
    }

    private fun startServer() {
        thread(name = "sms-gateway", isDaemon = true) {
            while (running) {
                try {
                    val s = ServerSocket()
                    s.reuseAddress = true
                    s.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT))
                    server = s
                    while (running) handleClient(s.accept())
                } catch (e: Exception) {
                    if (running) runCatching { Thread.sleep(1000) }  // port busy/closed: retry
                } finally {
                    runCatching { server?.close() }
                }
            }
        }
    }

    private fun handleClient(client: Socket) {
        log("PC connected")
        try {
            client.use { c ->
                val reader = BufferedReader(InputStreamReader(c.getInputStream(), Charsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(c.getOutputStream(), Charsets.UTF_8))
                while (running) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    val reply = process(line)
                    writer.write(reply.toString())
                    writer.write("\n")
                    writer.flush()
                }
            }
        } catch (e: Exception) {
            // client dropped
        } finally {
            log("PC disconnected")
        }
    }

    /** Parses one request line and sends the SMS, returning the JSON reply. */
    private fun process(line: String): JSONObject {
        val reply = JSONObject()
        val to: String
        val text: String
        try {
            val req = JSONObject(line)
            to = req.optString("to")
            text = req.optString("text")
        } catch (e: Exception) {
            return reply.put("ok", false).put("info", "Bad request (expected JSON {\"to\",\"text\"})")
        }
        log("Send to $to: ${text.take(40)}${if (text.length > 40) "…" else ""}")
        val result = runBlocking { Sms.send(applicationContext, to, text) }
        log(if (result.ok) "OK: ${result.info}" else "FAILED: ${result.info}")
        return reply.put("ok", result.ok).put("info", result.info)
    }

    private fun log(s: String) = main.post { GatewayState.addLog(s) }

    private fun startForegroundNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "SMS gateway", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("SMS gateway running")
            .setContentText("Listening for the PC on port $PORT")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notif, type)
    }
}
