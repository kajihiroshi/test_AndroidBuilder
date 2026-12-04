package com.example.screenmirror

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Streams the screen to the PC as a sequence of PNG frames and applies the PC's remote input.
 *
 * Wire protocol over a loopback socket (reached from the PC with `adb forward tcp:8102`):
 *   phone -> PC : repeated [4-byte big-endian length][PNG bytes]
 *   PC -> phone : one text command per line
 *       t x y                 tap
 *       s x1 y1 x2 y2 ms      swipe
 *       k code                keyevent
 *       x text                type text
 */
class MirrorService : Service() {
    companion object {
        const val PORT = 8102
        const val ACTION_STOP = "com.example.screenmirror.STOP"
        private const val TARGET_INTERVAL_MS = 120L  // ~8 frames/second
    }

    private val channelId = "mirror"
    @Volatile private var running = false
    @Volatile private var server: ServerSocket? = null
    @Volatile private var control: Root.ControlShell? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopEverything(); return START_NOT_STICKY }
        if (running) return START_STICKY
        running = true
        startForegroundNotice()
        main.post { MirrorState.running = true; MirrorState.lastError = null }
        thread(name = "mirror-accept") { acceptLoop() }
        return START_STICKY
    }

    private fun acceptLoop() {
        try {
            val s = ServerSocket()
            s.reuseAddress = true
            s.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT))
            server = s
            while (running) {
                val client = try { s.accept() } catch (e: Exception) { if (running) continue else break }
                handleClient(client)
            }
        } catch (e: Exception) {
            main.post { MirrorState.lastError = e.message ?: e.toString() }
        } finally {
            main.post { MirrorState.connected = false }
        }
    }

    private fun handleClient(client: Socket) {
        main.post { MirrorState.connected = true; MirrorState.lastError = null }
        val shell = Root.ControlShell()
        control = shell
        // Control reader: PC -> phone input commands.
        val reader = thread(name = "mirror-control") {
            runCatching {
                val br = BufferedReader(InputStreamReader(client.getInputStream()))
                while (running) {
                    val line = br.readLine() ?: break
                    handleCommand(shell, line)
                }
            }
        }
        // Frame sender: phone -> PC screenshots.
        runCatching {
            val out = DataOutputStream(client.getOutputStream().buffered())
            var frames = 0
            var window = System.currentTimeMillis()
            while (running && !client.isClosed) {
                val start = System.currentTimeMillis()
                val png = Root.screencap()
                if (png.isEmpty()) { main.post { MirrorState.lastError = "screencap failed (is root granted?)" }; Thread.sleep(500); continue }
                out.writeInt(png.size)
                out.write(png)
                out.flush()
                frames++
                val now = System.currentTimeMillis()
                if (now - window >= 1000) {
                    val f = frames
                    main.post { MirrorState.fps = f }
                    frames = 0; window = now
                }
                val elapsed = now - start
                if (elapsed < TARGET_INTERVAL_MS) Thread.sleep(TARGET_INTERVAL_MS - elapsed)
            }
        }
        runCatching { client.close() }
        reader.interrupt()
        shell.close()
        control = null
        main.post { MirrorState.connected = false; MirrorState.fps = 0 }
    }

    /** Maps one PC command line to an `input` invocation on the root shell. */
    private fun handleCommand(shell: Root.ControlShell, line: String) {
        val p = line.trim().split(' ')
        if (p.isEmpty()) return
        when (p[0]) {
            "t" -> if (p.size >= 3) shell.run("input tap ${p[1].toIntOr()} ${p[2].toIntOr()}")
            "s" -> if (p.size >= 6) shell.run("input swipe ${p[1].toIntOr()} ${p[2].toIntOr()} ${p[3].toIntOr()} ${p[4].toIntOr()} ${p[5].toIntOr()}")
            "k" -> if (p.size >= 2) shell.run("input keyevent ${p[1].toIntOr()}")
            "x" -> {
                val text = line.substringAfter("x ", "")
                if (text.isNotEmpty()) shell.run("input text '${text.replace("'", "'\\''")}'")
            }
        }
    }

    private fun String.toIntOr(): Int = this.toIntOrNull() ?: 0

    private fun stopEverything() {
        running = false
        runCatching { server?.close() }
        control?.close()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        main.post { MirrorState.running = false; MirrorState.connected = false; MirrorState.fps = 0 }
    }

    override fun onDestroy() {
        running = false
        runCatching { server?.close() }
        control?.close()
        main.post { MirrorState.running = false; MirrorState.connected = false }
        super.onDestroy()
    }

    private fun startForegroundNotice() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(channelId, "Screen mirror", NotificationManager.IMPORTANCE_LOW))
        }
        val stop = Intent(this, MirrorService::class.java).setAction(ACTION_STOP)
        val stopPi = android.app.PendingIntent.getService(
            this, 0, stop,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(this, channelId)
            .setContentTitle("ScreenMirror")
            .setContentText("Mirroring the screen to the PC")
            .setSmallIcon(android.R.drawable.ic_menu_crop)
            .setOngoing(true)
            .addAction(0, "Stop", stopPi)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, 1, notif, type)
    }
}
