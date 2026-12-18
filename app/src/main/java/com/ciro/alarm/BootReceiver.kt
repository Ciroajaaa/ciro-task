package com.ciro.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // AlarmManager kehilangan semua jadwal setelah reboot:
        // jadwalkan ulang dari task yang tersimpan.
        AlarmScheduler.rescheduleAll(context)
    }
}
