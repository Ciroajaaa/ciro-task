package com.ciro.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
        val nextAlarm = prefs.getLong("next_alarm", 0L)
        val nextTaskId = prefs.getString(AlarmScheduler.PREF_NEXT_TASK_ID, null)
        if (nextAlarm > System.currentTimeMillis()) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                context, 1001, AlarmScheduler.receiverIntent(context, nextTaskId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val showPi = PendingIntent.getActivity(
                context, 1002, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setAlarmClock(AlarmManager.AlarmClockInfo(nextAlarm, showPi), pi)
        }
    }
}
