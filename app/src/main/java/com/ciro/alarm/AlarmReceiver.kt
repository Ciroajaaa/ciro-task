package com.ciro.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.content.ContextCompat

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ciro:alarm_wake")
        wl.acquire(10_000L)

        val serviceIntent = Intent(context, AlarmService::class.java).apply {
            putExtra(AlarmScheduler.EXTRA_TASK_ID, intent.getStringExtra(AlarmScheduler.EXTRA_TASK_ID))
            putExtra(AlarmScheduler.EXTRA_TASK_TITLE, intent.getStringExtra(AlarmScheduler.EXTRA_TASK_TITLE))
        }
        ContextCompat.startForegroundService(context, serviceIntent)
    }
}
