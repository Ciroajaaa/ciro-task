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

        // Bawa id task pemicu; fallback prefs kalau extras hilang.
        val taskId = intent.getStringExtra(AlarmScheduler.EXTRA_TASK_ID)
            ?: context.getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
                .getString(AlarmScheduler.PREF_NEXT_TASK_ID, null)
        val serviceIntent = Intent(context, AlarmService::class.java).apply {
            if (taskId != null) putExtra(AlarmScheduler.EXTRA_TASK_ID, taskId)
            if (intent.getBooleanExtra(AlarmScheduler.EXTRA_TEST, false) ||
                taskId == AlarmScheduler.TEST_TASK_ID
            ) putExtra(AlarmScheduler.EXTRA_TEST, true)
        }
        ContextCompat.startForegroundService(context, serviceIntent)
    }
}
