package com.example.autodial

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Receives the scheduled-time alarm (and BOOT_COMPLETED) and hands the task to TaskService. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> Alarms.rearmAll(context)
            Alarms.ACTION_FIRE -> {
                val id = intent.getLongExtra(Alarms.EXTRA_ID, -1L)
                if (id < 0) return
                val svc = Intent(context, TaskService::class.java).putExtra(Alarms.EXTRA_ID, id)
                ContextCompat.startForegroundService(context, svc)
            }
        }
    }
}
