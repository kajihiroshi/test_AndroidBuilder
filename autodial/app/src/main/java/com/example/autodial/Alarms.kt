package com.example.autodial

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/** Arms and cancels the exact alarm that fires a task at its scheduled time. */
object Alarms {
    const val ACTION_FIRE = "com.example.autodial.FIRE"
    const val EXTRA_ID = "id"

    private fun manager(context: Context) = context.getSystemService(AlarmManager::class.java)

    private fun intent(context: Context, id: Long): PendingIntent {
        val i = Intent(context, AlarmReceiver::class.java).setAction(ACTION_FIRE).putExtra(EXTRA_ID, id)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, id.toInt(), i, flags)
    }

    /** True when the OS lets us schedule exact alarms (always true below API 31). */
    fun canScheduleExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager(context).canScheduleExactAlarms()

    fun schedule(context: Context, task: Task) {
        val am = manager(context)
        val pi = intent(context, task.id)
        if (canScheduleExact(context)) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.timeMillis, pi)
        } else {
            // Without the exact-alarm permission, fall back to an inexact alarm (may fire a little late).
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.timeMillis, pi)
        }
    }

    fun cancel(context: Context, id: Long) {
        manager(context).cancel(intent(context, id))
    }

    /** Re-arms every pending future task; marks past-due pending tasks as missed. Used after a reboot. */
    fun rearmAll(context: Context) {
        ScheduleStore.load(context)
        val now = System.currentTimeMillis()
        for (t in ScheduleStore.tasks.toList()) {
            if (t.state != TaskState.PENDING) continue
            if (t.timeMillis <= now) {
                ScheduleStore.update(context, t.id, TaskState.MISSED, "Missed (device was off at the scheduled time)")
            } else {
                schedule(context, t)
            }
        }
    }
}
