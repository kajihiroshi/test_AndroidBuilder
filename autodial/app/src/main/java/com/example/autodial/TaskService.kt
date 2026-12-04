package com.example.autodial

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.telecom.TelecomManager
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs one scheduled task in the foreground: place a call and play a clip, or send an SMS. */
class TaskService : Service() {
    private val channelId = "tasks"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra(Alarms.EXTRA_ID, -1L) ?: -1L
        startForegroundNotice(id)
        if (id < 0) { stop(); return START_NOT_STICKY }

        thread {
            val task = ScheduleStore.get(this, id)
            if (task == null || task.state != TaskState.PENDING) { stop(); return@thread }
            ScheduleStore.update(this, id, TaskState.RUNNING, "")
            val (ok, msg) = try {
                when (task.type) {
                    TaskType.MESSAGE -> sendMessage(task)
                    TaskType.CALL -> placeCall(task)
                }
            } catch (e: Exception) {
                false to (e.message ?: e.toString())
            }
            ScheduleStore.update(this, id, if (ok) TaskState.DONE else TaskState.FAILED, msg)
            stop()
        }
        return START_NOT_STICKY
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------------------------------------------------------------- message

    private fun has(perm: String) =
        ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun sendMessage(task: Task): Pair<Boolean, String> {
        if (!has(android.Manifest.permission.SEND_SMS)) return false to "SEND_SMS permission not granted"
        if (task.number.isBlank()) return false to "No phone number"
        val sm = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) getSystemService(SmsManager::class.java)
        else SmsManager.getDefault()) ?: return false to "SMS is not available on this device"

        val action = "com.example.autodial.SENT_${task.id}"
        val parts = sm.divideMessage(task.text)
        val latch = CountDownLatch(parts.size)
        var failure: String? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                // SmsManager reports success as Activity.RESULT_OK (-1); anything else is a failure code.
                if (resultCode != android.app.Activity.RESULT_OK) {
                    failure = failure ?: "Send failed (code $resultCode)"
                }
                latch.countDown()
            }
        }
        val filter = IntentFilter(action)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(receiver, filter)
        }

        try {
            val sentIntents = ArrayList<PendingIntent>(parts.size)
            for (idx in parts.indices) {
                val pi = PendingIntent.getBroadcast(
                    this, task.id.toInt() * 100 + idx, Intent(action).setPackage(packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                sentIntents.add(pi)
            }
            sm.sendMultipartTextMessage(task.number, null, parts, sentIntents, null)
            latch.await(25, TimeUnit.SECONDS)
        } finally {
            runCatching { unregisterReceiver(receiver) }
        }
        return (failure == null) to (failure ?: "Message sent to ${task.number}")
    }

    // ---------------------------------------------------------------- call + playback

    private fun placeCall(task: Task): Pair<Boolean, String> {
        if (!has(android.Manifest.permission.CALL_PHONE)) return false to "CALL_PHONE permission not granted"
        if (task.number.isBlank()) return false to "No phone number"
        val clip = File(Audio.dir(this), task.audioFile)
        if (!clip.exists()) return false to "Recording not found: ${task.audioFile}"

        val call = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(task.number)))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(call)

        // Stock Android can't tell us when the remote answers, so wait a fixed delay, then play.
        Thread.sleep(task.answerDelaySec.coerceIn(0, 60) * 1000L)
        val played = playClip(clip)
        hangUp()
        return true to ("Called ${task.number}, played ${task.audioFile}" +
            (if (!played) " (playback had a problem)" else "") + ", then hung up")
    }

    private fun playClip(clip: File): Boolean = runCatching {
        val mp = MediaPlayer()
        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        mp.setDataSource(clip.absolutePath)
        mp.prepare()
        val done = CountDownLatch(1)
        mp.setOnCompletionListener { done.countDown() }
        mp.setOnErrorListener { _, _, _ -> done.countDown(); true }
        mp.start()
        val maxWait = (mp.duration.toLong().coerceAtLeast(0) + 3000L).coerceAtMost(5 * 60_000L)
        done.await(maxWait, TimeUnit.MILLISECONDS)
        runCatching { if (mp.isPlaying) mp.stop() }
        mp.release()
        true
    }.getOrDefault(false)

    /** Hang up: root key event first (reliable on the rooted emulator), else the Telecom API. */
    private fun hangUp() {
        if (Root.shell("input keyevent 6")) return  // KEYCODE_ENDCALL
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            has(android.Manifest.permission.ANSWER_PHONE_CALLS)
        ) {
            runCatching { getSystemService(TelecomManager::class.java)?.endCall() }
        }
    }

    // ---------------------------------------------------------------- foreground notification

    private fun startForegroundNotice(id: Long) {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Scheduled tasks", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val notif = NotificationCompat.Builder(this, channelId)
            .setContentTitle("AutoDial")
            .setContentText("Running a scheduled task…")
            .setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, 1000 + id.toInt(), notif, type)
    }
}
